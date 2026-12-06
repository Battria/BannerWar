package io.github.townyadvanced.flagwar.battle_maps;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerrainRasterTest {
    private static final int WHITE = 0xffffff;
    private static final int BACKGROUND = 0x201a20;

    @Test
    void shadesWholeMagnifiedBlocksFromTheirNorthernNeighbor() {
        var map = new MapLayout(360, -16, -16, 15, 15);
        var raster = new TerrainRaster(map, BACKGROUND);
        raster.put(-2, -4, 64, WHITE, false);
        raster.put(-2, -3, 65, WHITE, false);
        raster.put(-2, -2, 63, WHITE, false);
        raster.put(-2, -1, 63, WHITE, false);
        raster.put(-2, 0, 62, 0x4040ff, true);
        raster.put(-2, 2, -15, WHITE, false);
        raster.shadeByHeight();

        int x = map.pixelX(-1.5);
        assertEquals(0xdcdcdc, color(raster, x, map.pixelZ(-3.5)));
        assertEquals(WHITE, color(raster, x, map.pixelZ(-2.5)));
        assertEquals(0xb4b4b4, color(raster, x, map.pixelZ(-1.5)));
        assertEquals(0xb4b4b4, color(raster, map.pixelX(-2), map.pixelZ(-2)));
        assertEquals(0xdcdcdc, color(raster, x, map.pixelZ(-0.5)));
        assertEquals(0x3737dc, color(raster, x, map.pixelZ(0.5)));
        assertEquals(BACKGROUND, color(raster, x, map.pixelZ(1.5)));
        assertEquals(0xdcdcdc, color(raster, x, map.pixelZ(2.5)));
    }

    @Test
    void comparesAdjacentMapPixelsAtOnePixelPerChunk() {
        var map = new MapLayout(360, 0, 0, 5759, 5759);
        var raster = new TerrainRaster(map, BACKGROUND);
        raster.put(8, 8, 72, WHITE, false);
        raster.put(8, 24, 68, WHITE, false);
        raster.put(8, 40, 70, WHITE, false);
        raster.shadeByHeight();

        assertEquals(0xdcdcdc, color(raster, 0, 0));
        assertEquals(0xb4b4b4, color(raster, 0, 1));
        assertEquals(WHITE, color(raster, 0, 2));
        assertEquals(BACKGROUND, color(raster, 1, 2));
    }

    private static int color(TerrainRaster raster, int x, int y) {
        return raster.image().getRGB(x, y) & 0xffffff;
    }
}
