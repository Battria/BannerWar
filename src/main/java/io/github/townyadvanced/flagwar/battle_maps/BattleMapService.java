package io.github.townyadvanced.flagwar.battle_maps;

import com.palmergames.bukkit.towny.object.WorldCoord;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import io.github.townyadvanced.flagwar.battle_tracking.BattleResultUploader;
import io.github.townyadvanced.flagwar.database.TrackerDatabase.BattleResultPackage;
import io.github.townyadvanced.flagwar.objects.Battle;
import io.github.townyadvanced.flagwar.worldedit.WorldEditService;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** Owns active replays on the server thread and serializes their durable records off-thread. */
public final class BattleMapService {
    private static final Gson JSON = new Gson();
    private static final String INPUT = "input.json";
    private static final String TERRAIN = "terrain.png";
    private static final String JOURNAL = "events.ndjson";
    private static final String COMPLETION = "completion.json";
    private static final String READY = "ready";
    private static final String UPLOADED = "uploaded";

    private record Input(MapLayout layout, MapSettings settings) {}
    private record Replay(Path directory, CompletableFuture<Void> terrainReady) {}
    private record Completion(long id, String town, String descriptor) {}

    private final JavaPlugin plugin;
    private final BattleResultUploader uploader;
    private final Path activeDirectory;
    private final Path resultDirectory;
    private final Map<String, Replay> active = new HashMap<>();
    private final ExecutorService journal = Executors.newSingleThreadExecutor(task -> worker(task, "BannerWar-MapJournal"));
    private final ExecutorService renderer = Executors.newSingleThreadExecutor(task -> worker(task, "BannerWar-MapRenderer"));
    private final Function<String, String> publicName;

    public BattleMapService(JavaPlugin plugin, BattleResultUploader uploader, Function<String, String> publicName) {
        this.plugin = plugin;
        this.uploader = uploader;
        this.publicName = publicName;
        Path data = plugin.getDataFolder().toPath().resolve("battle-maps");
        activeDirectory = data.resolve("replays");
        resultDirectory = data.resolve("results");
    }

    public void start(Battle battle) {
        if (!plugin.getConfig().getBoolean("battle_maps.enabled", true)) return;
        try {
            Path path = replayDirectory(battle);
            Collection<WorldCoord> claims = battle.getInitialTownBlocksAsWorldCoords();
            if (path == null || claims.isEmpty()) return;
            MapSettings settings = MapSettings.read(plugin.getConfig().getConfigurationSection("battle_maps"));
            Input input = new Input(layout(settings.size(), claims), settings);
            var saved = writeAsync("initialize " + path, () -> writeJson(path.resolve(INPUT), input));
            active.put(battle.getContestedTown().getName(), new Replay(path, terrain(battle, path, input, saved)));
        } catch (Exception e) {
            warn("start replay for " + battle.getContestedTown().getName(), e);
        }
    }

    /** Resumes only battles that were already recording a replay before shutdown. */
    public boolean resume(Battle battle) {
        Path path = replayDirectory(battle);
        if (path == null || !Files.isRegularFile(path.resolve(INPUT)) || Files.exists(path.resolve(COMPLETION))) return false;
        try {
            Input input = readJson(path.resolve(INPUT), Input.class);
            var recovered = writeAsync("recover " + path, () -> trimJournal(path.resolve(JOURNAL)));
            CompletableFuture<Void> ready = Files.isRegularFile(path.resolve(TERRAIN)) ? recovered
                : terrain(battle, path, input, recovered);
            active.put(battle.getContestedTown().getName(), new Replay(path, ready));
            return true;
        } catch (Exception e) {
            warn("resume replay " + path, e);
            return false;
        }
    }

    private Path replayDirectory(Battle battle) {
        var id = battle.getSnapshotIdForStorage();
        return id == null ? null : activeDirectory.resolve(id.toString());
    }

    private TerrainPalette palette() throws Exception {
        if (!Files.exists(plugin.getDataFolder().toPath().resolve(TerrainPalette.RESOURCE)))
            plugin.saveResource(TerrainPalette.RESOURCE, false);
        return TerrainPalette.load(plugin);
    }

    private CompletableFuture<Void> terrain(Battle battle, Path path, Input input,
                                            CompletableFuture<Void> initialized) throws Exception {
        var raster = new TerrainRaster(input.layout(), input.settings().background());
        if (battle.isRegenerationSkipped()) return initialized.thenCompose(ignored -> saveTerrain(path, raster));

        // Queue on the snapshot worker immediately, ahead of any restore that can retire the schematics.
        TerrainPalette palette = palette();
        var sampled = WorldEditService.sampleBattleTerrain(battle.getContestedTown(), battle.getInitialTownBlocksAsWorldCoords(),
            battle.getSnapshotIdForStorage(), raster, palette::color, palette::isWater);
        return initialized.thenCombine(sampled, (ignored, result) -> result).thenCompose(result -> saveTerrain(path, result));
    }

    private CompletableFuture<Void> saveTerrain(Path path, TerrainRaster raster) {
        return writeAsync("save terrain " + path, () -> {
            Path temp = path.resolve(TERRAIN + ".tmp");
            if (!ImageIO.write(raster.image(), "png", temp.toFile())) throw new IOException("PNG writer unavailable");
            publish(temp, path.resolve(TERRAIN));
        });
    }

    private static MapLayout layout(int size, Collection<WorldCoord> claims) {
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (WorldCoord claim : claims) {
            minX = Math.min(minX, claim.getX());
            maxX = Math.max(maxX, claim.getX());
            minZ = Math.min(minZ, claim.getZ());
            maxZ = Math.max(maxZ, claim.getZ());
        }
        return new MapLayout(size, minX * 16, minZ * 16, maxX * 16 + 15, maxZ * 16 + 15);
    }

    public void claim(Battle battle, int x, int z, String player, boolean reclaim) {
        add(battle.getContestedTown().getName(), new MapEvent(reclaim ? MapEvent.Kind.RECLAIM : MapEvent.Kind.CAPTURE, x, z, player, null));
    }

    public void kill(String townName, Location location, String victim, String killer) {
        add(townName, new MapEvent(MapEvent.Kind.KILL, location.getBlockX(), location.getBlockZ(), victim, killer));
    }

    private void add(String townName, MapEvent event) {
        Replay replay = active.get(townName);
        if (replay == null) return;
        writeAsync("record event for " + townName, () -> {
            byte[] line = (JSON.toJson(event) + '\n').getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(replay.directory().resolve(JOURNAL),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
                ByteBuffer bytes = ByteBuffer.wrap(line);
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(false);
            }
        });
    }

    /** Removes the live recording synchronously, then attaches its final result ID when packaging succeeds. */
    public java.util.function.BiConsumer<BattleResultPackage, CompletableFuture<Void>> finish(String town) {
        Replay replay = active.remove(town);
        if (replay == null) return (battle, published) -> {};
        return (battle, published) -> {
            String descriptor = JsonParser.parseString(battle.summaryJson()).getAsJsonObject().get("descriptor").getAsString();
            Completion completion = new Completion(battle.battleId(), town, descriptor);
            var saved = writeAsync("seal replay for " + town, () -> writeJson(replay.directory().resolve(COMPLETION), completion));
            saved.thenCombine(replay.terrainReady(), (ignored, terrain) -> completion)
                .thenApplyAsync(result -> render(replay.directory(), result), renderer)
                .thenCombine(published, (path, ignored) -> path)
                .thenAcceptAsync(path -> upload(completion.id(), path), renderer)
                .exceptionally(e -> { warn("finish replay for " + town, e); return null; });
        };
    }

    /** Restarts GIF generation or upload after an earlier shutdown or failed request. */
    public CompletableFuture<Void> retry() {
        return CompletableFuture.runAsync(() -> {
            if (!Files.isDirectory(activeDirectory)) return;
            try (var paths = Files.list(activeDirectory)) {
                for (Path path : paths.toList()) {
                    if (!Files.isRegularFile(path.resolve(COMPLETION))) continue;
                    try {
                        Completion completion = readJson(path.resolve(COMPLETION), Completion.class);
                        upload(completion.id(), render(path, completion));
                    } catch (Exception e) {
                        warn("recover replay " + path, e);
                    }
                }
            } catch (IOException e) {
                warn("list pending replays", e);
            }
        }, renderer);
    }

    /** Resends both GIFs for one battle, rendering its saved replay first if necessary. */
    public CompletableFuture<Boolean> retryUpload(long battleId) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                Path result = resultDirectory.resolve(Long.toString(battleId));
                if (!Files.exists(result.resolve(READY))) {
                    result = renderSavedReplay(battleId);
                    if (result == null) return false;
                }
                if (!uploader.uploadMaps(battleId, result)) {
                    throw new IOException("Website upload settings are unavailable.");
                }
                Files.write(result.resolve(UPLOADED), new byte[0]);
                return true;
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                throw new IllegalStateException("Battle " + battleId + " result uploaded. Replay map retry failed. " + e.getMessage(), e);
            }
        }, renderer);
    }

    private Path renderSavedReplay(long battleId) throws IOException {
        if (!Files.isDirectory(activeDirectory)) return null;
        try (var paths = Files.list(activeDirectory)) {
            for (Path path : paths.toList()) {
                Path saved = path.resolve(COMPLETION);
                if (!Files.isRegularFile(saved)) continue;
                Completion completion;
                try {
                    completion = readJson(saved, Completion.class);
                } catch (IOException | JsonParseException e) {
                    warn("read replay completion " + saved, e);
                    continue;
                }
                if (completion != null && completion.id() == battleId) return render(path, completion);
            }
        }
        return null;
    }

    private Path render(Path replay, Completion completion) {
        Path result = resultDirectory.resolve(Long.toString(completion.id()));
        try {
            if (Files.exists(result.resolve(READY))) return result;
            Input input = readJson(replay.resolve(INPUT), Input.class);
            var terrain = ImageIO.read(replay.resolve(TERRAIN).toFile());
            if (terrain == null || terrain.getWidth() != input.layout().size() || terrain.getHeight() != input.layout().size())
                throw new IOException("Invalid replay terrain " + replay.resolve(TERRAIN));
            var events = new ArrayList<MapEvent>();
            Path eventFile = replay.resolve(JOURNAL);
            if (Files.exists(eventFile)) {
                trimJournal(eventFile);
                try (var reader = Files.newBufferedReader(eventFile)) {
                    for (String line; (line = reader.readLine()) != null;) events.add(JSON.fromJson(line, MapEvent.class));
                }
            }
            Files.createDirectories(result);
            Path plain = result.resolve("plain.gif.tmp");
            Path branded = result.resolve("branded.gif.tmp");
            Files.deleteIfExists(plain);
            Files.deleteIfExists(branded);
            new BattleMapRenderer(input.layout(), input.settings()).render(terrain, events, completion.town(), completion.descriptor(),
                publicName, plain, branded);
            publish(plain, result.resolve("plain.gif"));
            publish(branded, result.resolve("branded.gif"));
            Files.createFile(result.resolve(READY));
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("Could not render battle " + completion.id(), e);
        }
    }

    private void upload(long id, Path result) {
        try {
            if (!Files.exists(result.resolve(UPLOADED)) && uploader.uploadMaps(id, result)) Files.createFile(result.resolve(UPLOADED));
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            warn("upload replay " + id, e);
        }
    }

    public void stop() {
        active.clear();
        journal.shutdown();
        renderer.shutdownNow();
        try {
            if (!journal.awaitTermination(2, TimeUnit.SECONDS))
                plugin.getLogger().warning("Battle map journal is still flushing at shutdown.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private CompletableFuture<Void> writeAsync(String description, IoTask task) {
        return CompletableFuture.runAsync(() -> {
            try { task.run(); }
            catch (IOException e) { throw new IllegalStateException(description, e); }
        }, journal).whenComplete((ignored, error) -> { if (error != null) warn(description, error); });
    }

    @FunctionalInterface
    private interface IoTask { void run() throws IOException; }

    private static void trimJournal(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            long end = file.length();
            while (end > 0) {
                file.seek(end - 1);
                if (file.read() == '\n') break;
                end--;
            }
            if (end < file.length()) file.setLength(end);
        }
    }

    private static void writeJson(Path path, Object value) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(temp, JSON.toJson(value));
        publish(temp, path);
    }

    private static <T> T readJson(Path path, Class<T> type) throws IOException {
        return JSON.fromJson(Files.readString(path), type);
    }

    private static void publish(Path source, Path target) throws IOException {
        try { Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    private static Thread worker(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }

    private void warn(String action, Throwable error) {
        plugin.getLogger().log(java.util.logging.Level.WARNING, "Could not " + action + " for battle maps", error);
    }
}
