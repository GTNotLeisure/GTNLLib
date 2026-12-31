package com.gtnllib.client.fx.world;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * The blocks of a mesh: where each one is and what it is. A block is known by its index in the position arrays.
 * Looking blocks up by position is cheap for positions near the last one, so this is for one thread at a time.
 */
@SideOnly(Side.CLIENT)
public class FxBlockCells {

    /** The 16-block cube that starts at a multiple of 16 on each axis. */
    public static class Cube {

        public final int index, x, y, z;
        // One more than the block's index, so that 0 is an empty position.
        private final int[] blocks = new int[4096];
        private Part last;

        private Cube(int index, int x, int y, int z) {
            this.index = index;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    /** Blocks of one cube in the order they were given, at most {@link FxBlockMesh#PART_BLOCKS} of them. */
    public record Part(Cube cube, IntArrayList cells) {}

    public final World source;
    public final int size;
    /** Every block is in one of these, which are in the order of their first block. */
    public final List<Part> parts = new ArrayList<>();
    private final int[] xs, ys, zs;
    private final Block[] blocks;
    private final int[] metas;
    private final Long2ObjectOpenHashMap<Cube> cubes = new Long2ObjectOpenHashMap<>();
    private int lastX = Integer.MIN_VALUE, lastY, lastZ;
    private Cube last;
    private FxBlockCells compared;
    private boolean[] changed;
    // 0 where nobody has looked yet, 1 for open blocks and 2 for enclosed ones.
    private final byte[] enclosed;

    /**
     * @param source read again every time, so it may still be filled while parts of it are drawn already
     */
    public FxBlockCells(World source, int[] xs, int[] ys, int[] zs) {
        this(source, xs, ys, zs, null, null);
    }

    /**
     * @param source keeps these blocks for as long as they are drawn
     * @param blocks the block at every position
     * @param metas  their metadata, or -1 to read one when it is first needed
     */
    public FxBlockCells(World source, int[] xs, int[] ys, int[] zs, Block[] blocks, int[] metas) {
        this.source = source;
        size = xs.length;
        this.xs = xs;
        this.ys = ys;
        this.zs = zs;
        this.blocks = blocks;
        this.metas = metas;
        enclosed = blocks == null ? null : new byte[size];
        for (int cell = 0; cell < size; cell++) {
            int x = xs[cell], y = ys[cell], z = zs[cell];
            Cube cube = cube(x >> 4, y >> 4, z >> 4);
            if (cube == null) {
                cube = last = new Cube(cubes.size(), x & ~15, y & ~15, z & ~15);
                cubes.put(FxVoxelOutline.pack(lastX, lastY, lastZ), cube);
            }
            cube.blocks[inCube(x, y, z)] = cell + 1;
            if (cube.last == null || cube.last.cells.size() >= FxBlockMesh.PART_BLOCKS)
                parts.add(cube.last = new Part(cube, new IntArrayList()));
            cube.last.cells.add(cell);
        }
    }

    private static int inCube(int x, int y, int z) {
        return (x & 15) << 8 | (y & 15) << 4 | z & 15;
    }

    /**
     * The cube at a position divided by 16, or null when it has no blocks.
     */
    public Cube cube(int x, int y, int z) {
        if (x != lastX || y != lastY || z != lastZ) {
            lastX = x;
            lastY = y;
            lastZ = z;
            last = cubes.get(FxVoxelOutline.pack(x, y, z));
        }
        return last;
    }

    public int cubes() {
        return cubes.size();
    }

    public Iterable<Cube> all() {
        return cubes.values();
    }

    /**
     * Index of the block at a position, or -1.
     */
    public int at(int x, int y, int z) {
        Cube cube = cube(x >> 4, y >> 4, z >> 4);
        return cube == null ? -1 : cube.blocks[inCube(x, y, z)] - 1;
    }

    public int x(int cell) {
        return xs[cell];
    }

    public int y(int cell) {
        return ys[cell];
    }

    public int z(int cell) {
        return zs[cell];
    }

    public Block block(int cell) {
        return blocks == null ? source.getBlock(xs[cell], ys[cell], zs[cell]) : blocks[cell];
    }

    public int meta(int cell) {
        if (metas != null && metas[cell] >= 0) return metas[cell];
        int meta = source.getBlockMetadata(xs[cell], ys[cell], zs[cell]);
        if (metas != null) metas[cell] = meta;
        return meta;
    }

    public TileEntity tile(int cell) {
        return source.getTileEntity(xs[cell], ys[cell], zs[cell]);
    }

    /**
     * Whether full blocks stand on all sides of a block, so that nothing of it can be seen.
     */
    public boolean isEnclosed(int cell) {
        // Without fixed blocks the source may still be filled.
        if (enclosed == null) return findEnclosed(cell);
        if (enclosed[cell] == 0) enclosed[cell] = (byte) (findEnclosed(cell) ? 2 : 1);
        return enclosed[cell] == 2;
    }

    /**
     * Finds all enclosed blocks ahead of time, which a worker can do.
     */
    public void findEnclosed() {
        for (int cell = 0; cell < size; cell++) isEnclosed(cell);
    }

    private boolean findEnclosed(int cell) {
        int x = xs[cell], y = ys[cell], z = zs[cell];
        // Six direct reads suffice away from cube boundaries.
        if (inside(x) && inside(y) && inside(z)) {
            int[] indices = cube(x >> 4, y >> 4, z >> 4).blocks;
            int local = inCube(x, y, z);
            return isFull(indices[local - 256]) && isFull(indices[local + 256])
                && isFull(indices[local - 16])
                && isFull(indices[local + 16])
                && isFull(indices[local - 1])
                && isFull(indices[local + 1]);
        }
        return isFull(x - 1, y, z) && isFull(x + 1, y, z)
            && isFull(x, y - 1, z)
            && isFull(x, y + 1, z)
            && isFull(x, y, z - 1)
            && isFull(x, y, z + 1);
    }

    private static boolean inside(int coordinate) {
        int local = coordinate & 15;
        return local > 0 && local < 15;
    }

    private boolean isFull(int entry) {
        return entry != 0 && block(entry - 1).isOpaqueCube();
    }

    private boolean isFull(int x, int y, int z) {
        return isFull(at(x, y, z) + 1);
    }

    /**
     * Finds the changes since some other blocks ahead of time, so {@link #changedSince} has them ready. The others may
     * be drawn meanwhile, so a worker can do it.
     */
    public void compare(FxBlockCells before) {
        changed = findChanged(before);
        compared = before;
    }

    /**
     * Whether something in or next to a cube differs from the other blocks, by the index of the cube.
     */
    public boolean[] changedSince(FxBlockCells before) {
        if (compared != before) compare(before);
        boolean[] result = changed;
        compared = null;
        changed = null;
        return result;
    }

    private boolean[] findChanged(FxBlockCells before) {
        boolean[] touched = new boolean[cubes()];
        int kept = 0, old = -1;
        for (int cell = 0; cell < size; cell++) {
            // Both lists mostly have the same blocks in the same order.
            old = find(cell, before, old + 1);
            if (old >= 0) kept++;
            if (old < 0 || !same(cell, before, old)) touch(xs[cell], ys[cell], zs[cell], touched);
        }
        for (int gone = 0; gone < before.size && kept < before.size; gone++) {
            int x = before.xs[gone], y = before.ys[gone], z = before.zs[gone];
            if (at(x, y, z) >= 0) continue;
            kept++;
            touch(x, y, z, touched);
        }
        return touched;
    }

    // Faces and connected textures depend on the blocks around, so a block at the edge of a cube touches its
    // neighbours.
    public void touch(int x, int y, int z, boolean[] touched) {
        touch(x, y, z, touched, null, 0);
    }

    /**
     * Marks cubes whose faces depend on this cell and optionally adjusts their count of hidden neighbours.
     * A corner cell affects up to eight cubes, an interior cell only its own.
     */
    public void touch(int x, int y, int z, boolean[] touched, int[] counts, int delta) {
        for (int cx = x - 1 >> 4; cx <= x + 1 >> 4; cx++) {
            for (int cy = y - 1 >> 4; cy <= y + 1 >> 4; cy++) {
                for (int cz = z - 1 >> 4; cz <= z + 1 >> 4; cz++) {
                    Cube cube = cube(cx, cy, cz);
                    if (cube == null) continue;
                    touched[cube.index] = true;
                    if (counts != null) counts[cube.index] += delta;
                }
            }
        }
    }

    // One with a tile entity may always have changed.
    private boolean same(int cell, FxBlockCells others, int other) {
        return block(cell) == others.block(other) && meta(cell) == others.meta(other)
            && !block(cell).hasTileEntity(meta(cell));
    }

    // Leaves the last cube of the others alone, as another thread may be using it.
    private int find(int cell, FxBlockCells others, int guess) {
        int x = xs[cell], y = ys[cell], z = zs[cell];
        if (guess < others.size && others.xs[guess] == x && others.ys[guess] == y && others.zs[guess] == z)
            return guess;
        Cube cube = others.cubes.get(FxVoxelOutline.pack(x >> 4, y >> 4, z >> 4));
        return cube == null ? -1 : cube.blocks[inCube(x, y, z)] - 1;
    }
}
