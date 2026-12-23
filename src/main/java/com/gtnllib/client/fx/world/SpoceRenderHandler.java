package com.gtnllib.client.fx.world;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.WorldEvent;

import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.gtnhlib.eventbus.EventBusSubscriber;
import com.gtnewhorizon.gtnhlib.eventbus.Phase;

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
        if (event.world.isRemote) clearAll();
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
        double ticks = world.getTotalWorldTime() + (double) partial;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_LINE_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(x, y, z);
            GL11.glScalef(effect.scale(), effect.scale(), effect.scale());
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glDepthMask(false);
            for (SpoceEffect.Layer layer : effect.layers()) {
                float radius = (float) (layer.radius() * growth);
                float time = (float) ((ticks * effect.speed() * layer.rotationMultiplier()) % 720);
                float red = ((layer.rgb() >> 16) & 255) / 255f;
                float green = ((layer.rgb() >> 8) & 255) / 255f;
                float blue = (layer.rgb() & 255) / 255f;
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glColor4f(red, green, blue, layer.alpha() * 0.3f);
                drawSphere(radius);
                GL11.glPushMatrix();
                GL11.glRotatef(time, 0, 1, 0);
                GL11.glRotatef(time * 0.5f, 1, 0, 0);
                GL11.glColor4f(red * 1.2f, green * 1.2f, blue * 1.2f, layer.alpha() * 0.8f);
                GL11.glLineWidth(2.0f);
                drawBuckyBall(radius + 0.02f);
                GL11.glPopMatrix();
                if (layer.terrain() && animation != null) {
                    GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                    GL11.glLineWidth(4.0f);
                    GL11.glColor4f(red * 1.5f, green * 1.5f, blue * 1.5f, layer.alpha());
                    double actual = radius * effect.scale();
                    GL11.glPushMatrix();
                    float inverse = 1 / effect.scale();
                    GL11.glScalef(inverse, inverse, inverse);
                    drawCachedLines(
                        growth < 1 ? buildGeometry(world, animation, actual)
                            : animation.lines.computeIfAbsent(actual, r -> buildGeometry(world, animation, r)));
                    GL11.glPopMatrix();
                }
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private static float[] buildGeometry(World world, Animation effect, double radius) {
        VERTICES.clear();
        if (radius > 64) return new float[0];
        int radInt = (int) Math.ceil(radius + 1.0);
        int cx = (int) Math.floor(effect.x), cy = (int) Math.floor(effect.y), cz = (int) Math.floor(effect.z);

        for (int dx = -radInt; dx <= radInt; dx++) {
            for (int dy = -radInt; dy <= radInt; dy++) {
                for (int dz = -radInt; dz <= radInt; dz++) {
                    int wx = cx + dx, wy = cy + dy, wz = cz + dz;
                    Block block = world.getBlock(wx, wy, wz);
                    if (block.isAir(world, wx, wy, wz)) continue;

                    AxisAlignedBB bb = block.getSelectedBoundingBoxFromPool(world, wx, wy, wz);
                    if (bb == null) continue;

                    AxisAlignedBB box = bb.getOffsetBoundingBox(-effect.x, -effect.y, -effect.z);
                    if (isBoxIntersectingSphere(box, radius)) {
                        for (ForgeDirection dir : ForgeDirection.VALID_DIRECTIONS) {
                            if (!world.getBlock(wx + dir.offsetX, wy + dir.offsetY, wz + dir.offsetZ)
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
            for (int j = 0; j < 8; j++) {
                double a1 = aStart + (aEnd - aStart) * j / 8.0, a2 = aStart + (aEnd - aStart) * (j + 1) / 8.0;
                addVert(face, r * Math.cos(a1), r * Math.sin(a1), rp);
                addVert(face, r * Math.cos(a2), r * Math.sin(a2), rp);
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
        Tessellator t = Tessellator.instance;
        t.startDrawing(GL11.GL_LINES);
        for (int i = 0; i < v.length; i += 3) t.addVertex(v[i], v[i + 1], v[i + 2]);
        t.draw();
    }

    private static final double[] SPHERE = unitSphere(24);

    private static double[] unitSphere(int segments) {
        double[] vertices = new double[segments * segments * 12];
        int index = 0;
        for (int i = 0; i < segments; i++) {
            for (int j = 0; j < segments; j++) {
                for (int corner = 0; corner < 4; corner++) {
                    double p = Math.PI * (i + (corner == 1 || corner == 2 ? 1 : 0)) / segments;
                    double angle = 2 * Math.PI * (j + corner / 2) / segments;
                    vertices[index++] = Math.sin(p) * Math.cos(angle);
                    vertices[index++] = Math.cos(p);
                    vertices[index++] = Math.sin(p) * Math.sin(angle);
                }
            }
        }
        return vertices;
    }

    private static void drawSphere(double radius) {
        Tessellator tess = Tessellator.instance;
        tess.startDrawingQuads();
        for (int i = 0; i < SPHERE.length; i += 3) {
            tess.addVertex(radius * SPHERE[i], radius * SPHERE[i + 1], radius * SPHERE[i + 2]);
        }
        tess.draw();
    }

    private static void drawBuckyBall(float r) {
        Tessellator t = Tessellator.instance;
        t.startDrawing(GL11.GL_LINES);
        for (int[] e : BuckyBallGeometry.edges) {
            double[] v1 = BuckyBallGeometry.vertices.get(e[0]), v2 = BuckyBallGeometry.vertices.get(e[1]);
            t.addVertex(v1[0] * r, v1[1] * r, v1[2] * r);
            t.addVertex(v2[0] * r, v2[1] * r, v2[2] * r);
        }
        t.draw();
    }
}
