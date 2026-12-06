package io.github.townyadvanced.flagwar.battle_maps;

import java.awt.Point;
import java.awt.Rectangle;

/** Maps Minecraft block coordinates to one fixed, north-up raster. Bounds are inclusive. */
public record MapLayout(int size, int minX, int minZ, int maxX, int maxZ, boolean overlayWatermark,
                        boolean overlayCaption) {
    private static final int LEGACY_HEADER = 54;
    static final int FOOTER = 46;

    public MapLayout(int size, int minX, int minZ, int maxX, int maxZ) {
        this(size, minX, minZ, maxX, maxZ, true, true);
    }

    public MapLayout {
        if (size < 128 || size > 1024 || minX > maxX || minZ > maxZ)
            throw new IllegalArgumentException("Invalid battle map bounds");
    }

    public double pixelsPerChunk() {
        double fit = Math.min((size - 2 * sideInset()) * 16d / spanX(), availableHeight() * 16d / spanZ());
        // Previous saves already contain terrain rasterized using their original scale and insets.
        return overlayWatermark || fit < 1 ? fit : Math.floor(fit);
    }

    private int topInset() { return overlayWatermark ? 0 : LEGACY_HEADER; }
    private int sideInset() { return overlayWatermark ? 0 : 4; }
    private int bottomInset() { return overlayCaption ? 0 : FOOTER; }
    private int availableHeight() { return size - topInset() - bottomInset(); }

    private long spanX() { return (long) maxX - minX + 1; }
    private long spanZ() { return (long) maxZ - minZ + 1; }

    private int width() { return Math.min(size - 2 * sideInset(), (int) Math.ceil(spanX() * pixelsPerChunk() / 16)); }
    private int height() { return Math.min(availableHeight(), (int) Math.ceil(spanZ() * pixelsPerChunk() / 16)); }
    private int left() { return (size - width()) / 2; }
    private int top() { return topInset() + (availableHeight() - height()) / 2; }

    public int pixelX(double x) { return left() + (int) Math.floor((x - minX) * pixelsPerChunk() / 16); }
    public int pixelZ(double z) { return top() + (int) Math.floor((z - minZ) * pixelsPerChunk() / 16); }

    Rectangle terrainArea() { return new Rectangle(left(), top(), width(), height()); }

    Rectangle mapArea() { return new Rectangle(sideInset(), topInset(), size - 2 * sideInset(), availableHeight()); }

    /** Keep off-map deaths pointing toward their location from the center of the visible map. */
    Point markerPosition(int x, int z, int radius, Point offset) {
        double px = pixelX(x + 0.5) + offset.x;
        double pz = pixelZ(z + 0.5) + offset.y;
        int leftEdge = sideInset() + radius;
        int rightEdge = size - sideInset() - 1 - radius;
        int topEdge = topInset() + radius;
        int bottomEdge = size - bottomInset() - 1 - radius;
        double centerX = (leftEdge + rightEdge) / 2d;
        double centerZ = (topEdge + bottomEdge) / 2d;
        double dx = px - centerX;
        double dz = pz - centerZ;
        double ratio = Math.max(Math.abs(dx) / (rightEdge - centerX), Math.abs(dz) / (bottomEdge - centerZ));
        if (ratio <= 1) return new Point((int) px, (int) pz);
        return new Point((int) Math.round(centerX + dx / ratio), (int) Math.round(centerZ + dz / ratio));
    }

    Rectangle chunk(int x, int z) {
        int blockX = x * 16;
        int blockZ = z * 16;
        if (pixelsPerChunk() < 1) return new Rectangle(pixelX(blockX + 8), pixelZ(blockZ + 8), 1, 1);
        int left = pixelX(blockX);
        int top = pixelZ(blockZ);
        return new Rectangle(left, top, pixelX(blockX + 16d) - left, pixelZ(blockZ + 16d) - top);
    }
}
