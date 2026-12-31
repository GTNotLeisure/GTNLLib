package com.gtnllib.client.fx.screen;

import java.nio.ByteBuffer;

import net.minecraft.client.renderer.OpenGlHelper;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;

import com.gtnllib.GTNLLib;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Remembers what was drawn in a rectangle of the current framebuffer, with its depth, to show it again without drawing
 * it anew. Things drawn afterwards are hidden by it as they were by the original. Needs shaders; without them
 * {@link #draw()} returns false and the caller draws the original. Client thread only; call {@link #close()} when the
 * owner is discarded, which may take pictures again later.
 */
@SideOnly(Side.CLIENT)
public class FxSnapshot implements AutoCloseable {

    private int colors, depths, width, height;
    private boolean unavailable;

    /**
     * Compiles the shader ahead of time, or the first picture costs one long frame.
     */
    public static void prepare() {
        if (FxShaders.SNAPSHOT.begin()) FxShaders.SNAPSHOT.end();
    }

    /**
     * Remembers a rectangle, given in framebuffer pixels from the lower left corner.
     *
     * @return false when nothing could be remembered
     */
    public boolean take(int x, int y, int width, int height) {
        if (unavailable || !OpenGlHelper.shadersSupported) return false;
        int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean resized = colors == 0 || this.width != width || this.height != height;
        if (resized) {
            close();
            // Forgets an earlier error, only those of this copy count.
            GL11.glGetError();
            this.width = width;
            this.height = height;
            colors = create(GL11.GL_RGB8, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE);
            depths = create(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        }
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, colors);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, width, height);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, depths);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, width, height);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, bound);
        int error = resized ? GL11.glGetError() : GL11.GL_NO_ERROR;
        if (error == GL11.GL_NO_ERROR) return true;
        GTNLLib.LOG.error("Pictures of the screen are unavailable, OpenGL error {}", error);
        unavailable = true;
        close();
        return false;
    }

    private int create(int storedAs, int format, int type) {
        int texture = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, storedAs, width, height, 0, format, type, (ByteBuffer) null);
        return texture;
    }

    /**
     * Shows the picture over the whole viewport, which must be as large as the remembered rectangle. Replaces both the
     * colors and the depth there.
     *
     * @return false when there is no picture or it cannot be drawn
     */
    public boolean draw() {
        if (colors == 0 || !FxShaders.SNAPSHOT.begin()) return false;
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        int color = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        int light = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depths);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, colors);
            FxShaders.SNAPSHOT.uniform1i("colors", 0);
            FxShaders.SNAPSHOT.uniform1i("depths", 1);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_ALWAYS);
            GL11.glDepthMask(true);
            FxGlow.fullScreenQuad();
        } finally {
            FxShaders.SNAPSHOT.end();
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, light);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
            GL11.glPopAttrib();
        }
        return true;
    }

    @Override
    public void close() {
        if (colors != 0) GL11.glDeleteTextures(colors);
        if (depths != 0) GL11.glDeleteTextures(depths);
        colors = depths = 0;
    }
}
