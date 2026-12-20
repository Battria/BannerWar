package io.github.townyadvanced.flagwar.battle_tracking;

import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.config.FlagWarConfig;
import io.github.townyadvanced.flagwar.database.TrackerDatabase.BattleResultPackage;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Uploads completed battle packages to the configured Battria website without blocking the server thread. */
public final class BattleResultUploader {
    private static final HttpClient HTTP_CLIENT = HttpClient.newHttpClient();
    private static final int MAX_REDIRECTS = 5;
    private final Map<Long, CompletableFuture<Void>> inFlight = new HashMap<>();

    /** Uploads the summary, archive, and publish request in the website's required order. */
    public CompletableFuture<Void> upload(BattleResultPackage battlePackage) {
        return upload(battlePackage, false);
    }

    /** Retries the upload and reports unavailable website settings as a failure. */
    public CompletableFuture<Void> retryUpload(BattleResultPackage battlePackage) {
        return upload(battlePackage, true);
    }

    private synchronized CompletableFuture<Void> upload(BattleResultPackage battlePackage, boolean required) {
        long battleId = battlePackage.battleId();
        CompletableFuture<Void> current = inFlight.get(battleId);
        if (current != null && !current.isDone()) return current;
        if (!FlagWarConfig.isBattleResultUploadEnabled()) {
            return required ? CompletableFuture.failedFuture(new IllegalStateException("Battle result upload is disabled."))
                : CompletableFuture.completedFuture(null);
        }

        String baseUrl = FlagWarConfig.getBattleResultWebsiteUrl().replaceAll("/+$", "");
        String key = FlagWarConfig.getBattleResultHmacKey();
        if (baseUrl.isEmpty() || key.isEmpty()) {
            String message = "Battle result upload is enabled without a website URL or HMAC key.";
            if (required) return CompletableFuture.failedFuture(new IllegalStateException(message));
            FlagWar.getInstance().getLogger().warning(message);
            return CompletableFuture.completedFuture(null);
        }

        CompletableFuture<Void> publication = CompletableFuture.runAsync(() -> {
            try {
                String basePath = "/api/internal/battles/" + battleId;
                send(baseUrl, basePath + "/summary", "PUT", battlePackage.summaryJson().getBytes(StandardCharsets.UTF_8), "application/json", key);
                sendFile(baseUrl, basePath + "/damage", battlePackage.archivePath(), "application/gzip", key);
                send(baseUrl, basePath + "/complete", "POST", new byte[0], "application/json", key);
            } catch (IOException | InterruptedException | GeneralSecurityException e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new IllegalStateException("Failed to upload battle result " + battleId + ". " + e.getMessage(), e);
            }
        });
        inFlight.put(battleId, publication);
        publication.whenComplete((ignored, ex) -> {
            synchronized (this) {
                inFlight.remove(battleId, publication);
            }
            if (ex != null) FlagWar.getInstance().getLogger().warning(ex.getMessage());
        });
        return publication;
    }

    /** Publishes completed map files. A disabled or unconfigured site leaves the local pair pending. */
    public boolean uploadMaps(long battleId, Path directory) throws IOException, InterruptedException, GeneralSecurityException {
        if (!FlagWarConfig.isBattleResultUploadEnabled()) return false;
        String baseUrl = FlagWarConfig.getBattleResultWebsiteUrl().replaceAll("/+$", "");
        String key = FlagWarConfig.getBattleResultHmacKey();
        if (baseUrl.isEmpty() || key.isEmpty()) return false;
        for (String variant : List.of("plain", "branded")) {
            Path file = directory.resolve(variant + ".gif");
            sendFile(baseUrl, "/api/internal/battles/" + battleId + "/map/" + variant, file, "image/gif", key);
        }
        return true;
    }

    /**
     * Returns the public stats-page URL for a successfully published battle.
     * @return the stats-page URL, or {@code null} when publishing is unavailable
     */
    public String getStatsPageUrl(long battleId) {
        if (!FlagWarConfig.isBattleResultUploadEnabled()) return null;

        String baseUrl = FlagWarConfig.getBattleResultWebsiteUrl().replaceAll("/+$", "");
        String subdirectory = FlagWarConfig.getBattleResultWebsiteSubdirectory().replaceAll("^/+|/+$", "");
        if (baseUrl.isEmpty() || subdirectory.isEmpty()
            || FlagWarConfig.getBattleResultHmacKey().isEmpty()) return null;

        return baseUrl + "/" + subdirectory + "/" + battleId;
    }

    private static void send(String baseUrl, String path, String method, byte[] body, String contentType, String key)
        throws IOException, InterruptedException, GeneralSecurityException {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        send(URI.create(baseUrl + path), path, method, HttpRequest.BodyPublishers.ofByteArray(body), contentType, hash, key, null);
    }

    private static void sendFile(String baseUrl, String path, Path file, String contentType, String key)
        throws IOException, InterruptedException, GeneralSecurityException {
        Duration timeout = contentType.equals("image/gif") ? Duration.ofMinutes(2) : null;
        send(URI.create(baseUrl + path), path, "PUT", HttpRequest.BodyPublishers.ofFile(file), contentType, sha256(file), key, timeout);
    }

    private static void send(URI initialUri, String path, String method, HttpRequest.BodyPublisher body,
                             String contentType, String hash, String key, Duration timeout)
        throws IOException, InterruptedException, GeneralSecurityException {
        URI uri = initialUri;
        for (int redirects = 0; ; redirects++) {
            // Preserve the configured API path signature on the initial route.
            String signedPath = initialUri.getRawPath().equals(uri.getRawPath()) ? path : uri.getRawPath();
            if (signedPath.isEmpty()) signedPath = "/";
            long timestamp = System.currentTimeMillis();
            String signature = sign(timestamp + "\n" + method + "\n" + signedPath + "\n" + hash, key);
            HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .header("Content-Type", contentType)
                .header("X-Battria-Timestamp", Long.toString(timestamp))
                .header("X-Battria-Signature", signature)
                .method(method, body);
            if (timeout != null) request.timeout(timeout);

            HttpResponse<Void> response = HTTP_CLIENT.send(request.build(), HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status / 100 == 2) return;

            String failure = method + " " + signedPath + " returned HTTP " + status;
            if (status != 301 && status != 302 && status != 307 && status != 308) throw new IOException(failure);
            if (redirects == MAX_REDIRECTS) throw new IOException(failure + " (too many redirects)");

            String location = response.headers().firstValue("Location").orElse("");
            if (location.isBlank()) throw new IOException(failure + " (missing redirect location)");
            URI destination;
            try {
                destination = uri.resolve(location);
            } catch (IllegalArgumentException e) {
                throw new IOException(failure + " (invalid redirect location)", e);
            }
            if (!isAllowedRedirect(uri, destination)) {
                throw new IOException(failure + " (redirect must stay on the same origin or upgrade to HTTPS on the same host)");
            }
            uri = destination;
        }
    }

    private static boolean isAllowedRedirect(URI from, URI to) {
        if (!from.getHost().equalsIgnoreCase(to.getHost()) || to.getRawUserInfo() != null) return false;

        int fromPort = effectivePort(from);
        int toPort = effectivePort(to);
        if (from.getScheme().equalsIgnoreCase(to.getScheme())) return fromPort == toPort;
        return "http".equalsIgnoreCase(from.getScheme()) && fromPort == 80
            && "https".equalsIgnoreCase(to.getScheme()) && toPort == 443;
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() != -1) return uri.getPort();
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String sign(String payload, String key) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static String sha256(Path file) throws IOException, GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new DigestInputStream(Files.newInputStream(file), digest)) {
            input.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
