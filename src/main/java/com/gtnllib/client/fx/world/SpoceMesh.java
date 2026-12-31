package com.gtnllib.client.fx.world;

import java.nio.ByteBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;

@SideOnly(Side.CLIENT)
public class SpoceMesh {

    private static final int SUBDIVISIONS = 2;
    // Each original edge borders two face fans. On a closed sphere V = F / 2 + 2.
    static final int INDEX_COUNT = 90 * 2 * 3 * (1 << (2 * SUBDIVISIONS));
    private static final int VERTEX_COUNT = INDEX_COUNT / 6 + 2;
    static final int STRIDE = 4 * Float.BYTES;
    static final SpoceMesh UNIT = new SpoceMesh();

    private final float[] points = new float[VERTEX_COUNT * 4];
    private final short[] triangles = new short[INDEX_COUNT];

    private SpoceMesh() {
        new Builder().build();
    }

    ByteBuffer vertices() {
        ByteBuffer data = BufferUtils.createByteBuffer(points.length * Float.BYTES);
        data.asFloatBuffer()
            .put(points);
        return data;
    }

    ByteBuffer indices() {
        ByteBuffer data = BufferUtils.createByteBuffer(triangles.length * Short.BYTES);
        data.asShortBuffer()
            .put(triangles);
        return data;
    }

    void emit(boolean seams) {
        GL11.glBegin(seams ? GL11.GL_LINES : GL11.GL_TRIANGLES);
        for (int i = 0; i < triangles.length; i++) {
            int a = triangles[i] * 4;
            if (!seams) {
                GL11.glVertex3f(points[a], points[a + 1], points[a + 2]);
                continue;
            }
            int b = triangles[i % 3 == 2 ? i - 2 : i + 1] * 4;
            // Adjacent faces wind in opposite directions. Only emit the shared arc once.
            if (a < b && points[a + 3] == 0 && points[b + 3] == 0) {
                GL11.glVertex3f(points[a], points[a + 1], points[a + 2]);
                GL11.glVertex3f(points[b], points[b + 1], points[b + 2]);
            }
        }
        GL11.glEnd();
    }

    private class Builder {

        private final Int2IntOpenHashMap midpoints = new Int2IntOpenHashMap();
        private int size, cursor;

        private void build() {
            midpoints.defaultReturnValue(-1);
            for (double[] v : BuckyBallGeometry.vertices) add(v[0], v[1], v[2], 0);
            for (int[] edge : BuckyBallGeometry.edges) {
                int a = edge[0], b = edge[1];
                // The two other edges at a identify the faces on either side of ab.
                for (int[] other : BuckyBallGeometry.edges) {
                    if (other == edge) continue;
                    if (other[0] == a) fan(a, b, other[1]);
                    else if (other[1] == a) fan(a, b, other[0]);
                }
            }
            if (size != VERTEX_COUNT || cursor != INDEX_COUNT)
                throw new IllegalStateException("Incomplete sphere mesh");
        }

        private int add(double x, double y, double z, float distance) {
            int offset = size * 4;
            points[offset] = (float) x;
            points[offset + 1] = (float) y;
            points[offset + 2] = (float) z;
            points[offset + 3] = distance;
            return size++;
        }

        private void fan(int ia, int ib, int ic) {
            double[] a = BuckyBallGeometry.vertices.get(ia);
            double[] b = BuckyBallGeometry.vertices.get(ib);
            double[] c = BuckyBallGeometry.vertices.get(ic);
            double ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
            double vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
            double x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx;
            double orientation = a[0] * x + a[1] * y + a[2] * z;
            double scale = Math.copySign(1 / Math.sqrt(x * x + y * y + z * z), orientation);
            int center = faceCenter(x * scale, y * scale, z * scale);
            if (orientation < 0) split(ia, ib, center, SUBDIVISIONS);
            else split(ib, ia, center, SUBDIVISIONS);
        }

        private int faceCenter(double x, double y, double z) {
            for (int i = BuckyBallGeometry.vertices.size(); i < size; i++) {
                int p = i * 4;
                if (points[p + 3] == 1 && points[p] * x + points[p + 1] * y + points[p + 2] * z > 0.999999) return i;
            }
            return add(x, y, z, 1);
        }

        private int midpoint(int a, int b) {
            int key = Math.min(a, b) << 16 | Math.max(a, b);
            int id = midpoints.get(key);
            if (id >= 0) return id;
            int i = a * 4, j = b * 4;
            float x = points[i] + points[j], y = points[i + 1] + points[j + 1], z = points[i + 2] + points[j + 2];
            // Normalize the linear edge field with the position to keep seams on the surface.
            float scale = (float) (1 / Math.sqrt(x * x + y * y + z * z));
            id = add(x * scale, y * scale, z * scale, (points[i + 3] + points[j + 3]) * scale);
            midpoints.put(key, id);
            return id;
        }

        private void split(int a, int b, int c, int level) {
            if (level == 0) {
                triangles[cursor++] = (short) a;
                triangles[cursor++] = (short) b;
                triangles[cursor++] = (short) c;
                return;
            }
            int ab = midpoint(a, b), bc = midpoint(b, c), ca = midpoint(c, a);
            split(a, ab, ca, level - 1);
            split(ab, b, bc, level - 1);
            split(ca, bc, c, level - 1);
            split(ab, bc, ca, level - 1);
        }
    }
}
