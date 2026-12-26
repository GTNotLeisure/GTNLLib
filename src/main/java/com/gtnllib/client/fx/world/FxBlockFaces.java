package com.gtnllib.client.fx.world;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GLContext;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VAOManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnllib.GTNLLib;
import com.gtnllib.mod.ModList;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * The compiled look of one section of a {@link FxBlockMesh}, which several meshes may draw. Faces that look the same
 * way lie next to each other in the vertex buffer, and many sections can be {@link #join joined} in one buffer. A
 * whole mesh is then drawn with a few calls that leave out the faces turned away from the camera.
 */
@SideOnly(Side.CLIENT)
public class FxBlockFaces {

    /** Sections with more vertices together than this are not joined in one buffer. */
    public static final int JOINED_VERTICES = 1 << 20;

    private static final VertexFormat FORMAT = DefaultVertexFormat.POSITION_TEXTURE_COLOR_LIGHT;
    private static final int VERTEX = FORMAT.getVertexSize(), QUAD = 4 * VERTEX;
    // One side for each direction along an axis, then the faces that look elsewhere, then those that are blended.
    private static final int AXIS_SIDES = 6, OTHER = 6, BLENDED = 7, SIDES = 8;
    private static final int SECTION = 16, FULL_BRIGHT = 0xF000F0;
    // Models may reach a little out of their block.
    private static final int OVERHANG = 1;

    private static final FloatBuffer MATRIX = BufferUtils.createFloatBuffer(16);
    private static final float[] MODELVIEW = new float[16], PROJECTION = new float[16];
    private static final double[] EYE = new double[4];
    private static final List<FxBlockFaces> TRANSLUCENT = new ArrayList<>();
    private static final Comparator<FxBlockFaces> BACK_TO_FRONT = Comparator.comparingDouble(faces -> faces.depth);
    private static boolean facing;
    private static Capture capture;

    private static class Shared {

        private final IVertexArrayObject vao = VAOManager.createMutableVAO(FORMAT, GL11.GL_QUADS);
        // A joined buffer stays interleaved by side even after all but one section have been released.
        private final boolean joined;
        private int users;

        private Shared(boolean joined) {
            this.joined = joined;
        }

        private int id() {
            return vao.getVBO()
                .getId();
        }
    }

    private static class Capture extends DirectTessellator {

        private byte[] sides = new byte[1024];
        private int started, blended;
        private boolean open;

        private Capture() {
            super(MemoryUtilities.memAlloc(1 << 20));
        }

        private void begin() {
            blended = Integer.MAX_VALUE;
            setVertexFormat(FORMAT);
            setTranslation(0, 0, 0);
            setColorOpaque_I(0xFFFFFF);
            setBrightness(FULL_BRIGHT);
            startDrawing(GL11.GL_QUADS);
        }

        @Override
        public void startDrawing(int mode) {
            super.startDrawing(mode);
            started = vertices();
            open = true;
        }

        @Override
        public int draw() {
            int size = vertices() - started;
            if (getDrawMode() == GL11.GL_TRIANGLES) quadsFromTriangles(size / 3);
            else if (getDrawMode() != GL11.GL_QUADS) cutTo(started);
            dropHalfQuad();
            started = vertices();
            open = false;
            return super.draw();
        }

        private int vertices() {
            return (int) ((writePtr - startPtr) / VERTEX);
        }

        private void cutTo(int vertices) {
            writePtr = startPtr + (long) vertices * VERTEX;
        }

        private void dropHalfQuad() {
            cutTo(vertices() - vertices() % 4);
        }

        private void quadsFromTriangles(int triangles) {
            ensureCapacity(triangles * VERTEX);
            long at = startPtr + (long) started * VERTEX;
            for (int i = triangles - 1; i >= 0; i--) {
                long from = at + 3L * i * VERTEX, to = at + (long) i * QUAD;
                MemoryUtilities.memCopy(from + 2 * VERTEX, to + 3 * VERTEX, VERTEX);
                MemoryUtilities.memCopy(from + 2 * VERTEX, to + 2 * VERTEX, VERTEX);
                MemoryUtilities.memCopy(from + VERTEX, to + VERTEX, VERTEX);
                MemoryUtilities.memCopy(from, to, VERTEX);
            }
            cutTo(started + 4 * triangles);
        }

        private FxBlockFaces finish(int x, int y, int z) {
            if (open) draw();
            int quads = vertices() / 4;
            if (quads == 0) return null;
            if (sides.length < quads) sides = new byte[quads * 2];
            FxBlockFaces faces = new FxBlockFaces(x, y, z);
            for (int i = 0; i < quads; i++) {
                sides[i] = i * 4 >= blended ? BLENDED : (byte) sideOf(startPtr + (long) i * QUAD);
                faces.count[sides[i]] += 4;
            }
            int[] next = faces.first;
            for (int side = 1; side < SIDES; side++) next[side] = next[side - 1] + faces.count[side - 1];
            ByteBuffer sorted = MemoryUtilities.memAlloc(quads * QUAD);
            try {
                long to = MemoryUtilities.memAddress0(sorted);
                for (int i = 0; i < quads; i++) {
                    MemoryUtilities.memCopy(startPtr + (long) i * QUAD, to + (long) next[sides[i]] * VERTEX, QUAD);
                    next[sides[i]] += 4;
                }
                for (int side = 0; side < SIDES; side++) next[side] -= faces.count[side];
                Shared shared = new Shared(false);
                shared.vao.getVBO()
                    .allocate(sorted, quads * 4);
                faces.use(shared);
            } finally {
                MemoryUtilities.memFree(sorted);
            }
            return faces;
        }

        private static int sideOf(long quad) {
            int flat = -1;
            for (int axis = 0; axis < 3; axis++) {
                float at = coordinate(quad, 0, axis);
                if (at != coordinate(quad, 1, axis) || at != coordinate(quad, 2, axis)
                    || at != coordinate(quad, 3, axis)) continue;
                if (flat >= 0) return OTHER;
                flat = axis;
            }
            if (flat < 0) return OTHER;
            int u = (flat + 1) % 3, v = (flat + 2) % 3;
            float first = turn(quad, 0, 1, 2, u, v), second = turn(quad, 0, 2, 3, u, v);
            if (first >= 0 && second >= 0 && first + second > 0) return flat * 2;
            return first <= 0 && second <= 0 && first + second < 0 ? flat * 2 + 1 : OTHER;
        }

        private static float turn(long quad, int a, int b, int c, int u, int v) {
            float au = coordinate(quad, a, u), av = coordinate(quad, a, v);
            return (coordinate(quad, b, u) - au) * (coordinate(quad, c, v) - av)
                - (coordinate(quad, b, v) - av) * (coordinate(quad, c, u) - au);
        }

        private static float coordinate(long quad, int vertex, int axis) {
            return MemoryUtilities.memGetFloat(quad + vertex * VERTEX + axis * 4L);
        }
    }

    private final int x, y, z;
    private final int[] first = new int[SIDES], count = new int[SIDES];
    private Shared shared;
    private float depth;
    // Drawn after the faces: what needs another texture, or everything while a shader pack is on.
    private int list, users = 1;

    private FxBlockFaces(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    /**
     * Compiles the section with its lowest corner at the given position. Both draw to {@link Tessellator#instance},
     * which already is drawing quads.
     *
     * @param blended draws what lets the blocks behind it shine through
     * @param models  draws right into a display list, with any texture, or null
     * @return null when nothing was drawn
     */
    public static FxBlockFaces compile(int x, int y, int z, Runnable solid, Runnable blended, Runnable models) {
        // Such packs add more to the vertices of a display list than they can to a buffer.
        boolean listed = ModList.Angelica.isModLoaded() && Packs.inUse();
        FxBlockFaces faces = listed ? null : captured(x, y, z, solid, blended);
        if (!listed && models == null) return faces;
        if (faces == null) faces = new FxBlockFaces(x, y, z);
        faces.list = GL11.glGenLists(1);
        GL11.glNewList(faces.list, GL11.GL_COMPILE);
        try {
            if (listed) {
                // Angelica swaps in its own tessellator while a display list is open, so it is fetched only now.
                Tessellator tessellator = Tessellator.instance;
                tessellator.setTranslation(0, 0, 0);
                tessellator.startDrawingQuads();
                solid.run();
                blended.run();
                tessellator.draw();
            }
            if (models != null) models.run();
        } catch (RuntimeException e) {
            GTNLLib.LOG.debug("Could not finish a block mesh section", e);
        } finally {
            GL11.glEndList();
        }
        return faces;
    }

    private static FxBlockFaces captured(int x, int y, int z, Runnable solid, Runnable blended) {
        if (capture == null) capture = new Capture();
        TessellatorManager.startCapturingDirect(capture);
        try {
            capture.begin();
            solid.run();
            capture.dropHalfQuad();
            capture.blended = capture.vertices();
            blended.run();
            return capture.finish(x, y, z);
        } finally {
            TessellatorManager.stopCapturingDirect();
        }
    }

    /** Returns the current capture position, or -1 when rendering directly to a display list. */
    public static int capturedVertices() {
        return capture != null && Tessellator.instance == capture ? capture.vertices() : -1;
    }

    /**
     * Leaves out the rest of a face whose renderer stopped halfway.
     */
    public static void dropHalfFace() {
        if (capture != null && Tessellator.instance == capture) capture.dropHalfQuad();
    }

    /**
     * Counts one more mesh that calls {@link #release} when it no longer draws this.
     */
    public FxBlockFaces share() {
        users++;
        return this;
    }

    public void release() {
        if (--users > 0) return;
        use(null);
        if (list != 0) GL11.glDeleteLists(list, 1);
        list = 0;
    }

    private void use(Shared other) {
        if (other != null) other.users++;
        if (shared != null && --shared.users == 0) shared.vao.delete();
        shared = other;
    }

    /** Vertices that still have a buffer of their own, which {@link #join} can put together with others. */
    public int loose() {
        return shared != null && !shared.joined ? first[BLENDED] + count[BLENDED] : 0;
    }

    public static boolean canJoin() {
        return GLContext.getCapabilities().OpenGL31;
    }

    /**
     * Moves the faces of several sections, each still {@link #loose}, to one buffer. They are drawn fastest in the
     * order of this list.
     */
    public static void join(List<FxBlockFaces> sections) {
        int vertices = 0;
        for (int i = 0; i < sections.size(); i++) vertices += sections.get(i)
            .loose();
        Shared joined = new Shared(true);
        joined.vao.getVBO()
            .bind();
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long) vertices * VERTEX, GL15.GL_STATIC_DRAW);
        joined.vao.getVBO()
            .unbind();
        int[] next = new int[SIDES];
        for (int side = 1; side < SIDES; side++) {
            next[side] = next[side - 1];
            for (int i = 0; i < sections.size(); i++) next[side] += sections.get(i).count[side - 1];
        }
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, joined.id());
        for (int i = 0; i < sections.size(); i++) {
            FxBlockFaces faces = sections.get(i);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, faces.shared.id());
            for (int side = 0; side < SIDES; side++) {
                int size = faces.count[side];
                if (size > 0) GL31.glCopyBufferSubData(
                    GL31.GL_COPY_READ_BUFFER,
                    GL31.GL_COPY_WRITE_BUFFER,
                    (long) faces.first[side] * VERTEX,
                    (long) next[side] * VERTEX,
                    (long) size * VERTEX);
                faces.first[side] = next[side];
                next[side] += size;
            }
        }
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
        for (int i = 0; i < sections.size(); i++) sections.get(i)
            .use(joined);
    }

    /**
     * Draws these sections with the texture and state set by the caller, blended faces last.
     */
    public static void draw(List<FxBlockFaces> sections) {
        draw(sections, false);
    }

    /** Sorts only blended section ranges, retaining the joined buffer order for opaque faces. */
    public static void draw(List<FxBlockFaces> sections, boolean sortTranslucent) {
        if (sections.isEmpty()) return;
        boolean blended = false, listed = false, joined = false;
        for (int i = 0; i < sections.size(); i++) {
            FxBlockFaces faces = sections.get(i);
            blended |= faces.count[BLENDED] > 0;
            listed |= faces.list != 0;
            joined |= faces.shared != null && faces.shared.joined;
        }
        if (joined) readView();
        drawSides(sections, 0, OTHER);
        for (int i = 0; listed && i < sections.size(); i++) {
            int list = sections.get(i).list;
            if (list != 0) GL11.glCallList(list);
        }
        if (!blended) return;
        if (!sortTranslucent || sections.size() == 1) {
            drawSides(sections, BLENDED, BLENDED);
            return;
        }
        if (!joined || !facing) read(GL11.GL_MODELVIEW_MATRIX, MODELVIEW);
        try {
            for (int i = 0; i < sections.size(); i++) {
                FxBlockFaces faces = sections.get(i);
                if (faces.count[BLENDED] == 0) continue;
                faces.depth = MODELVIEW[2] * faces.x + MODELVIEW[6] * faces.y + MODELVIEW[10] * faces.z;
                TRANSLUCENT.add(faces);
            }
            TRANSLUCENT.sort(BACK_TO_FRONT);
            drawSides(TRANSLUCENT, BLENDED, BLENDED);
        } finally {
            TRANSLUCENT.clear();
        }
    }

    private static void drawSides(List<FxBlockFaces> sections, int firstSide, int lastSide) {
        for (int from = 0, to; from < sections.size(); from = to) {
            Shared shared = sections.get(from).shared;
            to = from + 1;
            while (to < sections.size() && sections.get(to).shared == shared) to++;
            if (shared == null) continue;
            shared.vao.bind();
            if (!shared.joined) {
                // More calls would cost more than the faces they leave out.
                FxBlockFaces faces = sections.get(from);
                int start = faces.first[firstSide], end = faces.first[lastSide] + faces.count[lastSide];
                if (end > start) shared.vao.draw(GL11.GL_QUADS, start, end - start);
            } else for (int side = firstSide; side <= lastSide; side++) drawSide(sections, from, to, side);
            shared.vao.unbind();
        }
    }

    private static void drawSide(List<FxBlockFaces> sections, int from, int to, int side) {
        IVertexArrayObject vao = sections.get(from).shared.vao;
        int start = 0, end = 0;
        for (int i = from; i < to; i++) {
            FxBlockFaces faces = sections.get(i);
            int size = faces.count[side];
            if (size == 0 || !faces.isSeen(side)) continue;
            if (faces.first[side] != end) {
                if (end > start) vao.draw(GL11.GL_QUADS, start, end - start);
                start = faces.first[side];
            }
            end = faces.first[side] + size;
        }
        if (end > start) vao.draw(GL11.GL_QUADS, start, end - start);
    }

    private boolean isSeen(int side) {
        if (!facing || side >= AXIS_SIDES) return true;
        int axis = side >> 1, corner = axis == 0 ? x : axis == 1 ? y : z;
        double low = EYE[axis] + (corner - OVERHANG) * EYE[3],
            high = EYE[axis] + (corner + SECTION + OVERHANG) * EYE[3];
        return (side & 1) == 0 ? low > 0 || high > 0 : low < 0 || high < 0;
    }

    // A face with the normal n through the point p is drawn counterclockwise when n * (EYE + p * EYE[3]) > 0. That
    // holds for every pair of matrices, whether lines stay parallel or meet at the camera.
    private static void readView() {
        // A shader may move the vertices.
        facing = GL11.glIsEnabled(GL11.GL_CULL_FACE) && GL11.glGetInteger(GL11.GL_CULL_FACE_MODE) == GL11.GL_BACK
            && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == 0;
        if (!facing) return;
        read(GL11.GL_MODELVIEW_MATRIX, MODELVIEW);
        read(GL11.GL_PROJECTION_MATRIX, PROJECTION);
        view(PROJECTION, MODELVIEW, GL11.glGetInteger(GL11.GL_FRONT_FACE) == GL11.GL_CW, EYE);
    }

    private static void read(int matrix, float[] into) {
        MATRIX.clear();
        GL11.glGetFloat(matrix, MATRIX);
        MATRIX.get(into);
    }

    /**
     * Finds which way faces must look to be drawn.
     *
     * @param clockwise whether clockwise faces are the front ones
     * @param into      a face with the normal n through the point p is a front face when
     *                  n * (into[0..2] + p * into[3]) is positive
     */
    public static void view(float[] projection, float[] modelview, boolean clockwise, double[] into) {
        double[] columns = new double[12];
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 3; row++) {
                double sum = 0;
                for (int i = 0; i < 4; i++)
                    sum += (double) projection[i * 4 + (row == 2 ? 3 : row)] * modelview[column * 4 + i];
                columns[column * 3 + row] = sum;
            }
        }
        double sign = clockwise ? -1 : 1;
        into[0] = sign * determinant(columns, 1, 2, 3);
        into[1] = sign * determinant(columns, 2, 0, 3);
        into[2] = sign * determinant(columns, 0, 1, 3);
        into[3] = sign * determinant(columns, 0, 1, 2);
    }

    private static double determinant(double[] m, int a, int b, int c) {
        a *= 3;
        b *= 3;
        c *= 3;
        return m[a] * (m[b + 1] * m[c + 2] - m[b + 2] * m[c + 1]) - m[b] * (m[a + 1] * m[c + 2] - m[a + 2] * m[c + 1])
            + m[c] * (m[a + 1] * m[b + 2] - m[a + 2] * m[b + 1]);
    }

    private static class Packs {

        private static boolean inUse() {
            return IrisApi.getInstance()
                .isShaderPackInUse();
        }
    }
}
