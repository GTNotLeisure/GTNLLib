package com.gtnllib.client.fx.world;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * A view of chosen blocks at their own positions, fully lit. Every other position reads as air, so block renderers draw
 * the faces that border it. {@link #shown} hides blocks without changing the rest.
 */
@SideOnly(Side.CLIENT)
public class FxBlockView implements IBlockAccess {

    private static final int FULL_BRIGHT = 15 << 20 | 15 << 4;

    public FxBlockCells cells;
    /** Only blocks with a true entry are there, or all blocks for null. */
    public boolean[] shown;
    /** Only blocks from the first three coordinates to the last three are there, or all blocks for null. */
    public int[] box;

    public int cellAt(int x, int y, int z) {
        if (!isInBox(x, y, z)) return -1;
        int cell = cells.at(x, y, z);
        return cell < 0 || shown != null && !shown[cell] ? -1 : cell;
    }

    public boolean isShown(int cell) {
        return (shown == null || shown[cell]) && (box == null || isInBox(cells.x(cell), cells.y(cell), cells.z(cell)));
    }

    private boolean isInBox(int x, int y, int z) {
        return box == null || x >= box[0] && x <= box[3] && y >= box[1] && y <= box[4] && z >= box[2] && z <= box[5];
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        int cell = cellAt(x, y, z);
        return cell < 0 ? Blocks.air : cells.block(cell);
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        int cell = cellAt(x, y, z);
        return cell < 0 ? null : cells.tile(cell);
    }

    @Override
    public int getLightBrightnessForSkyBlocks(int x, int y, int z, int light) {
        return FULL_BRIGHT;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        int cell = cellAt(x, y, z);
        return cell < 0 ? 0 : cells.meta(cell);
    }

    @Override
    public int isBlockProvidingPowerTo(int x, int y, int z, int side) {
        return 0;
    }

    @Override
    public boolean isAirBlock(int x, int y, int z) {
        return cellAt(x, y, z) < 0;
    }

    @Override
    public BiomeGenBase getBiomeGenForCoords(int x, int z) {
        return BiomeGenBase.plains;
    }

    @Override
    public int getHeight() {
        return 256;
    }

    @Override
    public boolean extendedLevelsInChunkCache() {
        return false;
    }

    @Override
    public boolean isSideSolid(int x, int y, int z, ForgeDirection side, boolean fallback) {
        int cell = cellAt(x, y, z);
        return cell >= 0 && cells.block(cell)
            .isSideSolid(this, x, y, z, side);
    }
}
