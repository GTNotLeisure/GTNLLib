package com.gtnllib.client.fx.world;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public class SpoceEffect {

    private final List<Layer> layers = new ArrayList<>();
    private final List<Layer> view = Collections.unmodifiableList(layers);
    private float speed = 0.8f;
    private float scale = 1;

    public SpoceEffect speed(float degreesPerTick) {
        speed = degreesPerTick;
        return this;
    }

    public SpoceEffect scale(float scale) {
        if (!Float.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Invalid scale");
        this.scale = scale;
        return this;
    }

    public SpoceEffect layer(double radius, int rgb, float alpha) {
        return layer(radius, rgb, alpha, false, 1);
    }

    public SpoceEffect layer(double radius, int rgb, float alpha, boolean terrain, float rotationMultiplier) {
        layers.add(new Layer(radius, rgb, alpha, terrain, rotationMultiplier));
        return this;
    }

    public List<Layer> layers() {
        return view;
    }

    public float speed() {
        return speed;
    }

    public float scale() {
        return scale;
    }

    /** Coordinates are relative to the current render origin. No registration or tick callbacks are needed. */
    public void renderAt(World world, double x, double y, double z, float partial) {
        SpoceRenderHandler.render(world, this, x, y, z, partial);
    }

    /** Terrain intersections are computed only for world effects, where a fixed world anchor is available. */
    public void play(double x, double y, double z, int lifetime) {
        SpoceRenderHandler.play(this, x, y, z, lifetime);
    }

    public record Layer(double radius, int rgb, float alpha, boolean terrain, float rotationMultiplier) {

        public Layer {
            if (!(radius > 0) || !Double.isFinite(radius)
                || !Float.isFinite(alpha)
                || !Float.isFinite(rotationMultiplier)) throw new IllegalArgumentException("Invalid shell layer");
            alpha = Math.max(0, Math.min(1, alpha));
        }
    }
}
