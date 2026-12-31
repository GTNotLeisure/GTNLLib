package com.gtnllib.client.fx.world;

import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;

/**
 * Line outlines around sets of whole blocks, drawn into the current GL coordinate space. Block positions are packed
 * with {@link #pack(int, int, int)}; each axis keeps 21 signed bits.
 * <p>
 * The {@code *Lines} methods return line vertices (x, y, z per vertex, two vertices per line) so callers can keep
 * them while the set does not change and only {@link #draw} them every frame.
 */
@SideOnly(Side.CLIENT)
public class FxVoxelOutline {

    private static final double LIFT = 0.003;
    private static final int ALL = (1 << 9) - 1, ALL_NEAR = (1 << 27) - 1;

    private FxVoxelOutline() {}

    public static long pack(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }

    public static int unpackX(long packed) {
        return (int) (packed << 1 >> 43);
    }

    public static int unpackY(long packed) {
        return (int) (packed << 22 >> 43);
    }

    public static int unpackZ(long packed) {
        return (int) (packed << 43 >> 43);
    }

    /**
     * One slightly enlarged box per block, like vanilla's block highlight.
     *
     * @param blocks packed block positions
     * @return line vertices
     */
    public static float[] boxLines(LongSet blocks) {
        FloatArrayList lines = new FloatArrayList(blocks.size() * 72);
        LongIterator iterator = blocks.iterator();
        while (iterator.hasNext()) {
            long packed = iterator.nextLong();
            int x = unpackX(packed), y = unpackY(packed), z = unpackZ(packed);
            box(lines, x - LIFT, y - LIFT, z - LIFT, x + 1 + LIFT, y + 1 + LIFT, z + 1 + LIFT);
        }
        // Each box contributes exactly twelve edges.
        return lines.elements();
    }

    /**
     * The outline of the whole set as one shape: an edge is drawn only where the surface bends, so edges between two
     * touching blocks disappear.
     *
     * @param blocks packed block positions
     * @return line vertices
     */
    public static float[] mergedLines(LongSet blocks) {
        FloatArrayList lines = new FloatArrayList();
        Grid grid = new Grid(blocks);
        LongIterator iterator = blocks.iterator();
        while (iterator.hasNext()) {
            long packed = iterator.nextLong();
            int x = unpackX(packed), y = unpackY(packed), z = unpackZ(packed);
            int near = grid.near(x, y, z);
            if (near == ALL_NEAR) continue;
            for (int axis = 0; axis < 3; axis++) {
                int around = around(near, axis);
                if (around == ALL) continue;
                for (int i = 0; i < 4; i++) {
                    int first = i & 1, second = i >> 1, cells = 0;
                    for (int cell = 0; cell < 4; cell++)
                        cells |= (around >> first + (cell & 1) + 3 * (second + (cell >> 1)) & 1) << cell;
                    // Up to four blocks share an edge, and the first of them draws it.
                    if ((cells & (1 << 3 - i) - 1) == 0) edge(
                        lines,
                        cells,
                        x + offset(axis, 0, first, second),
                        y + offset(axis, 1, first, second),
                        z + offset(axis, 2, first, second),
                        axis);
                }
            }
        }
        return lines.toFloatArray();
    }

    /** Which blocks are in the set, as bits where the set is compact enough for that. */
    private static class Grid {

        private static final long MOST = 1L << 26;

        private final LongSet blocks;
        private final long[] bits;
        private int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, sizeX, sizeY;

        private Grid(LongSet blocks) {
            this.blocks = blocks;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            LongIterator iterator = blocks.iterator();
            while (iterator.hasNext()) {
                long packed = iterator.nextLong();
                int x = unpackX(packed), y = unpackY(packed), z = unpackZ(packed);
                minX = Math.min(minX, x - 1);
                minY = Math.min(minY, y - 1);
                minZ = Math.min(minZ, z - 1);
                maxX = Math.max(maxX, x + 1);
                maxY = Math.max(maxY, y + 1);
                maxZ = Math.max(maxZ, z + 1);
            }
            sizeX = maxX - minX + 1;
            sizeY = maxY - minY + 1;
            double volume = (double) sizeX * sizeY * (maxZ - minZ + 1);
            bits = !blocks.isEmpty() && volume <= MOST ? new long[((int) volume >> 6) + 1] : null;
            if (bits == null) return;
            iterator = blocks.iterator();
            while (iterator.hasNext()) {
                long packed = iterator.nextLong();
                int index = index(unpackX(packed), unpackY(packed), unpackZ(packed));
                bits[index >> 6] |= 1L << index;
            }
        }

        private int index(int x, int y, int z) {
            return ((z - minZ) * sizeY + y - minY) * sizeX + x - minX;
        }

        /** The 3 by 3 by 3 blocks around one as bits, x first and z last. */
        private int near(int x, int y, int z) {
            int near = 0;
            for (int row = 0; row < 9; row++) {
                int ny = y + row % 3 - 1, nz = z + row / 3 - 1;
                if (bits == null) {
                    for (int i = 0; i < 3; i++) if (blocks.contains(pack(x + i - 1, ny, nz))) near |= 1 << 3 * row + i;
                    continue;
                }
                int index = index(x - 1, ny, nz), shift = index & 63;
                long three = bits[index >> 6] >>> shift;
                if (shift > 61) three |= bits[(index >> 6) + 1] << 64 - shift;
                near |= (int) (three & 7) << 3 * row;
            }
            return near;
        }
    }

    /** The 3 by 3 blocks around one, seen along the axis. */
    private static int around(int near, int axis) {
        if (axis == 2) return near >> 9 & ALL;
        int around = 0;
        for (int cell = 0; cell < 9; cell++) {
            int first = cell % 3, second = cell / 3;
            around |= (near >> (axis == 0 ? 1 + 3 * first + 9 * second : second + 3 + 9 * first) & 1) << cell;
        }
        return around;
    }

    /**
     * Draws line vertices made by {@link #boxLines} or {@link #mergedLines}.
     */
    public static void draw(Tessellator tessellator, float[] lines, int rgb, int alpha) {
        if (lines.length == 0) return;
        tessellator.startDrawing(GL11.GL_LINES);
        tessellator.setColorRGBA_I(rgb, alpha);
        for (int i = 0; i < lines.length; i += 3) tessellator.addVertex(lines[i], lines[i + 1], lines[i + 2]);
        tessellator.draw();
    }

    /**
     * Draws one slightly enlarged box per block.
     */
    public static void boxes(Tessellator tessellator, LongSet blocks, int rgb, int alpha) {
        draw(tessellator, boxLines(blocks), rgb, alpha);
    }

    /**
     * Draws the outline of the whole set as one shape.
     *
     * @see #mergedLines(LongSet)
     */
    public static void merged(Tessellator tessellator, LongSet blocks, int rgb, int alpha) {
        draw(tessellator, mergedLines(blocks), rgb, alpha);
    }

    /**
     * Adds the twelve edges of a box to a tessellator that is drawing {@code GL_LINES}.
     */
    public static void box(Tessellator tessellator, double minX, double minY, double minZ, double maxX, double maxY,
        double maxZ) {
        for (int i = 0; i < 4; i++) {
            boolean low = (i & 1) == 0, near = (i >> 1) == 0;
            double y = low ? minY : maxY, z = near ? minZ : maxZ, x = low ? minX : maxX, depth = near ? minY : maxY;
            tessellator.addVertex(minX, y, z);
            tessellator.addVertex(maxX, y, z);
            tessellator.addVertex(x, minY, z);
            tessellator.addVertex(x, maxY, z);
            tessellator.addVertex(x, depth, minZ);
            tessellator.addVertex(x, depth, maxZ);
        }
    }

    private static void box(FloatArrayList lines, double minX, double minY, double minZ, double maxX, double maxY,
        double maxZ) {
        for (int i = 0; i < 4; i++) {
            boolean low = (i & 1) == 0, near = (i >> 1) == 0;
            line(lines, minX, low ? minY : maxY, near ? minZ : maxZ, maxX, low ? minY : maxY, near ? minZ : maxZ);
            line(lines, low ? minX : maxX, minY, near ? minZ : maxZ, low ? minX : maxX, maxY, near ? minZ : maxZ);
            line(lines, low ? minX : maxX, near ? minY : maxY, minZ, low ? minX : maxX, near ? minY : maxY, maxZ);
        }
    }

    private static void line(FloatArrayList lines, double x1, double y1, double z1, double x2, double y2, double z2) {
        lines.add((float) x1);
        lines.add((float) y1);
        lines.add((float) z1);
        lines.add((float) x2);
        lines.add((float) y2);
        lines.add((float) z2);
    }

    /** Offset along {@code coordinate} of an edge or cell that is {@code first}, {@code second} steps off the axis. */
    private static int offset(int axis, int coordinate, int first, int second) {
        if (coordinate == axis) return 0;
        return coordinate == (axis + 1) % 3 ? first : second;
    }

    private static void edge(FloatArrayList lines, int cells, int x, int y, int z, int axis) {
        int count = Integer.bitCount(cells), shiftFirst = 0, shiftSecond = 0;
        boolean diagonal = count == 2 && (cells & 1) == cells >> 3;
        if (count != 1 && count != 3 && !diagonal) return;
        for (int i = 0; i < 4; i++) {
            if ((cells >> i & 1) != 0) continue;
            shiftFirst += (i & 1) * 2 - 1;
            shiftSecond += (i >> 1) * 2 - 1;
        }
        double liftFirst = Integer.signum(shiftFirst) * LIFT, liftSecond = Integer.signum(shiftSecond) * LIFT;
        double startX = x + lift(axis, 0, liftFirst, liftSecond), startY = y + lift(axis, 1, liftFirst, liftSecond),
            startZ = z + lift(axis, 2, liftFirst, liftSecond);
        line(
            lines,
            startX,
            startY,
            startZ,
            startX + (axis == 0 ? 1 : 0),
            startY + (axis == 1 ? 1 : 0),
            startZ + (axis == 2 ? 1 : 0));
    }

    private static double lift(int axis, int coordinate, double first, double second) {
        if (coordinate == axis) return 0;
        return coordinate == (axis + 1) % 3 ? first : second;
    }
}
