package com.gtnllib.client.fx.world;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;

import net.minecraft.util.ResourceLocation;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLContext;

import com.gtnllib.GTNLLib;
import com.gtnllib.client.fx.world.SpoceEffect.Layer;
import com.gtnllib.client.shader.GlslProgram;
import com.gtnllib.utils.ColorMath;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public class SpoceShader implements AutoCloseable {

    // Each instance occupies three vec4 entries in the vertex shader.
    private static final int BATCH_SIZE = 16;
    private static final int INSTANCE_FLOATS = 3 * 4;
    private static final int DEPTH_UNIT = 2;
    private final GlslProgram program = new GlslProgram(
        new ResourceLocation(GTNLLib.MODID, "shaders/fx/spoce_depth.vert.glsl"),
        new ResourceLocation(GTNLLib.MODID, "shaders/fx/spoce_depth.frag.glsl"));
    private final FloatBuffer projection = BufferUtils.createFloatBuffer(16);
    private final FloatBuffer view = BufferUtils.createFloatBuffer(16);
    private final FloatBuffer instances = BufferUtils.createFloatBuffer(BATCH_SIZE * INSTANCE_FLOATS);
    private final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private final DepthBounds bounds = new DepthBounds();

    private int vao, vertices, indices;
    private int depthTexture, depthWidth, depthHeight;

    private static int createBuffer() {
        return GLContext.getCapabilities().OpenGL45 ? GL45.glCreateBuffers() : GL15.glGenBuffers();
    }

    private static void upload(int target, int buffer, ByteBuffer data) {
        GL15.glBindBuffer(target, buffer);
        var caps = GLContext.getCapabilities();
        if (caps.OpenGL45) GL45.glNamedBufferStorage(buffer, data, 0);
        else if (caps.OpenGL44) GL44.glBufferStorage(target, data, 0);
        else GL15.glBufferData(target, data, GL15.GL_STATIC_DRAW);
    }

    private void initialize() {
        int point = GL20.glGetAttribLocation(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM), "point");
        if (point < 0 || program.uniform("layers[0]") < 0
            || program.uniform("projection") < 0
            || program.uniform("modelView") < 0
            || program.uniform("sceneDepth") < 0
            || program.uniform("depthOrigin") < 0
            || program.uniform("depthScale") < 0) {
            throw new IllegalStateException("Incompatible spoce shader");
        }
        int buffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            vao = GL30.glGenVertexArrays();
            GL30.glBindVertexArray(vao);
            vertices = createBuffer();
            upload(GL15.GL_ARRAY_BUFFER, vertices, SpoceMesh.UNIT.vertices());
            GL20.glVertexAttribPointer(point, 4, GL11.GL_FLOAT, false, SpoceMesh.STRIDE, 0L);
            GL20.glEnableVertexAttribArray(point);
            indices = createBuffer();
            upload(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, SpoceMesh.UNIT.indices());
            GL20.glUniform1i(program.uniform("sceneDepth"), DEPTH_UNIT);
        } finally {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
        }
    }

    boolean draw(List<Layer> layers, double degrees, float scale, boolean anchored) {
        float outer = 0;
        boolean terrain = false;
        for (Layer layer : layers) {
            if (layer.alpha() == 0) continue;
            outer = Math.max(outer, (float) (layer.radius() * scale));
            terrain |= anchored && layer.terrain();
        }
        if (outer <= 0) return true;
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, view);
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        int width = viewport.get(2), height = viewport.get(3);
        if (width <= 0 || height <= 0 || !bounds.project(projection, view, outer, width, height)) return true;
        // glCopyTexSubImage2D cannot resolve a multisampled depth attachment.
        if (terrain && (GL11.glGetInteger(GL13.GL_SAMPLE_BUFFERS) != 0 || GL11.glGetInteger(GL11.GL_DEPTH_BITS) == 0)) {
            return false;
        }

        int previousVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            program.use();
            if (vao == 0) initialize();
            else GL30.glBindVertexArray(vao);
            GL20.glUniformMatrix4(program.uniform("projection"), false, projection);
            GL20.glUniformMatrix4(program.uniform("modelView"), false, view);
            GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            if (terrain) drawWithDepth(layers, degrees, scale, width, height);
            else drawInstances(layers, degrees, scale, false);
            return true;
        } finally {
            GL30.glBindVertexArray(previousVao);
            GL20.glUseProgram(previousProgram);
        }
    }

    private void drawWithDepth(List<Layer> layers, double degrees, float scale, int width, int height) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + DEPTH_UNIT);
        int texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int sampler = GLContext.getCapabilities().OpenGL33 ? GL11.glGetInteger(GL33.GL_SAMPLER_BINDING) : 0;
        try {
            if (sampler != 0) GL33.glBindSampler(DEPTH_UNIT, 0);
            if (depthTexture == 0) depthTexture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthTexture);
            if (width != depthWidth || height != depthHeight) resizeDepth(width, height);

            int x = viewport.get(0) + bounds.x, y = viewport.get(1) + bounds.y;
            int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            try {
                if (read != draw) GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, draw);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, bounds.width, bounds.height);
            } finally {
                if (read != draw) GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            }
            GL20.glUniform2i(program.uniform("depthOrigin"), x, y);
            // A 0.04-block band expressed in window depth for perspective and orthographic cameras.
            float derivative = projection.get(11) == 0 ? projection.get(10) : projection.get(14);
            program.uniform1f("depthScale", Math.abs(derivative) * 0.02f);
            drawInstances(layers, degrees, scale, true);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            if (sampler != 0) GL33.glBindSampler(DEPTH_UNIT, sampler);
            GL13.glActiveTexture(active);
        }
    }

    private void resizeDepth(int width, int height) {
        GL11.glTexImage2D(
            GL11.GL_TEXTURE_2D,
            0,
            GL30.GL_DEPTH_COMPONENT32F,
            width,
            height,
            0,
            GL11.GL_DEPTH_COMPONENT,
            GL11.GL_FLOAT,
            (ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        depthWidth = width;
        depthHeight = height;
    }

    private void drawInstances(List<Layer> layers, double degrees, float scale, boolean terrain) {
        instances.clear();
        for (Layer layer : layers) {
            if (layer.alpha() == 0) continue;
            double half = Math.toRadians((degrees * layer.rotationMultiplier()) % 720) * 0.5;
            instances.put((float) (layer.radius() * scale))
                .put((float) Math.cos(half))
                .put((float) Math.sin(half))
                .put(terrain && layer.terrain() ? 1 : 0);
            putColor(layer.rgb(), layer.alpha());
            putColor(layer.wireRgb(), 0);
            if (!instances.hasRemaining()) flush();
        }
        if (instances.position() > 0) flush();
    }

    private void putColor(int rgb, float alpha) {
        instances.put(ColorMath.red(rgb))
            .put(ColorMath.green(rgb))
            .put(ColorMath.blue(rgb))
            .put(alpha);
    }

    private void flush() {
        instances.flip();
        GL20.glUniform4(program.uniform("layers[0]"), instances);
        GL31.glDrawElementsInstanced(
            GL11.GL_TRIANGLES,
            SpoceMesh.INDEX_COUNT,
            GL11.GL_UNSIGNED_SHORT,
            0L,
            instances.remaining() / INSTANCE_FLOATS);
        instances.clear();
    }

    @Override
    public void close() {
        if (vao != 0) GL30.glDeleteVertexArrays(vao);
        if (vertices != 0) GL15.glDeleteBuffers(vertices);
        if (indices != 0) GL15.glDeleteBuffers(indices);
        if (depthTexture != 0) GL11.glDeleteTextures(depthTexture);
        program.close();
        vao = vertices = indices = depthTexture = depthWidth = depthHeight = 0;
    }

    private static class DepthBounds {

        private final double[] clip = new double[16];
        private int x, y, width, height;

        private boolean project(FloatBuffer projection, FloatBuffer view, float radius, int screenWidth,
            int screenHeight) {
            // Only X, Y and W are needed. Include the view transform so camera bobbing and scaling are safe.
            for (int col = 0; col < 16; col += 4) {
                for (int row = 0; row < 4; row++) {
                    if (row == 2) continue;
                    clip[col + row] = (double) projection.get(row) * view.get(col)
                        + (double) projection.get(4 + row) * view.get(col + 1)
                        + (double) projection.get(8 + row) * view.get(col + 2)
                        + (double) projection.get(12 + row) * view.get(col + 3);
                }
            }
            double w = clip[15];
            double r2 = (double) radius * radius;
            double extent = Math.sqrt(r2 * dot(3, 3));
            if (w + extent <= 0) return false;
            x = y = 0;
            width = screenWidth;
            height = screenHeight;
            // A sphere crossing the eye plane has no finite perspective bounds.
            if (w <= extent + 1e-6) return true;
            double a = w * w - r2 * dot(3, 3);
            for (int axis = 0; axis < 2; axis++) {
                // At a projected extremum t, the plane clip[axis] - t * clip.w is tangent to the sphere.
                double center = clip[12 + axis];
                double b = center * w - r2 * dot(axis, 3);
                double c = center * center - r2 * dot(axis, axis);
                double root = Math.sqrt(Math.max(0, b * b - a * c));
                double lo = (b - root) / a;
                double hi = (b + root) / a;
                if (hi < -1 || lo > 1) return false;
                int size = axis == 0 ? screenWidth : screenHeight;
                // Expand by a pixel to cover float rounding at the rasterizer.
                int start = Math.max(0, (int) Math.floor((Math.max(-1, lo) + 1) * 0.5 * size) - 1);
                int end = Math.min(size, (int) Math.ceil((Math.min(1, hi) + 1) * 0.5 * size) + 1);
                if (axis == 0) {
                    x = start;
                    width = end - start;
                } else {
                    y = start;
                    height = end - start;
                }
            }
            return true;
        }

        private double dot(int a, int b) {
            return clip[a] * clip[b] + clip[4 + a] * clip[4 + b] + clip[8 + a] * clip[8 + b];
        }
    }
}
