package io.github.townyadvanced.flagwar.battle_maps;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

final class BattleMapRenderer {
    static final int WATERMARK_HEIGHT = 54;
    private final MapLayout layout;
    private final MapSettings style;
    private final Font titleFont;
    private final Font captionFont;
    private final BufferedImage[] markers;

    BattleMapRenderer(MapLayout layout, MapSettings style) throws IOException, FontFormatException {
        this.layout = layout;
        this.style = style;
        titleFont = loadFont("Pixelcastle-Regular.otf");
        captionFont = loadFont("BelanidiSerif-Regular.otf");
        markers = new BufferedImage[]{marker("quest_tiny.png"), marker("quest_small.png"), marker("quest_big.png")};
    }

    void render(BufferedImage terrain, Iterable<MapEvent> events, String town, String descriptor,
                Function<String, String> publicName, Path plain, Path branded) throws IOException {
        BufferedImage territory = surface();
        BufferedImage frame = surface();
        Graphics2D state = graphics(territory);
        Graphics2D draw = graphics(frame);
        try (GifSequence plainGif = new GifSequence(plain, style.delay());
             GifSequence brandedGif = new GifSequence(branded, style.delay())) {
            Point offset = centerTerrain(terrain);
            state.setColor(new Color(style.background()));
            state.fillRect(0, 0, layout.size(), layout.size());
            state.drawImage(terrain, offset.x, offset.y, null);
            BufferedImage watermark = watermark(town, descriptor);
            writeFrame(plainGif, brandedGif, draw, frame, territory, watermark, offset, null, List.of(new Text("Battle begins", false)));
            for (MapEvent event : events) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Battle map rendering interrupted");
                if (event.kind() != MapEvent.Kind.KILL) updateTerritory(state, terrain, offset, event);
                String player = publicName.apply(event.player());
                List<Text> caption = switch (event.kind()) {
                    case CAPTURE -> List.of(new Text(player, true), new Text(" successfully flags chunk", false));
                    case RECLAIM -> List.of(new Text(player, true), new Text(" successfully counterflags chunk", false));
                    case KILL -> List.of(new Text(player, true), new Text(" is slain by ", false),
                        new Text(publicName.apply(event.killer()), true));
                };
                writeFrame(plainGif, brandedGif, draw, frame, territory, watermark, offset, event, caption);
            }
        } finally {
            state.dispose();
            draw.dispose();
        }
    }

    private Point centerTerrain(BufferedImage terrain) {
        Rectangle area = layout.mapArea();
        int minX = terrain.getWidth();
        int minZ = terrain.getHeight();
        int maxX = -1;
        int maxZ = -1;
        for (int z = 0; z < terrain.getHeight(); z++) for (int x = 0; x < terrain.getWidth(); x++) {
            if ((terrain.getRGB(x, z) & 0xffffff) == style.background()) continue;
            minX = Math.min(minX, x);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxZ = Math.max(maxZ, z);
        }
        if (maxX < 0) return new Point();
        return new Point(area.x + (area.width - (maxX - minX + 1)) / 2 - minX,
            area.y + (area.height - (maxZ - minZ + 1)) / 2 - minZ);
    }

    private void updateTerritory(Graphics2D draw, BufferedImage terrain, Point terrainOffset, MapEvent event) {
        Rectangle cell = layout.chunk(event.x(), event.z());
        cell.translate(terrainOffset.x, terrainOffset.y);
        draw.setClip(cell.intersection(layout.mapArea()));
        draw.setColor(new Color(style.background()));
        draw.fill(cell);
        draw.drawImage(terrain, terrainOffset.x, terrainOffset.y, null);
        if (event.kind() == MapEvent.Kind.CAPTURE) {
            draw.setComposite(AlphaComposite.SrcOver.derive(0.62f));
            draw.setColor(new Color(style.capture()));
            draw.fill(cell);
            draw.setComposite(AlphaComposite.SrcOver);
        } else {
            draw.setColor(new Color(style.reclaim()));
            if (Math.min(cell.width, cell.height) <= 2) draw.fill(cell);
            else {
                for (int offset = 0; offset < cell.width; offset += 2) {
                    draw.fillRect(cell.x + offset, cell.y, 1, 1);
                    draw.fillRect(cell.x + offset, cell.y + cell.height - 1, 1, 1);
                }
                for (int offset = 0; offset < cell.height; offset += 2) {
                    draw.fillRect(cell.x, cell.y + offset, 1, 1);
                    draw.fillRect(cell.x + cell.width - 1, cell.y + offset, 1, 1);
                }
            }
        }
        draw.setClip(null);
    }

    private void writeFrame(GifSequence plain, GifSequence branded, Graphics2D draw, BufferedImage frame,
                            BufferedImage territory, BufferedImage watermark, Point offset, MapEvent event,
                            List<Text> caption) throws IOException {
        draw.drawImage(territory, 0, 0, null);
        if (event != null && event.kind() == MapEvent.Kind.KILL) {
            double scale = layout.pixelsPerChunk();
            BufferedImage marker = markers[scale >= 8 ? 2 : scale >= 3 ? 1 : 0];
            var position = layout.markerPosition(event.x(), event.z(), marker.getWidth() / 2, offset);
            draw.drawImage(marker, position.x - marker.getWidth() / 2, position.y - marker.getHeight() / 2, null);
        }
        text(draw, caption, captionFont, 14, layout.size() - MapLayout.FOOTER, MapLayout.FOOTER, false);
        plain.write(frame);
        draw.drawImage(watermark, 0, 0, null);
        branded.write(frame);
    }

    private BufferedImage watermark(String town, String descriptor) {
        BufferedImage image = new BufferedImage(layout.size(), WATERMARK_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        var draw = graphics(image);
        try {
            text(draw, List.of(new Text("The " + descriptor.toLowerCase(Locale.ROOT) + " at ", false),
                new Text(town, true)), titleFont, 25, 0, 35, false);
            text(draw, List.of(new Text(style.address(), true)), captionFont.deriveFont(Font.BOLD), 14, 35, 19, true);
        } finally {
            draw.dispose();
        }
        return image;
    }

    private record Text(String value, boolean highlight) {}
    private record Glyph(String value, Font font, int width, boolean highlight) {}

    private void text(Graphics2D draw, List<Text> text, Font face, int cap, int top, int height, boolean gradient) {
        int width = layout.size() - 12;
        for (int size = cap; size >= 6; size--) {
            Font font = face.deriveFont((float) size);
            Font fallback = captionFont.deriveFont((float) size);
            var metrics = draw.getFontMetrics(font);
            int ascent = Math.max(metrics.getAscent(), draw.getFontMetrics(fallback).getAscent());
            int lineHeight = ascent + Math.max(metrics.getDescent(), draw.getFontMetrics(fallback).getDescent());
            var lines = wrap(glyphs(draw, text, font, fallback), width);
            if (lines.size() * lineHeight + 2 > height && size > 6) continue;
            int baseline = top + Math.max(0, (height - lines.size() * lineHeight) / 2) + ascent;
            draw.clipRect(0, top, layout.size(), height);
            for (List<Glyph> line : lines) {
                int lineWidth = line.stream().mapToInt(Glyph::width).sum();
                int left = (layout.size() - lineWidth) / 2;
                int x = left;
                draw.setColor(new Color(style.shadow()));
                for (Glyph glyph : line) {
                    draw.setFont(glyph.font());
                    draw.drawString(glyph.value(), x + 1, baseline + 1);
                    draw.drawString(glyph.value(), x + 2, baseline + 2);
                    x += glyph.width();
                }
                x = left;
                for (Glyph glyph : line) {
                    draw.setFont(glyph.font());
                    int color = gradient ? tint(style.addressStart(), style.addressEnd(), (x - left) / (double) Math.max(1, lineWidth - glyph.width()))
                        : glyph.highlight() ? style.highlight() : style.text();
                    draw.setColor(new Color(color));
                    draw.drawString(glyph.value(), x, baseline);
                    x += glyph.width();
                }
                baseline += lineHeight;
            }
            draw.setClip(null);
            return;
        }
    }

    private static List<Glyph> glyphs(Graphics2D draw, List<Text> text, Font font, Font fallback) {
        List<Glyph> glyphs = new ArrayList<>();
        for (Text part : text) {
            if (part.value() == null) continue;
            part.value().codePoints().forEach(code -> {
                int printable = Character.isISOControl(code) || Character.isWhitespace(code) ? ' ' : code;
                Font glyphFont = font.canDisplay(printable) ? font : fallback;
                String value = glyphFont.canDisplay(printable) ? Character.toString(printable) : "?";
                glyphs.add(new Glyph(value, glyphFont, draw.getFontMetrics(glyphFont).stringWidth(value), part.highlight()));
            });
        }
        return glyphs;
    }

    private static List<List<Glyph>> wrap(List<Glyph> glyphs, int width) {
        List<List<Glyph>> result = new ArrayList<>();
        int start = 0;
        while (start < glyphs.size()) {
            int cursor = start;
            int length = 0;
            int space = -1;
            while (cursor < glyphs.size() && length + glyphs.get(cursor).width() <= width) {
                Glyph glyph = glyphs.get(cursor);
                if (glyph.value().equals(" ")) space = cursor;
                length += glyph.width();
                cursor++;
            }
            int end = cursor == glyphs.size() ? cursor : space > start ? space : Math.max(cursor, start + 1);
            result.add(glyphs.subList(start, end));
            start = end;
            while (start < glyphs.size() && glyphs.get(start).value().equals(" ")) start++;
        }
        return result;
    }

    private static int tint(int start, int finish, double amount) {
        int color = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = start >> shift & 255;
            int b = finish >> shift & 255;
            color |= (int) Math.round(a + (b - a) * amount) << shift;
        }
        return color;
    }

    private BufferedImage marker(String name) throws IOException {
        try (InputStream input = resource(name)) {
            BufferedImage image = ImageIO.read(input);
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getRGB(x, y);
                int colored = pixel & 0xff000000;
                for (int shift = 0; shift <= 16; shift += 8)
                    colored |= ((pixel >> shift & 255) * (style.kill() >> shift & 255) / 255) << shift;
                image.setRGB(x, y, colored);
            }
            return image;
        }
    }

    private BufferedImage surface() { return new BufferedImage(layout.size(), layout.size(), BufferedImage.TYPE_INT_RGB); }

    private static Graphics2D graphics(BufferedImage image) {
        Graphics2D graphics = image.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
        return graphics;
    }

    private static Font loadFont(String name) throws IOException, FontFormatException {
        try (InputStream stream = resource(name)) { return Font.createFont(Font.TRUETYPE_FONT, stream); }
    }

    private static InputStream resource(String name) throws IOException {
        InputStream stream = BattleMapRenderer.class.getResourceAsStream("/battle-maps/" + name);
        if (stream == null) throw new IOException("Missing battle map asset " + name);
        return stream;
    }
}
