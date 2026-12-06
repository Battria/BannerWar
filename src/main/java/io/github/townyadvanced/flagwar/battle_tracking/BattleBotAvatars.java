package io.github.townyadvanced.flagwar.battle_tracking;

import com.google.gson.JsonParser;
import org.flintstqne.adminCore.skin.SkinAPI;
import org.flintstqne.adminCore.skin.SkinData;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** Renders TownyAI bot overrides as small PNG heads for the published battle summary. */
final class BattleBotAvatars {
    private static final String TEXTURE_BASE = "https://textures.minecraft.net/texture/";
    private static final Pattern TEXTURE_URL = Pattern.compile("https?://textures\\.minecraft\\.net/texture/([0-9a-f]{32,64})");
    private static final int MAX_SKIN_BYTES = 64 * 1024;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private BattleBotAvatars() {}

    /** Call off the server thread. An empty image still records that the participant is a bot. */
    static Map<String, Optional<String>> resolve(Map<String, UUID> participants, Set<String> bots, boolean adminCoreEnabled) {
        Map<String, Optional<String>> avatars = new HashMap<>();
        Map<String, Optional<String>> byTexture = new HashMap<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);

        for (var participant : participants.entrySet()) {
            if (participant.getKey() == null || !bots.contains(participant.getKey())) continue;
            var avatar = adminCoreEnabled
                ? SkinAPI.getSkin(participant.getValue()).map(SkinData::value)
                    .flatMap(BattleBotAvatars::textureHash)
                    .flatMap(hash -> byTexture.computeIfAbsent(hash, key -> downloadAvatar(key, deadline)))
                : Optional.<String>empty();
            avatars.put(participant.getKey(), avatar);
        }
        return avatars;
    }

    static Optional<String> textureHash(String value) {
        if (value == null || value.length() > 8192) return Optional.empty();
        try {
            String json = new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
            var url = JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("textures").getAsJsonObject("SKIN").get("url").getAsString();
            var match = TEXTURE_URL.matcher(url);
            return match.matches() ? Optional.of(match.group(1)) : Optional.empty();
        } catch (RuntimeException invalidTexture) {
            return Optional.empty();
        }
    }

    private static Optional<String> downloadAvatar(String hash, long deadline) {
        long timeout = Math.min(TimeUnit.SECONDS.toNanos(2), deadline - System.nanoTime());
        if (timeout <= 0 || Thread.currentThread().isInterrupted()) return Optional.empty();
        var request = HttpRequest.newBuilder(URI.create(TEXTURE_BASE + hash)).GET().build();
        var download = HTTP.sendAsync(request, response -> {
            if (response.statusCode() != 200 || response.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_SKIN_BYTES) {
                return HttpResponse.BodySubscribers.replacing(new byte[0]);
            }
            return HttpResponse.BodySubscribers.ofByteArray();
        });
        try {
            byte[] png = download.get(timeout, TimeUnit.NANOSECONDS).body();
            return renderHead(png);
        } catch (InterruptedException interrupted) {
            download.cancel(true);
            Thread.currentThread().interrupt();
        } catch (TimeoutException timedOut) {
            download.cancel(true);
        } catch (ExecutionException | IOException | RuntimeException invalidSkin) {
            // Battle publishing still succeeds with the default head.
        }
        return Optional.empty();
    }

    static Optional<String> renderHead(byte[] png) throws IOException {
        if (png.length == 0 || png.length > MAX_SKIN_BYTES) return Optional.empty();
        var reader = ImageIO.getImageReadersByFormatName("PNG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(png))) {
            reader.setInput(input, true, true);
            int height = reader.getHeight(0);
            if (reader.getWidth(0) != 64 || (height != 32 && height != 64)) return Optional.empty();

            var skin = reader.read(0);
            var head = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    head.setRGB(x, y, skin.getRGB(x + 8, y + 8) | 0xff000000);
                }
            }
            if (height == 64 || hasLegacyOverlay(skin)) {
                var graphics = head.createGraphics();
                try {
                    graphics.drawImage(skin.getSubimage(40, 8, 8, 8), 0, 0, null);
                } finally {
                    graphics.dispose();
                }
            }
            var output = new ByteArrayOutputStream();
            ImageIO.write(head, "PNG", output);
            return Optional.of(Base64.getEncoder().encodeToString(output.toByteArray()));
        } finally {
            reader.dispose();
        }
    }

    private static boolean hasLegacyOverlay(BufferedImage skin) {
        // Minecraft ignores the unused, opaque overlay region on old skins.
        for (int y = 0; y < 32; y++) {
            for (int x = 32; x < 64; x++) {
                if ((skin.getRGB(x, y) >>> 24) < 128) return true;
            }
        }
        return false;
    }
}
