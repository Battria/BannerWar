package io.github.townyadvanced.flagwar.battle_maps;

import com.google.gson.Gson;
import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.WorldCoord;
import io.github.townyadvanced.flagwar.battle_tracking.BattleResultUploader;
import io.github.townyadvanced.flagwar.database.TrackerDatabase.BattleResultPackage;
import io.github.townyadvanced.flagwar.objects.Battle;
import io.github.townyadvanced.flagwar.worldedit.WorldEditService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BattleMapServiceTest {
    @TempDir Path data;

    @Test
    void forcedRetryResendsSavedMapsWithAnUploadMarker() throws Exception {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        Path result = Files.createDirectories(data.resolve("battle-maps/results/76"));
        Files.createFile(result.resolve("ready"));
        Files.createFile(result.resolve("uploaded"));
        var uploader = mock(BattleResultUploader.class);
        when(uploader.uploadMaps(76, result)).thenReturn(true);
        var service = new BattleMapService(plugin, uploader, Function.identity());
        try {
            assertTrue(service.retryUpload(76).get(5, TimeUnit.SECONDS));
            verify(uploader).uploadMaps(76, result);
            assertTrue(Files.isRegularFile(result.resolve("uploaded")));
            assertFalse(service.retryUpload(77).get(5, TimeUnit.SECONDS));
            verifyNoMoreInteractions(uploader);
        } finally {
            service.stop();
        }
    }

    @Test
    void rendersCrisisReplayWithoutReadingSnapshotTerrain() throws Exception {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("BattleMapServiceTest"));
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        var battle = mock(Battle.class);
        Town town;
        WorldCoord claim;
        try (var settings = mockStatic(TownySettings.class)) {
            settings.when(TownySettings::getTownBlockSize).thenReturn(16);
            settings.when(TownySettings::getTownAccountPrefix).thenReturn("town-");
            town = mock(Town.class);
            claim = new WorldCoord("world", UUID.randomUUID(), 0, 0);
        }
        when(town.getName()).thenReturn("North Gate");
        when(battle.getContestedTown()).thenReturn(town);
        UUID id = UUID.randomUUID();
        when(battle.getSnapshotIdForStorage()).thenReturn(id);
        when(battle.isRegenerationSkipped()).thenReturn(true);
        when(battle.getInitialTownBlocksAsWorldCoords()).thenReturn(List.of(claim));

        Path run = data.resolve("battle-maps/replays/" + id);
        Path result = data.resolve("battle-maps/results/42");
        var uploaded = new CountDownLatch(1);
        var uploader = mock(BattleResultUploader.class);
        when(uploader.uploadMaps(42, result)).thenAnswer(call -> { uploaded.countDown(); return true; });
        var service = new BattleMapService(plugin, uploader, Function.identity());
        try (var snapshots = mockStatic(WorldEditService.class)) {
            service.start(battle);
            service.claim(battle, 0, 0, "Bob", false);
            service.finish("North Gate").accept(new BattleResultPackage(42, "{\"descriptor\":\"Skirmish\"}", null),
                CompletableFuture.completedFuture(null));

            assertTrue(uploaded.await(10, TimeUnit.SECONDS));
            assertEquals(1, Files.readAllLines(run.resolve("events.ndjson")).size());
            var terrain = ImageIO.read(run.resolve("terrain.png").toFile());
            assertEquals(MapSettings.defaults().background(), terrain.getRGB(0, 0) & 0xffffff);
            assertTrue(Files.exists(result.resolve("plain.gif")));
            snapshots.verifyNoInteractions();
        } finally {
            service.stop();
        }
    }

    @Test
    void resumesOrderedEventsRepairsPartialJournalAndRetriesPendingPair() throws Exception {
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("BattleMapServiceTest"));
        var battle = mock(Battle.class);
        Town town;
        try (var settings = mockStatic(TownySettings.class)) {
            settings.when(TownySettings::getTownAccountPrefix).thenReturn("town-");
            town = mock(Town.class);
        }
        when(town.getName()).thenReturn("North Gate");
        when(battle.getContestedTown()).thenReturn(town);
        UUID id = UUID.randomUUID();
        when(battle.getSnapshotIdForStorage()).thenReturn(id);

        Path run = Files.createDirectories(data.resolve("battle-maps/replays/" + id));
        Path result = data.resolve("battle-maps/results/42");
        var settings = MapSettings.defaults();
        var layout = new MapLayout(360, -64, -64, 95, 95);
        var json = new Gson();
        Files.writeString(run.resolve("input.json"), json.toJson(Map.of("layout", layout, "settings", settings)));
        ImageIO.write(new TerrainRaster(layout, settings.background()).image(), "png", run.resolve("terrain.png").toFile());
        var capture = new MapEvent(MapEvent.Kind.CAPTURE, 0, 0, "Alice", null);
        Files.writeString(run.resolve("events.ndjson"), json.toJson(capture) + "\n{\"kind\":");

        var firstUpload = new CountDownLatch(1);
        var offline = mock(BattleResultUploader.class);
        when(offline.uploadMaps(42, result)).thenAnswer(call -> { firstUpload.countDown(); return false; });
        var service = new BattleMapService(plugin, offline, Function.identity());
        try {
            assertTrue(service.resume(battle));
            service.claim(battle, 0, 0, "Bob", true);
            service.finish("North Gate").accept(new BattleResultPackage(42, "{\"descriptor\":\"Skirmish\"}", null),
                CompletableFuture.completedFuture(null));
            assertTrue(firstUpload.await(10, TimeUnit.SECONDS));
            assertEquals(2, Files.readAllLines(run.resolve("events.ndjson")).size());
            assertTrue(Files.isRegularFile(result.resolve("plain.gif")));
            assertTrue(Files.isRegularFile(result.resolve("branded.gif")));
            assertFalse(Files.exists(result.resolve("uploaded")));
        } finally {
            service.stop();
        }

        var online = mock(BattleResultUploader.class);
        when(online.uploadMaps(42, result)).thenReturn(true);
        var restarted = new BattleMapService(plugin, online, Function.identity());
        try {
            assertFalse(restarted.resume(battle));
            restarted.retry().get(10, TimeUnit.SECONDS);
            assertTrue(Files.exists(result.resolve("uploaded")));
            var reader = ImageIO.getImageReadersByFormatName("gif").next();
            try (var image = ImageIO.createImageInputStream(result.resolve("plain.gif").toFile())) {
                reader.setInput(image);
                assertEquals(3, reader.getNumImages(true));
                var cell = layout.chunk(0, 0);
                assertEquals(settings.reclaim(), reader.read(2).getRGB(cell.x, cell.y) & 0xffffff);
            } finally {
                reader.dispose();
            }
        } finally {
            restarted.stop();
        }
    }
}
