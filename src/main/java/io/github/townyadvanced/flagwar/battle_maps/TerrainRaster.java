package io.github.townyadvanced.flagwar.battle_maps;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;

/** Selects one topmost Minecraft map color per raster pixel, across all schematic slices. */
public final class TerrainRaster {
    private static final int DARK = 180;
    private static final int FLAT = 220;
    private static final int LIGHT = 255;

    private final MapLayout layout;
    private final BufferedImage image;
    private final int[] pixels;
    private final int[] heights;
    private final long[] distances;
    private final long[] columns;
    private final boolean[] water;
    private final boolean magnified;

    TerrainRaster(MapLayout layout, int background) {
        this.layout = layout;
        int size = layout.size();
        image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        Arrays.fill(pixels, background);
        heights = new int[pixels.length];
        distances = new long[pixels.length];
        Arrays.fill(distances, Long.MAX_VALUE);
        columns = new long[pixels.length];
        water = new boolean[pixels.length];
        magnified = layout.pixelsPerChunk() > 16;
    }

    public boolean needsColumn(int x, int z, int highestY) {
        int pixelX = layout.pixelX(x + 0.5);
        int pixelZ = layout.pixelZ(z + 0.5);
        int index = pixelZ * layout.size() + pixelX;
        long distance = distance(x, z);
        long column = columnKey(x, z);
        return distance < distances[index] || (distance == distances[index] && (column < columns[index]
            || (column == columns[index] && highestY > heights[index])));
    }

    public void put(int x, int z, int height, int color, boolean isWater) {
        int pixelX = layout.pixelX(x + 0.5);
        int pixelZ = layout.pixelZ(z + 0.5);
        int index = pixelZ * layout.size() + pixelX;
        distances[index] = distance(x, z);
        columns[index] = columnKey(x, z);
        heights[index] = height;
        water[index] = isWater;
        paint(index, x, z, color);
    }

    private void paint(int index, int x, int z, int color) {
        if (!magnified) {
            pixels[index] = color;
        } else {
            int left = layout.pixelX(x);
            int right = layout.pixelX(x + 1d);
            for (int row = layout.pixelZ(z); row < layout.pixelZ(z + 1d); row++)
                Arrays.fill(pixels, row * layout.size() + left, row * layout.size() + right, color);
        }
    }

    /** After all slices are sampled, apply Java map shades using the next sampled surface to the north. */
    public void shadeByHeight() {
        int size = layout.size();
        for (int index = 0; index < pixels.length; index++) {
            if (distances[index] == Long.MAX_VALUE) continue;
            int x = (int) (columns[index] >> 32);
            int z = (int) columns[index];
            // At block resolution and above, shade the whole source block from its northern neighbor.
            // At lower resolutions the preceding raster row represents the neighboring map sample.
            int north = magnified ? layout.pixelZ(z - 0.5) * size + index % size : index - size;
            int shade = FLAT;
            if (!water[index] && north >= 0 && distances[north] != Long.MAX_VALUE) {
                if (heights[index] > heights[north]) shade = LIGHT;
                else if (heights[index] < heights[north]) shade = DARK;
            }
            paint(index, x, z, shade(pixels[index], shade));
        }
    }

    private static int shade(int rgb, int multiplier) {
        int red = (rgb >> 16 & 255) * multiplier / 255;
        int green = (rgb >> 8 & 255) * multiplier / 255;
        int blue = (rgb & 255) * multiplier / 255;
        return (red << 16) | (green << 8) | blue;
    }

    private long distance(int x, int z) {
        double scale = layout.pixelsPerChunk() / 16;
        double projectedX = (x + 0.5 - layout.minX()) * scale;
        double projectedZ = (z + 0.5 - layout.minZ()) * scale;
        double dx = projectedX - Math.floor(projectedX) - 0.5;
        double dz = projectedZ - Math.floor(projectedZ) - 0.5;
        return Math.round((dx * dx + dz * dz) * 1_000_000_000);
    }

    private static long columnKey(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }

    BufferedImage image() { return image; }
}
