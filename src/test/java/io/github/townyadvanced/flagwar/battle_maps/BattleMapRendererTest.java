package io.github.townyadvanced.flagwar.battle_maps;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

import javax.imageio.ImageIO;
import javax.imageio.metadata.IIOMetadataNode;
import java.awt.Color;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class BattleMapRendererTest {
    private static final int GRASS = 0x7FB238;
    private static final MapSettings STYLE = MapSettings.defaults();
    private static final String METADATA = "javax_imageio_gif_image_1.0";

    @TempDir Path output;

    @Test
    void rendersBothVariantsWithTerritoryAndTransientLocatorIcons() throws Exception {
        var layout = new MapLayout(360, -64, -64, 95, 95);
        var terrain = new TerrainRaster(layout, STYLE.background());
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) terrain.put(x, z, 60, GRASS, false);
        terrain.put(-64, -64, 60, GRASS, false);
        terrain.put(95, 95, 60, GRASS, false);
        Path plain = output.resolve("plain.gif");
        Path branded = output.resolve("branded.gif");
        // This fixture includes an off-claim kill, a reclaimed chunk, and a final capture.
        new BattleMapRenderer(layout, STYLE).render(terrain.image(), List.of(
            new MapEvent(MapEvent.Kind.CAPTURE, 0, 0, "Alice", null),
            new MapEvent(MapEvent.Kind.KILL, -9, -9, "AlexanderTheDefender", "Alice"),
            new MapEvent(MapEvent.Kind.RECLAIM, 0, 0, "AlexanderTheDefender", null),
            new MapEvent(MapEvent.Kind.CAPTURE, 0, 0, "Alice", null)), "North Gate", "Siege",
            Function.identity(), plain, branded);

        var plainReader = ImageIO.getImageReadersByFormatName("gif").next();
        var brandedReader = ImageIO.getImageReadersByFormatName("gif").next();
        try (var plainInput = ImageIO.createImageInputStream(plain.toFile());
             var brandedInput = ImageIO.createImageInputStream(branded.toFile())) {
            plainReader.setInput(plainInput);
            brandedReader.setInput(brandedInput);
            assertEquals(5, plainReader.getNumImages(true));
            assertEquals(5, brandedReader.getNumImages(true));
            var cell = layout.chunk(0, 0);
            int killX = layout.pixelX(-8.5);
            int killY = layout.pixelZ(-8.5);
            int captured = rgb(plainReader.read(1), cell.x, cell.y);
            assertNotEquals(GRASS, captured);
            assertEquals(GRASS, rgb(plainReader.read(0), cell.x, cell.y));
            assertEquals(captured, rgb(plainReader.read(2), cell.x, cell.y));
            assertEquals(captured, rgb(plainReader.read(4), cell.x, cell.y));
            assertEquals(STYLE.reclaim(), rgb(plainReader.read(3), cell.x, cell.y));
            assertEquals(GRASS, rgb(plainReader.read(3), cell.x + 1, cell.y));
            assertEquals(GRASS, rgb(plainReader.read(3), cell.x + 1, cell.y + 1));
            assertTrue(hasColor(plainReader.read(2), killX - 4, killY - 4, 9, 9, STYLE.kill()));
            assertFalse(hasColor(plainReader.read(3), killX - 4, killY - 4, 9, 9, STYLE.kill()));
            assertFalse(hasColor(plainReader.read(1), killX - 4, killY - 4, 9, 9, STYLE.kill()));

            for (int frame = 0; frame < 5; frame++) {
                var plainFrame = plainReader.read(frame);
                var brandedFrame = brandedReader.read(frame);
                assertEquals(360, plainFrame.getWidth());
                assertEquals(360, plainFrame.getHeight());
                assertEquals(360, brandedFrame.getWidth());
                assertEquals(360, brandedFrame.getHeight());
                int watermarkHeight = BattleMapRenderer.WATERMARK_HEIGHT;
                assertArrayEquals(plainFrame.getRGB(0, watermarkHeight, 360, 360 - watermarkHeight, null, 0, 360),
                    brandedFrame.getRGB(0, watermarkHeight, 360, 360 - watermarkHeight, null, 0, 360));
                var meta = (Element) plainReader.getImageMetadata(frame).getAsTree(METADATA);
                var control = (Element) meta.getElementsByTagName("GraphicControlExtension").item(0);
                assertEquals("200", control.getAttribute("delayTime"));
                if (frame == 0) {
                    var loop = (IIOMetadataNode) meta.getElementsByTagName("ApplicationExtension").item(0);
                    assertEquals("NETSCAPE", loop.getAttribute("applicationID"));
                    assertArrayEquals(new byte[]{1, 0, 0}, (byte[]) loop.getUserObject());
                    assertTrue(hasColor(brandedFrame, 0, 0, 360, 35, STYLE.highlight()));
                    assertFalse(hasColor(plainFrame, 0, 0, 360, watermarkHeight, STYLE.highlight()));
                }
            }
        } finally {
            plainReader.dispose();
            brandedReader.dispose();
        }
    }

    @Test
    void preservesNegativeCoordinatesAtOnePixelAndCombinesOversizedChunks() {
        var exact = new MapLayout(360, -16, -2880, 15, 2879);
        assertEquals(1d, exact.pixelsPerChunk());
        assertEquals(1, exact.chunk(-1, -1).width);
        assertEquals(exact.chunk(-1, -1).x + 1, exact.chunk(0, -1).x);
        assertEquals(exact.chunk(-1, -1).y + 1, exact.chunk(-1, 0).y);
        var oversized = new MapLayout(360, -16_000, -16_000, 16_015, 16_015);
        assertTrue(oversized.pixelsPerChunk() < 1);
        assertTrue(oversized.terrainArea().contains(oversized.chunk(-1000, -1000)));
        assertTrue(oversized.terrainArea().contains(oversized.chunk(1000, 1000)));
        assertEquals(oversized.chunk(-1000, -1000), oversized.chunk(-999, -1000));
    }

    @Test
    void keepsTopColorWhenSnapshotUsesVerticalSlices() {
        var layout = new MapLayout(360, -16, -16, 15, 15);
        var terrain = new TerrainRaster(layout, Color.BLACK.getRGB());
        assertTrue(terrain.needsColumn(-1, -1, 20));
        terrain.put(-1, -1, 20, GRASS, false);
        assertFalse(terrain.needsColumn(-1, -1, 19));
        assertTrue(terrain.needsColumn(-1, -1, 21));
        terrain.put(-1, -1, 21, Color.WHITE.getRGB(), false);
        assertEquals(0xffffff, rgb(terrain.image(), layout.pixelX(-0.5), layout.pixelZ(-0.5)));
        assertEquals(0, rgb(terrain.image(), layout.pixelX(0.5), layout.pixelZ(-0.5)));
    }

    @Test
    void smallTownFillsMapHeightAndPlacesOffMapKillAtTheEdge() {
        var layout = new MapLayout(360, -16, -16, 15, 15);
        int sheetHeight = 360;
        assertEquals(sheetHeight, layout.terrainArea().height);
        assertEquals(sheetHeight, layout.terrainArea().width);
        var terrain = new TerrainRaster(layout, STYLE.background());
        terrain.put(-16, -16, 60, GRASS, false);
        var map = layout.terrainArea();
        assertEquals(GRASS, rgb(terrain.image(), map.x, map.y));
        assertEquals(GRASS, rgb(terrain.image(), map.x + 10, map.y + 10));
        assertEquals(STYLE.background(), rgb(terrain.image(), map.x + 11, map.y + 11));
        assertEquals(layout.pixelX(0.5), layout.markerPosition(0, 0, 4, new Point()).x);
        assertEquals(4, layout.markerPosition(0, -75, 4, new Point()).y);
        assertEquals(355, layout.markerPosition(0, 75, 4, new Point()).y);
    }

    @Test
    void centersVisibleClaimsAndMovesTheCaptureAndKillWithThem() throws Exception {
        var layout = new MapLayout(360, -64, -64, 95, 95);
        var terrain = new TerrainRaster(layout, STYLE.background());
        for (int z = -32; z < -16; z++) for (int x = 16; x < 32; x++) terrain.put(x, z, 60, GRASS, false);
        Path plain = output.resolve("centered.gif");
        new BattleMapRenderer(layout, STYLE).render(terrain.image(), List.of(
            new MapEvent(MapEvent.Kind.CAPTURE, 1, -2, "Alice", null),
            new MapEvent(MapEvent.Kind.KILL, 23, -25, "Bob", "Alice")), "North Gate", "Siege",
            Function.identity(), plain, output.resolve("centered-branded.gif"));

        var reader = ImageIO.getImageReadersByFormatName("gif").next();
        try (var image = ImageIO.createImageInputStream(plain.toFile())) {
            reader.setInput(image);
            var opening = reader.read(0);
            assertEquals(GRASS, rgb(opening, 162, 162));
            assertEquals(GRASS, rgb(opening, 197, 197));
            assertEquals(STYLE.background(), rgb(opening, 161, 180));
            assertEquals(STYLE.background(), rgb(opening, 198, 180));
            assertEquals(STYLE.background(), rgb(opening, 180, 161));
            assertEquals(STYLE.background(), rgb(opening, 180, 198));
            var capture = reader.read(1);
            assertNotEquals(GRASS, rgb(capture, 162, 162));
            assertEquals(STYLE.background(), rgb(capture, 180, 72));
            assertTrue(hasColor(reader.read(2), 174, 174, 9, 9, STYLE.kill()));
        } finally {
            reader.dispose();
        }
    }

    @Test
    void usesFractionalFitAndOverlaysShadowedWatermarkOnTerrain() throws Exception {
        var layout = new MapLayout(360, -80, -96, 79, 95);
        var available = layout.terrainArea();
        assertEquals(0, available.y);
        assertEquals(360, available.height);
        assertEquals(300, available.width);
        int sand = 0xF7E9A3;
        var terrain = new TerrainRaster(layout, STYLE.background());
        for (int z = -96; z <= 95; z++) for (int x = -80; x <= 79; x++) terrain.put(x, z, 60, sand, false);
        Path plain = output.resolve("plain.gif");
        Path branded = output.resolve("branded.gif");
        new BattleMapRenderer(layout, STYLE).render(terrain.image(), List.of(), "North Gate", "Siege",
            Function.identity(), plain, branded);

        var unbranded = ImageIO.read(plain.toFile());
        var watermarked = ImageIO.read(branded.toFile());
        assertEquals(sand, rgb(unbranded, 180, 20));
        assertEquals(sand, rgb(watermarked, available.x + 1, 20));
        assertTrue(hasColor(watermarked, available.x, 0, available.width, 35, STYLE.shadow()));
        assertFalse(hasColor(unbranded, available.x, 0, available.width, 35, STYLE.shadow()));
        assertEquals(sand, rgb(unbranded, 180, 359));
        assertEquals(sand, rgb(watermarked, 180, 359));
        assertTrue(hasColor(unbranded, available.x, 314, available.width, 46, STYLE.shadow()));
    }

    @Test
    void rendersStartingMapWhenThereAreNoEvents() throws Exception {
        var layout = new MapLayout(192, 0, 0, 15, 15);
        var terrain = new TerrainRaster(layout, STYLE.background());
        Path plain = output.resolve("empty.gif");
        new BattleMapRenderer(layout, STYLE).render(terrain.image(), List.of(), "North Gate", "Skirmish",
            Function.identity(), plain, output.resolve("empty-branded.gif"));
        var reader = ImageIO.getImageReadersByFormatName("gif").next();
        try (var image = ImageIO.createImageInputStream(plain.toFile())) {
            reader.setInput(image);
            assertEquals(1, reader.getNumImages(true));
            assertEquals(192, reader.read(0).getHeight());
        } finally {
            reader.dispose();
        }
    }

    private static boolean hasColor(BufferedImage image, int x, int y, int width, int height, int color) {
        for (int py = y; py < y + height; py++) for (int px = x; px < x + width; px++)
            if (rgb(image, px, py) == color) return true;
        return false;
    }

    private static int rgb(BufferedImage image, int x, int y) { return image.getRGB(x, y) & 0xffffff; }
}
