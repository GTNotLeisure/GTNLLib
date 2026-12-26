package com.gtnllib.client.fx.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;

import org.junit.jupiter.api.Test;

public class FxBlockFacesTest {

    private static final float[] PARALLEL = { 0.01f, 0, 0, 0, 0, -0.02f, 0, 0, 0, 0, -0.001f, 0, 0.1f, 0.2f, 0, 1 },
        PERSPECTIVE = { 1.2f, 0, 0, 0, 0, 1.7f, 0, 0, 0, 0, -1.001f, -1, 0, 0, -0.1f, 0 };

    private static float[] turned(Random random, float distance) {
        double yaw = random.nextDouble() * 7, pitch = random.nextDouble() * 7;
        float sy = (float) Math.sin(yaw), cy = (float) Math.cos(yaw), sp = (float) Math.sin(pitch),
            cp = (float) Math.cos(pitch);
        return new float[] { cy, sy * sp, -sy * cp, 0, 0, cp, sp, 0, sy, -cy * sp, cy * cp, 0, 0, 0, -distance, 1 };
    }

    private static double[] seen(float[] projection, float[] modelview, float[] point) {
        double[] eye = new double[4], clip = new double[4];
        for (int row = 0; row < 4; row++)
            for (int i = 0; i < 4; i++) eye[row] += modelview[i * 4 + row] * (i == 3 ? 1 : point[i]);
        for (int row = 0; row < 4; row++) for (int i = 0; i < 4; i++) clip[row] += projection[i * 4 + row] * eye[i];
        return new double[] { clip[0] / clip[3], clip[1] / clip[3] };
    }

    @Test
    void frontFaces() {
        Random random = new Random(7);
        double[] view = new double[4];
        int[] fronts = new int[2];
        for (int run = 0; run < 20_000; run++) {
            float[] projection = run % 2 == 0 ? PARALLEL : PERSPECTIVE, modelview = turned(random, 30);
            boolean clockwise = random.nextBoolean(), up = random.nextBoolean();
            int axis = random.nextInt(3);
            float[][] corners = new float[3][3];
            for (float[] corner : corners) for (int i = 0; i < 3; i++) corner[i] = random.nextFloat() * 10 - 5;
            corners[1][axis] = corners[2][axis] = corners[0][axis];
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            float area = (corners[1][u] - corners[0][u]) * (corners[2][v] - corners[0][v])
                - (corners[1][v] - corners[0][v]) * (corners[2][u] - corners[0][u]);
            if (area > 0 != up) {
                float[] swap = corners[1];
                corners[1] = corners[2];
                corners[2] = swap;
            }
            double[] a = seen(projection, modelview, corners[0]), b = seen(projection, modelview, corners[1]),
                c = seen(projection, modelview, corners[2]);
            double turn = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
            if (Math.abs(turn) < 1e-7) continue;
            FxBlockFaces.view(projection, modelview, clockwise, view);
            double front = (up ? 1 : -1) * (view[axis] + corners[0][axis] * view[3]);
            assertEquals(
                turn > 0 != clockwise,
                front > 0,
                "a face is left out exactly when the card would not draw it");
            fronts[front > 0 ? 1 : 0]++;
        }
        assertEquals(true, fronts[0] > 1000 && fronts[1] > 1000, "both kinds of faces were tried");
    }
}
