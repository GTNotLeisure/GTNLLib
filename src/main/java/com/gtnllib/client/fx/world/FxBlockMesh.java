package com.gtnllib.client.fx.world;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import com.gtnllib.GTNLLib;
import com.gtnllib.client.fx.world.FxBlockCells.Cube;
import com.gtnllib.client.fx.world.FxBlockCells.Part;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

/**
 * Chosen blocks of a source world, drawn at their own positions from vertex buffers. The blocks are split into
 * 16-block sections, and compiling them is spread over frames by a time budget. Call {@link #release()} when done,
 * the buffers are not freed otherwise.
 * <p>
 * {@link #slice} makes the mesh show a part of another one's blocks: it draws the other's faces wherever nothing is
 * hidden and compiles only the sections at the cut.
 */
@SideOnly(Side.CLIENT)
public class FxBlockMesh {

    public static final int MAX_BLOCKS = 4_000_000, PART_BLOCKS = 1024;

    private static final long SETTLED_NANOS = 250_000_000L, JOIN_NANOS = 3_000_000L;
    private static final int WORTH_JOINING = 16;

    private record PlacedTile(TileEntity tile, int x, int y, int z) {}

    public static class Section {

        /**
         * Lowest corner of the section in source-world coordinates; the section spans 16 blocks on each axis. A
         * crowded section is split into several parts with the same corner, each compiled on its own.
         */
        public final int x, y, z;
        public final IntArrayList cells;
        private final Cube cube;
        private final Section whole;
        private Section next;
        private FxBlockFaces drawn;
        private List<PlacedTile> tiles;
        private IntArrayList animated;
        private boolean dirty = true, borrows, blended;

        private Section(Part part) {
            cube = part.cube();
            x = cube.x;
            y = cube.y;
            z = cube.z;
            cells = part.cells();
            whole = null;
        }

        private Section(Section whole) {
            this.whole = whole;
            cube = whole.cube;
            x = whole.x;
            y = whole.y;
            z = whole.z;
            cells = whole.cells;
        }

        public boolean hasTranslucentBlocks() {
            return borrows ? whole.blended : blended;
        }

        private Section source() {
            return borrows ? whole : this;
        }

        private boolean drawable() {
            return drawn != null || tiles != null || animated != null;
        }

        private void use(FxBlockFaces other) {
            if (drawn != null) drawn.release();
            drawn = other;
        }
    }

    public final FxBlockView view = new FxBlockView();
    private final List<Section> sections = new ArrayList<>();
    private List<Section> queue = sections;
    private final List<FxBlockFaces> shownFaces = new ArrayList<>();
    private final List<PlacedTile> shownTiles = new ArrayList<>();
    private final IntArrayList shownAnimated = new IntArrayList();
    private RenderBlocks animatedRenderer;
    private final Set<Class<?>> failedTiles = new HashSet<>();
    private final IntOpenHashSet tileCandidates = new IntOpenHashSet();
    private final IntArrayList drawnCells = new IntArrayList(), blendedCells = new IntArrayList(),
        modelCells = new IntArrayList();
    private Object key;
    private FxBlockMesh whole;
    private FxBlockCells cells;
    private Section[] firstOfCube;
    private int[] hidden;
    private boolean sliceChanged;
    private final BitSet excluded = new BitSet();
    private int changes, settled = -1, compileCursor;
    private long compiledAt;
    private boolean loose;

    /**
     * Another number than before means that the mesh may look different now.
     */
    public int changes() {
        return changes + (whole == null ? 0 : whole.changes);
    }

    public int x(int cell) {
        return cells.x(cell);
    }

    public int y(int cell) {
        return cells.y(cell);
    }

    public int z(int cell) {
        return cells.z(cell);
    }

    public int cellAt(int x, int y, int z) {
        return cells == null ? -1 : view.cellAt(x, y, z);
    }

    public boolean isShown(int cell) {
        return cells != null && cell < cells.size && view.isShown(cell);
    }

    public void release() {
        changes = changes() + 1;
        for (int i = 0; i < sections.size(); i++) sections.get(i)
            .use(null);
        sections.clear();
        queue = sections;
        compileCursor = 0;
        key = null;
        whole = null;
        cells = view.cells = null;
        view.shown = null;
        view.box = null;
        firstOfCube = null;
        hidden = null;
        sliceChanged = false;
        excluded.clear();
        shownFaces.clear();
        shownTiles.clear();
        shownAnimated.clear();
        animatedRenderer = null;
        failedTiles.clear();
    }

    /**
     * Uses the blocks at the given positions of the source world. Nothing is rebuilt while the key stays the same;
     * more than {@link #MAX_BLOCKS} blocks leave the mesh empty.
     *
     * @return true when the mesh was rebuilt
     */
    public boolean prepare(Object key, World source, int[] xs, int[] ys, int[] zs) {
        if (key == this.key) return false;
        release();
        this.key = key;
        if (xs.length <= MAX_BLOCKS) divide(new FxBlockCells(source, xs, ys, zs));
        return true;
    }

    /**
     * Uses these blocks and takes over the faces of a mesh that differs in some blocks only. Until the changed
     * sections are compiled they look as they did in the other mesh.
     *
     * @param like a mesh to take from, which stays usable, or null
     */
    public void prepare(FxBlockCells blocks, FxBlockMesh like) {
        FxBlockCells before = like == null ? null : like.cells;
        release();
        key = blocks;
        if (blocks.size > MAX_BLOCKS) return;
        divide(blocks);
        if (before == null || like.whole != null) return;
        boolean[] touched = blocks.changedSince(before);
        for (Cube cube : blocks.all()) {
            Cube same = before.cube(cube.x >> 4, cube.y >> 4, cube.z >> 4);
            Section from = same == null ? null : like.firstOfCube[same.index];
            for (Section to = firstOfCube[cube.index]; to != null && from != null; to = to.next, from = from.next) {
                to.use(from.drawn == null ? null : from.drawn.share());
                to.blended = from.blended;
                // Animated indices belong to the old cell order even when all blocks in the cube match.
                to.dirty = from.dirty || touched[cube.index] || from.animated != null || from.tiles != null;
            }
        }
        loose = true;
    }

    private void divide(FxBlockCells blocks) {
        cells = view.cells = blocks;
        firstOfCube = new Section[blocks.cubes()];
        Section[] last = new Section[blocks.cubes()];
        for (Part part : blocks.parts) {
            Section section = new Section(part);
            int cube = part.cube().index;
            if (last[cube] == null) firstOfCube[cube] = section;
            else last[cube].next = section;
            last[cube] = section;
            sections.add(section);
        }
    }

    /**
     * Shows a part of another mesh, which must stay prepared for as long as this one is drawn. Everything is shown
     * at first.
     *
     * @return true when the mesh was rebuilt, so the mask or the box must be given again
     */
    public boolean slice(FxBlockMesh other) {
        if (whole == other && cells == other.cells) return false;
        release();
        whole = other;
        if (other.cells == null) return true;
        cells = view.cells = other.cells;
        hidden = new int[cells.cubes()];
        sliceChanged = true;
        for (int i = 0; i < other.sections.size(); i++) sections.add(new Section(other.sections.get(i)));
        return true;
    }

    /**
     * Shows only blocks whose entry is true, or all blocks for null. Only for a {@link #slice}; only sections that
     * look different then are compiled again.
     */
    public void show(boolean[] shown) {
        if (cells == null || shown == null && view.shown == null) return;
        BitSet mask = new BitSet();
        if (shown != null) {
            for (int cell = 0; cell < cells.size; cell++) if (!shown[cell]) mask.set(cell);
        }
        hide(mask);
    }

    /**
     * Hides the indicated cells of a slice, restoring any previously hidden cells outside the mask.
     * The caller may reuse the mask after this call.
     */
    public void hide(BitSet mask) {
        if (cells == null || excluded.equals(mask)) return;
        changes++;
        sliceChanged = true;
        boolean[] touched = new boolean[cells.cubes()];
        if (view.shown == null) {
            view.shown = new boolean[cells.size];
            Arrays.fill(view.shown, true);
        }
        excluded.xor(mask);
        for (int cell = excluded.nextSetBit(0); cell >= 0; cell = excluded.nextSetBit(cell + 1)) {
            boolean now = !mask.get(cell);
            view.shown[cell] = now;
            int x = cells.x(cell), y = cells.y(cell), z = cells.z(cell);
            cells.touch(x, y, z, touched, hidden, now ? -1 : 1);
        }
        excluded.clear();
        excluded.or(mask);
        if (mask.isEmpty()) view.shown = null;
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            if (touched[section.cube.index]) section.dirty = true;
        }
    }

    /**
     * Shows only the blocks in a box, given by its lowest and its highest corner, or all blocks for null. For blocks
     * that make up a box this costs much less than a mask.
     */
    public void showBox(int[] box) {
        if (cells == null || Arrays.equals(box, view.box)) return;
        changes++;
        sliceChanged = true;
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            if (!isSameCut(section, view.box, box)) section.dirty = true;
        }
        view.box = box == null ? null : box.clone();
    }

    // Whether both boxes leave the same part of a section and of the blocks right around it.
    private static boolean isSameCut(Section section, int[] first, int[] second) {
        boolean same = true, firstEmpty = false, secondEmpty = false;
        for (int axis = 0; axis < 3; axis++) {
            int low = (axis == 0 ? section.x : axis == 1 ? section.y : section.z) - 1, high = low + 17;
            int firstLow = first == null ? low : Math.max(low, first[axis]),
                firstHigh = first == null ? high : Math.min(high, first[axis + 3]),
                secondLow = second == null ? low : Math.max(low, second[axis]),
                secondHigh = second == null ? high : Math.min(high, second[axis + 3]);
            same &= firstLow == secondLow && firstHigh == secondHigh;
            firstEmpty |= firstLow > firstHigh;
            secondEmpty |= secondLow > secondHigh;
        }
        return same || firstEmpty && secondEmpty;
    }

    private boolean isOutside(Section section) {
        int[] box = view.box;
        return box != null && (section.x > box[3] || section.x + 15 < box[0]
            || section.y > box[4]
            || section.y + 15 < box[1]
            || section.z > box[5]
            || section.z + 15 < box[2]);
    }

    private boolean isUncut(Section section) {
        return hidden[section.cube.index] == 0 && (view.box == null || isSameCut(section, null, view.box));
    }

    /**
     * Compiles the sections that can be seen first until the mesh is rebuilt: the foremost one everywhere on the
     * screen, then the ones right behind them, and so on.
     *
     * @param modelview of a camera that looks along parallel lines
     */
    public void compileFromFront(FloatBuffer modelview) {
        if (cells == null) return;
        compileCursor = 0;
        queue = new ArrayList<>(sections);
        queue.sort(Comparator.comparingDouble(section -> -along(modelview, 2, section)));
        int[] rank = new int[cells.cubes()];
        Arrays.fill(rank, -1);
        Long2IntOpenHashMap inFront = new Long2IntOpenHashMap();
        for (Section section : queue) {
            int cube = section.cube.index;
            if (rank[cube] >= 0) continue;
            long across = Math.round(along(modelview, 0, section) / 16),
                up = Math.round(along(modelview, 1, section) / 16);
            rank[cube] = inFront.addTo(across << 32 | up & 0xFFFFFFFFL, 1);
        }
        queue.sort(Comparator.comparingInt(section -> rank[section.cube.index]));
    }

    private static double along(FloatBuffer modelview, int axis, Section section) {
        return modelview.get(axis) * section.x + modelview.get(axis + 4) * section.y
            + modelview.get(axis + 8) * section.z;
    }

    /**
     * Compiles changed sections until the budget runs out.
     *
     * @return true when every section is compiled
     */
    public boolean compile(long budgetNanos) {
        return compile(budgetNanos, section -> true);
    }

    /**
     * Compiles changed sections that are ready, in the order their first block was given unless
     * {@link #compileFromFront} says otherwise, until the budget runs out.
     *
     * @return true when every section is compiled
     */
    public boolean compile(long budgetNanos, Predicate<Section> ready) {
        return compile(budgetNanos, ready, false);
    }

    /** Returns true when every visible section is ready. Off-screen sections stay queued for the next view. */
    public boolean compileVisible(long budgetNanos, Predicate<Section> visible) {
        return compile(budgetNanos, visible, true);
    }

    private boolean compile(long budgetNanos, Predicate<Section> ready, boolean visibleOnly) {
        if (settled == changes()) return true;
        long deadline = System.nanoTime() + budgetNanos;
        if (sliceChanged) compileCursor = 0;
        // Sections without a cut only take over the faces, and those outside have none, so neither waits for the
        // budget.
        for (int i = 0; sliceChanged && whole != null && i < sections.size(); i++) {
            Section section = sections.get(i);
            if (!section.dirty) continue;
            boolean uncut = isUncut(section);
            if (!uncut && !isOutside(section)) continue;
            changes++;
            section.dirty = false;
            section.borrows = uncut;
            section.use(null);
            section.tiles = null;
            section.animated = null;
        }
        sliceChanged = false;
        // A camera move can make an earlier section visible. Resume at the first deferred one.
        int next = queue.size();
        for (int i = compileCursor; i < queue.size(); i++) {
            Section section = queue.get(i);
            boolean borrowed = !section.dirty && section.borrows && section.whole.dirty;
            if (!section.dirty && !borrowed) continue;
            if (System.nanoTime() > deadline) {
                compileCursor = Math.min(next, i);
                return false;
            }
            if (!ready.test(section)) {
                next = Math.min(next, i);
                continue;
            }
            if (borrowed) whole.compile(section.whole);
            else compile(section);
        }
        compileCursor = next;
        if (next != queue.size()) return visibleOnly;
        settled = changes();
        return true;
    }

    /**
     * Collects currently drawable sections for reuse across several passes. The list is cleared first.
     *
     * @return whether any collected section contains translucent blocks
     */
    public boolean collectVisible(List<Section> target, Predicate<Section> visible) {
        target.clear();
        boolean blended = false;
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            if (!section.source()
                .drawable() || !visible.test(section)) continue;
            target.add(section);
            blended |= section.hasTranslucentBlocks();
        }
        return blended;
    }

    /**
     * Draws the compiled sections. The caller binds the block texture and sets the GL state.
     */
    public void draw() {
        draw(section -> true);
    }

    /**
     * Draws the compiled sections that pass the test, such as a view-frustum check of each section's box.
     */
    public void draw(Predicate<Section> visible) {
        draw(sections, visible);
    }

    /** Draws the visible sections with the blended geometry ordered from back to front. */
    public void drawSorted(Predicate<Section> visible) {
        draw(sections, visible, true);
    }

    /**
     * Draws those of the given sections of this mesh that pass the test. Sections without visible faces are not
     * tested.
     */
    public void draw(List<Section> sections, Predicate<Section> visible) {
        draw(sections, visible, false);
    }

    /** The caller can omit transparency sorting on depth-only passes. */
    public void draw(List<Section> sections, Predicate<Section> visible, boolean sortTranslucent) {
        join();
        if (whole != null) whole.join();
        shownFaces.clear();
        shownTiles.clear();
        shownAnimated.clear();
        for (int i = 0; i < sections.size(); i++) {
            Section section = sections.get(i);
            Section source = section.source();
            if (!source.drawable() || !visible.test(section)) continue;
            if (source.drawn != null) shownFaces.add(source.drawn);
            if (source.animated != null) shownAnimated.addAll(source.animated);
            if (source.tiles != null) {
                for (int j = 0; j < source.tiles.size(); j++) shownTiles.add(source.tiles.get(j));
            }
        }
        FxBlockFaces.draw(shownFaces, sortTranslucent);
        if (!shownAnimated.isEmpty()) drawAnimated();
        if (!shownTiles.isEmpty()) drawTiles();
    }

    private void drawAnimated() {
        if (animatedRenderer == null) animatedRenderer = new RenderBlocks(view);
        int previous = MinecraftForgeClient.getRenderPass(), worldPass = ForgeHooksClient.worldRenderPass;
        Tessellator tessellator = Tessellator.instance;
        tessellator.setTranslation(0, 0, 0);
        tessellator.startDrawingQuads();
        try {
            renderPass(animatedRenderer, shownAnimated, 0);
            renderPass(animatedRenderer, shownAnimated, 1);
        } finally {
            ForgeHooksClient.setRenderPass(previous);
            ForgeHooksClient.worldRenderPass = worldPass;
            tessellator.draw();
        }
    }

    // TESRs can compile their own model lists. Invoke them outside both the mesh capture and its display list.
    private void drawTiles() {
        int previous = MinecraftForgeClient.getRenderPass(), worldPass = ForgeHooksClient.worldRenderPass;
        float lightX = OpenGlHelper.lastBrightnessX, lightY = OpenGlHelper.lastBrightnessY;
        float partialTicks = Minecraft.getMinecraft().timer.renderPartialTicks;
        try {
            for (int pass = 0; pass <= 1; pass++) {
                ForgeHooksClient.setRenderPass(pass);
                ForgeHooksClient.worldRenderPass = pass;
                for (int i = 0; i < shownTiles.size(); i++) {
                    PlacedTile placed = shownTiles.get(i);
                    TileEntity tile = placed.tile();
                    if (tile.isInvalid() || failedTiles.contains(tile.getClass())) continue;
                    try {
                        if (tile.shouldRenderInPass(pass)) drawTile(placed, partialTicks);
                    } catch (RuntimeException | LinkageError failure) {
                        failedTiles.add(tile.getClass());
                        GTNLLib.LOG.debug("Could not render tile in a block mesh: {}", tile, failure);
                    }
                }
            }
        } finally {
            ForgeHooksClient.setRenderPass(previous);
            ForgeHooksClient.worldRenderPass = worldPass;
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lightX, lightY);
        }
    }

    private static void drawTile(PlacedTile placed, float partialTicks) {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushClientAttrib(GL11.GL_ALL_CLIENT_ATTRIB_BITS);
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glPushMatrix();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        try {
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240, 240);
            TileEntityRendererDispatcher.instance
                .renderTileEntityAt(placed.tile(), placed.x(), placed.y(), placed.z(), partialTicks);
        } finally {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPopMatrix();
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPopClientAttrib();
            GL11.glPopAttrib();
        }
    }

    // Waits until nothing changes any more, as a joined section that is compiled again has to be joined again.
    private void join() {
        long now = System.nanoTime();
        if (!loose || now - compiledAt < SETTLED_NANOS || !FxBlockFaces.canJoin()) return;
        List<FxBlockFaces> found = new ArrayList<>();
        int vertices = 0;
        for (int i = 0; i < sections.size(); i++) {
            FxBlockFaces faces = sections.get(i).drawn;
            int more = faces == null ? 0 : faces.loose();
            if (more == 0 || more > FxBlockFaces.JOINED_VERTICES) continue;
            if (vertices + more > FxBlockFaces.JOINED_VERTICES) {
                FxBlockFaces.join(found);
                if (System.nanoTime() - now > JOIN_NANOS) return;
                found.clear();
                vertices = 0;
            }
            found.add(faces);
            vertices += more;
        }
        loose = false;
        if (found.size() >= WORTH_JOINING) FxBlockFaces.join(found);
    }

    /**
     * Sets the GL state for drawing a mesh as ordinary solid blocks: block texture, no lighting or blending, alpha
     * test, culling, depth writes and fog.
     */
    public static void solidState() {
        Minecraft.getMinecraft()
            .getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_FOG);
        GL11.glColor4f(1, 1, 1, 1);
    }

    /**
     * Adds the mesh over itself as light, right after it was drawn with {@link #solidState}; strength 0..1. The
     * faces carry their own vertex colours, so the brightness goes through the constant blend colour.
     */
    public void drawFlash(float strength, Predicate<Section> visible) {
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_CONSTANT_COLOR, GL11.GL_ONE);
        GL14.glBlendColor(strength, strength, strength, 1);
        GL11.glDepthFunc(GL11.GL_EQUAL);
        GL11.glDepthMask(false);
        GL11.glDisable(GL11.GL_FOG);
        draw(visible);
        GL11.glEnable(GL11.GL_FOG);
        GL11.glDepthMask(true);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDisable(GL11.GL_BLEND);
        GL14.glBlendColor(0, 0, 0, 0);
    }

    // A block whose own renderer fails is still shown, as a plain cube with its item side texture, so nobody takes the
    // gap for a spot that needs nothing.
    private void drawPlain(RenderBlocks renderer, Block block, int x, int y, int z) {
        try {
            IIcon icon = block.getIcon(0, view.getBlockMetadata(x, y, z));
            renderer.setOverrideBlockTexture(icon);
            renderer.setRenderBounds(0, 0, 0, 1, 1, 1);
            renderer.renderStandardBlock(Blocks.stone, x, y, z);
        } catch (RuntimeException e) {
            GTNLLib.LOG.debug("Could not draw a plain stand-in for {}", block, e);
        } finally {
            renderer.clearOverrideBlockTexture();
        }
    }

    protected boolean hasModel(Block block) {
        return false;
    }

    /**
     * Appends static models for visible cells selected by {@link #hasModel} to the current display list.
     * The given list is reused across sections. Restore the block atlas after drawing with another texture.
     */
    protected void renderModels(IntArrayList cells) {}

    /** Opts into the tile renderer when neither block pass produces any geometry. */
    protected boolean useTileRenderer(Block block) {
        return false;
    }

    /** Keeps time-dependent block icons out of the static vertex buffer. */
    protected boolean isAnimated(Block block) {
        return false;
    }

    // Nothing of such a block can be seen, and its renderer would find that out much more slowly.
    private boolean isEnclosed(int cell) {
        // A cut can only open blocks, and only blocks next to it.
        if (!cells.isEnclosed(cell)) return false;
        if (view.shown == null && view.box == null) return true;
        int x = cells.x(cell), y = cells.y(cell), z = cells.z(cell);
        return isFull(x - 1, y, z) && isFull(x + 1, y, z)
            && isFull(x, y - 1, z)
            && isFull(x, y + 1, z)
            && isFull(x, y, z - 1)
            && isFull(x, y, z + 1);
    }

    private boolean isFull(int x, int y, int z) {
        return view.getBlock(x, y, z)
            .isOpaqueCube();
    }

    private void compile(Section section) {
        changes++;
        section.dirty = section.borrows = false;
        drawnCells.clear();
        blendedCells.clear();
        modelCells.clear();
        section.tiles = null;
        section.animated = null;
        tileCandidates.clear();
        for (int i = 0; i < section.cells.size(); i++) {
            int cell = section.cells.getInt(i);
            if (!view.isShown(cell) || isEnclosed(cell)) continue;
            Block block = cells.block(cell);
            if (isAnimated(block)) {
                if (section.animated == null) section.animated = new IntArrayList();
                section.animated.add(cell);
                continue;
            }
            if (hasModel(block)) {
                modelCells.add(cell);
                continue;
            }
            drawnCells.add(cell);
            if (useTileRenderer(block) && block.hasTileEntity(cells.meta(cell))) tileCandidates.add(cell);
            if (block.canRenderInPass(1)) blendedCells.add(cell);
        }
        section.blended = !blendedCells.isEmpty() || !modelCells.isEmpty() || section.animated != null;
        if (drawnCells.isEmpty() && modelCells.isEmpty()) {
            section.use(null);
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        int ambientOcclusion = mc.gameSettings.ambientOcclusion;
        mc.gameSettings.ambientOcclusion = 0;
        RenderBlocks renderer = new RenderBlocks(view);
        EntityPlayer player = mc.thePlayer;
        World playerWorld = player == null ? null : player.worldObj;
        int renderPass = MinecraftForgeClient.getRenderPass();
        int worldPass = ForgeHooksClient.worldRenderPass;
        try {
            // Some renderers (GT multiblock fronts) look tile entities up in the player's world at the drawn position.
            if (player != null) player.worldObj = cells.source;
            section.use(
                FxBlockFaces.compile(
                    section.x,
                    section.y,
                    section.z,
                    () -> renderPass(renderer, drawnCells, 0),
                    () -> renderPass(renderer, blendedCells, 1),
                    modelCells.isEmpty() ? null : () -> renderModels(modelCells)));
            if (!tileCandidates.isEmpty()) {
                var candidates = tileCandidates.iterator();
                while (candidates.hasNext()) {
                    int cell = candidates.nextInt();
                    TileEntity tile = cells.tile(cell);
                    if (tile == null || !TileEntityRendererDispatcher.instance.hasSpecialRenderer(tile)) continue;
                    if (section.tiles == null) section.tiles = new ArrayList<>();
                    section.tiles.add(new PlacedTile(tile, cells.x(cell), cells.y(cell), cells.z(cell)));
                }
                section.blended |= section.tiles != null;
                tileCandidates.clear();
            }
            loose = true;
            compiledAt = System.nanoTime();
        } finally {
            ForgeHooksClient.setRenderPass(renderPass);
            ForgeHooksClient.worldRenderPass = worldPass;
            mc.gameSettings.ambientOcclusion = ambientOcclusion;
            if (player != null) player.worldObj = playerWorld;
        }
    }

    private void renderPass(RenderBlocks renderer, IntArrayList drawn, int pass) {
        ForgeHooksClient.setRenderPass(pass);
        // GT leaves out every texture that does not belong to the world's pass, and with it all of its glass.
        ForgeHooksClient.worldRenderPass = pass;
        for (int i = 0; i < drawn.size(); i++) {
            int cell = drawn.getInt(i), x = cells.x(cell), y = cells.y(cell), z = cells.z(cell);
            Block block = cells.block(cell);
            // Some blocks remember the pass they are asked about for their renderer.
            if (!block.canRenderInPass(pass)) continue;
            try {
                if (tileCandidates.isEmpty() || !tileCandidates.contains(cell)) {
                    renderer.renderBlockByRenderType(block, x, y, z);
                } else {
                    int before = FxBlockFaces.capturedVertices();
                    boolean drawnBlock = renderer.renderBlockByRenderType(block, x, y, z);
                    if (before < 0 ? drawnBlock : before != FxBlockFaces.capturedVertices())
                        tileCandidates.remove(cell);
                }
            } catch (RuntimeException e) {
                GTNLLib.LOG.debug("Could not draw {} in a block mesh", block, e);
                FxBlockFaces.dropHalfFace();
                if (pass == 0 || !block.canRenderInPass(0)) drawPlain(renderer, block, x, y, z);
            }
        }
    }
}
