package com.gtnllib.client.fx.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.WorldEvent;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

import com.gtnewhorizon.gtnhlib.eventbus.EventBusSubscriber;
import com.gtnewhorizon.gtnhlib.eventbus.Phase;
import com.gtnllib.GTNLLib;
import com.gtnllib.utils.ColorMath;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import it.unimi.dsi.fastutil.floats.FloatArrayList;

@SideOnly(Side.CLIENT)
@EventBusSubscriber(side = Side.CLIENT, phase = Phase.PRE)
public class SpoceRenderHandler {

    private static final List<Animation> ACTIVE = new ArrayList<>();
    private static final FloatArrayList VERTICES = new FloatArrayList();
    private static final double[] angleScratch = new double[9];

    private static SpoceShader shader;
    private static boolean shaderFailed;
    private static int displayLists;

    private static class Animation {

        private final SpoceEffect effect;
        private final double x, y, z;
        private final Map<Double, float[]> lines = new HashMap<>();
        private int life;
        private int age;

        private Animation(SpoceEffect effect, double x, double y, double z, int life) {
            this.effect = effect;
            this.x = x;
            this.y = y;
            this.z = z;
            this.life = life;
        }

        private boolean tick() {
            if (++age % 15 == 0) lines.clear();
            return life > 0 && --life == 0;
        }
    }

    public static void play(SpoceEffect effect, double x, double y, double z, int lifetime) {
        if (lifetime != 0) ACTIVE.add(new Animation(effect, x, y, z, lifetime));
    }

    public static void clearAll() {
        ACTIVE.clear();
    }

    @SubscribeEvent
    public static void onUnload(WorldEvent.Unload event) {
        if (!event.world.isRemote) return;
        clearAll();
        releaseResources();
    }

    @SubscribeEvent
    public static void onReload(TextureStitchEvent.Post event) {
        if (event.map.getTextureType() == 0) releaseResources();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START && !ACTIVE.isEmpty()
            && !Minecraft.getMinecraft()
                .isGamePaused()) {
            ACTIVE.removeIf(Animation::tick);
        }
    }

    @SubscribeEvent
    public static void onRenderWorldLast(RenderWorldLastEvent event) {
        World world = Minecraft.getMinecraft().theWorld;
        if (world == null || ACTIVE.isEmpty()) return;
        RenderManager camera = RenderManager.instance;
        for (Animation a : ACTIVE) {
            float t = Math.min(1, (a.age + event.partialTicks) * 0.03f);
            float growth = 1 - (1 - t) * (1 - t) * (1 - t);
            render(
                world,
                a.effect,
                a.x - camera.viewerPosX,
                a.y - camera.viewerPosY,
                a.z - camera.viewerPosZ,
                event.partialTicks,
                growth,
                a);
        }
    }

    public static void render(World world, SpoceEffect effect, double x, double y, double z, float partial) {
        render(world, effect, x, y, z, partial, 1, null);
    }

    private static void render(World world, SpoceEffect effect, double x, double y, double z, float partial,
        float growth, Animation animation) {
        if (growth <= 0 || effect.layers()
            .isEmpty()) return;
        double degrees = (world.getTotalWorldTime() + (double) partial) * effect.speed();
        float scale = growth * effect.scale();
        var caps = GLContext.getCapabilities();
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_LINE_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_TRANSFORM_BIT);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(x, y, z);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            if (caps.OpenGL14) GL14.glBlendEquation(GL14.GL_FUNC_ADD);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            if (caps.OpenGL32 && OpenGlHelper.shadersSupported && !shaderFailed) {
                try {
                    if (shader == null) shader = new SpoceShader();
                    if (shader.draw(effect.layers(), degrees, scale, animation != null)) return;
                } catch (RuntimeException | LinkageError failure) {
                    releaseResources();
                    shaderFailed = true;
                    GTNLLib.LOG.warn("Sphere shader unavailable, using fixed-function rendering until reload", failure);
                }
            }
            int previousProgram = caps.OpenGL20 ? GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) : 0;
            try {
                if (previousProgram != 0) GL20.glUseProgram(0);
                drawFallback(world, effect, degrees, scale, growth, animation);
            } finally {
                if (previousProgram != 0) GL20.glUseProgram(previousProgram);
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private static void drawFallback(World world, SpoceEffect effect, double degrees, float scale, float growth,
        Animation animation) {
        if (displayLists == 0) {
            displayLists = GL11.glGenLists(2);
            if (displayLists != 0) {
                for (int i = 0; i < 2; i++) {
                    GL11.glNewList(displayLists + i, GL11.GL_COMPILE);
                    SpoceMesh.UNIT.emit(i == 1);
                    GL11.glEndList();
                }
            }
        }
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_FOG);
        for (SpoceEffect.Layer layer : effect.layers()) {
            if (layer.alpha() == 0) continue;
            double radius = layer.radius() * scale;
            float angle = (float) ((degrees * layer.rotationMultiplier()) % 720);
            int wire = layer.wireRgb();
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glPushMatrix();
            try {
                GL11.glRotatef(angle, 0, 1, 0);
                GL11.glRotatef(angle * 0.5f, 1, 0, 0);
                GL11.glScaled(radius, radius, radius);
                color(layer.rgb(), layer.alpha() * 0.2f);
                drawMesh(false);
                color(wire, layer.alpha() * 0.8f);
                GL11.glLineWidth(2);
                drawMesh(true);
            } finally {
                GL11.glPopMatrix();
            }
            if (layer.terrain() && animation != null && radius > 0.1 && radius <= 64) {
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                GL11.glLineWidth(4);
                color(ColorMath.scale(wire, 1.3f), layer.alpha());
                drawCachedLines(
                    growth < 1 ? buildGeometry(world, animation, radius)
                        : animation.lines.computeIfAbsent(radius, r -> buildGeometry(world, animation, r)));
            }
        }
    }

    private static void color(int rgb, float alpha) {
        GL11.glColor4f(ColorMath.red(rgb), ColorMath.green(rgb), ColorMath.blue(rgb), alpha);
    }

    private static void drawMesh(boolean seams) {
        if (displayLists != 0) GL11.glCallList(displayLists + (seams ? 1 : 0));
        else SpoceMesh.UNIT.emit(seams);
    }

    private static void releaseResources() {
        if (shader != null) shader.close();
        if (displayLists != 0) GL11.glDeleteLists(displayLists, 2);
        shader = null;
        shaderFailed = false;
        displayLists = 0;
    }

    private static float[] buildGeometry(World world, Animation effect, double radius) {
        VERTICES.clear();
        // Test a conservative shell around cell centers before accessing the world.
        double inner = Math.max(0, radius - 1.5);
        double innerSq = inner * inner, outerSq = (radius + 1.5) * (radius + 1.5);
        int radInt = (int) Math.ceil(radius + 1.0);
        int cx = (int) Math.floor(effect.x), cy = (int) Math.floor(effect.y), cz = (int) Math.floor(effect.z);

        for (int dx = -radInt; dx <= radInt; dx++) {
            double x = cx + dx + 0.5 - effect.x;
            for (int dy = -radInt; dy <= radInt; dy++) {
                double y = cy + dy + 0.5 - effect.y;
                double xy = x * x + y * y;
                if (xy > outerSq) continue;
                for (int dz = -radInt; dz <= radInt; dz++) {
                    int wx = cx + dx, wy = cy + dy, wz = cz + dz;
                    double z = wz + 0.5 - effect.z;
                    double distanceSq = xy + z * z;
                    if (distanceSq < innerSq || distanceSq > outerSq || !world.blockExists(wx, wy, wz)) continue;
                    Block block = world.getBlock(wx, wy, wz);
                    if (block.isAir(world, wx, wy, wz)) continue;

                    AxisAlignedBB bb = block.getSelectedBoundingBoxFromPool(world, wx, wy, wz);
                    if (bb == null) continue;

                    AxisAlignedBB box = bb.getOffsetBoundingBox(-effect.x, -effect.y, -effect.z);
                    if (isBoxIntersectingSphere(box, radius)) {
                        for (ForgeDirection dir : ForgeDirection.VALID_DIRECTIONS) {
                            int nx = wx + dir.offsetX, ny = wy + dir.offsetY, nz = wz + dir.offsetZ;
                            if (!world.blockExists(nx, ny, nz) || !world.getBlock(nx, ny, nz)
                                .isOpaqueCube()) {
                                appendAABBFace(dir, box, radius);
                            }
                        }
                    }
                }
            }
        }
        return VERTICES.toFloatArray();
    }

    private static boolean isBoxIntersectingSphere(AxisAlignedBB b, double r) {
        double dmin = 0, rSq = r * r;
        if (0 < b.minX) dmin += b.minX * b.minX;
        else if (0 > b.maxX) dmin += b.maxX * b.maxX;
        if (0 < b.minY) dmin += b.minY * b.minY;
        else if (0 > b.maxY) dmin += b.maxY * b.maxY;
        if (0 < b.minZ) dmin += b.minZ * b.minZ;
        else if (0 > b.maxZ) dmin += b.maxZ * b.maxZ;
        if (dmin > rSq) return false;
        double dmax = 0;
        dmax += Math.max(b.minX * b.minX, b.maxX * b.maxX);
        dmax += Math.max(b.minY * b.minY, b.maxY * b.maxY);
        dmax += Math.max(b.minZ * b.minZ, b.maxZ * b.maxZ);
        return dmax >= rSq;
    }

    private static void appendAABBFace(ForgeDirection face, AxisAlignedBB box, double R) {
        double planeW, minU, maxU, minV, maxV;
        switch (face) {
            case UP:
                planeW = box.maxY;
                minU = box.minX;
                maxU = box.maxX;
                minV = box.minZ;
                maxV = box.maxZ;
                break;
            case DOWN:
                planeW = box.minY;
                minU = box.minX;
                maxU = box.maxX;
                minV = box.minZ;
                maxV = box.maxZ;
                break;
            case SOUTH:
                planeW = box.maxZ;
                minU = box.minX;
                maxU = box.maxX;
                minV = box.minY;
                maxV = box.maxY;
                break;
            case NORTH:
                planeW = box.minZ;
                minU = box.minX;
                maxU = box.maxX;
                minV = box.minY;
                maxV = box.maxY;
                break;
            case EAST:
                planeW = box.maxX;
                minU = box.minZ;
                maxU = box.maxZ;
                minV = box.minY;
                maxV = box.maxY;
                break;
            case WEST:
                planeW = box.minX;
                minU = box.minZ;
                maxU = box.maxZ;
                minV = box.minY;
                maxV = box.maxY;
                break;
            default:
                return;
        }
        double r2 = R * R - planeW * planeW;
        if (r2 <= 0) return;
        double r = Math.sqrt(r2);
        if (r < minU || -r > maxU || r < minV || -r > maxV) return;
        double rp = planeW + (face.offsetY + face.offsetX + face.offsetZ > 0 ? 0.005 : -0.005);
        int ac = 1;
        angleScratch[0] = 0.0;
        ac = addCos(angleScratch, ac, minU / r);
        ac = addCos(angleScratch, ac, maxU / r);
        ac = addSin(angleScratch, ac, minV / r);
        ac = addSin(angleScratch, ac, maxV / r);
        Arrays.sort(angleScratch, 0, ac);
        for (int i = 0; i < ac; i++) {
            double aStart = angleScratch[i], aEnd = (i + 1 < ac) ? angleScratch[i + 1] : Math.PI * 2.0;
            if (aEnd - aStart < 1E-4) continue;
            double aMid = (aStart + aEnd) * 0.5;
            if (r * Math.cos(aMid) < minU - 1E-4 || r * Math.cos(aMid) > maxU + 1E-4
                || r * Math.sin(aMid) < minV - 1E-4
                || r * Math.sin(aMid) > maxV + 1E-4) continue;
            // Bound chord error below the 0.005-block face offset, even on a full circle.
            int segments = (int) Math.ceil((aEnd - aStart) * Math.sqrt(32 * r));
            double u = r * Math.cos(aStart), v = r * Math.sin(aStart);
            for (int j = 1; j <= segments; j++) {
                addVert(face, u, v, rp);
                double angle = aStart + (aEnd - aStart) * j / segments;
                u = r * Math.cos(angle);
                v = r * Math.sin(angle);
                addVert(face, u, v, rp);
            }
        }
    }

    private static void addVert(ForgeDirection face, double u, double v, double p) {
        if (face == ForgeDirection.UP || face == ForgeDirection.DOWN) {
            VERTICES.add((float) u);
            VERTICES.add((float) p);
            VERTICES.add((float) v);
        } else if (face == ForgeDirection.SOUTH || face == ForgeDirection.NORTH) {
            VERTICES.add((float) u);
            VERTICES.add((float) v);
            VERTICES.add((float) p);
        } else {
            VERTICES.add((float) p);
            VERTICES.add((float) v);
            VERTICES.add((float) u);
        }
    }

    private static int addCos(double[] b, int c, double v) {
        if (v < -1.0 || v > 1.0) return c;
        double a = Math.acos(v);
        b[c++] = a;
        b[c++] = Math.PI * 2.0 - a;
        return c;
    }

    private static int addSin(double[] b, int c, double v) {
        if (v < -1.0 || v > 1.0) return c;
        double a = Math.asin(v);
        b[c++] = (a < 0 ? a + Math.PI * 2.0 : a);
        b[c++] = Math.PI - a;
        return c;
    }

    private static void drawCachedLines(float[] v) {
        if (v.length == 0) return;
        GL11.glBegin(GL11.GL_LINES);
        for (int i = 0; i < v.length; i += 3) GL11.glVertex3f(v[i], v[i + 1], v[i + 2]);
        GL11.glEnd();
    }
}
