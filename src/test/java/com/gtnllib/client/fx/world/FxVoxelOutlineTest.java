package com.gtnllib.client.fx.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

public class FxVoxelOutlineTest {

    private static Set<String> drawn(LongOpenHashSet blocks) {
        Set<String> edges = new TreeSet<>();
        float[] lines = FxVoxelOutline.mergedLines(blocks);
        for (int i = 0; i < lines.length; i += 6) {
            int axis = lines[i + 3] - lines[i] > 0.5f ? 0 : lines[i + 4] - lines[i + 1] > 0.5f ? 1 : 2;
            edges.add(edge(axis, Math.round(lines[i]), Math.round(lines[i + 1]), Math.round(lines[i + 2])));
        }
        assertEquals(lines.length / 6, edges.size(), "no edge is drawn twice");
        return edges;
    }

    // An edge shows unless the blocks around it are all alike or form a flat surface.
    private static Set<String> expected(LongOpenHashSet blocks, int from, int to) {
        Set<String> edges = new TreeSet<>();
        for (int x = from; x <= to; x++) for (int y = from; y <= to; y++) for (int z = from; z <= to; z++) {
            boolean own = has(blocks, x, y, z), west = has(blocks, x - 1, y, z), below = has(blocks, x, y - 1, z),
                north = has(blocks, x, y, z - 1);
            if (bends(own, below, north, has(blocks, x, y - 1, z - 1))) edges.add(edge(0, x, y, z));
            if (bends(own, west, north, has(blocks, x - 1, y, z - 1))) edges.add(edge(1, x, y, z));
            if (bends(own, west, below, has(blocks, x - 1, y - 1, z))) edges.add(edge(2, x, y, z));
        }
        return edges;
    }

    private static boolean bends(boolean own, boolean first, boolean second, boolean across) {
        return (own != first || second != across) && (own != second || first != across);
    }

    private static boolean has(LongOpenHashSet blocks, int x, int y, int z) {
        return blocks.contains(FxVoxelOutline.pack(x, y, z));
    }

    private static String edge(int axis, int x, int y, int z) {
        return axis + " " + x + " " + y + " " + z;
    }

    @Test
    void mergedEdges() {
        Random random = new Random(5);
        for (int round = 0; round < 20; round++) {
            LongOpenHashSet blocks = new LongOpenHashSet();
            for (int x = -5; x < 5; x++) for (int y = -5; y < 5; y++)
                for (int z = -5; z < 5; z++) if (random.nextInt(20) < round) blocks.add(FxVoxelOutline.pack(x, y, z));
            Set<String> near = expected(blocks, -6, 6);
            assertEquals(near, drawn(blocks), "set " + round);
            // A block far away makes the set too wide to be kept as bits.
            blocks.add(FxVoxelOutline.pack(900_000, 200, -900_000));
            assertEquals(near.size() + 12, drawn(blocks).size(), "set " + round + " with a far block");
        }
    }
}
