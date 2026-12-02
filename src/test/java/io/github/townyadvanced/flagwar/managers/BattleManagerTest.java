package io.github.townyadvanced.flagwar.managers;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.WorldCoord;
import io.github.townyadvanced.flagwar.database.BattleDatabase;
import io.github.townyadvanced.flagwar.events.BattleResumeEvent;
import io.github.townyadvanced.flagwar.listeners.BattleListener;
import io.github.townyadvanced.flagwar.objects.Battle;
import io.github.townyadvanced.flagwar.objects.BattleRecord;
import io.github.townyadvanced.flagwar.objects.BattleStage;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BattleManagerTest {
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final Logger logger = mock(Logger.class);
    private final BattleDatabase database = mock(BattleDatabase.class);
    private final BukkitScheduler scheduler = mock(BukkitScheduler.class);
    private final PluginManager pluginManager = mock(PluginManager.class);
    private final TownyAPI towny = mock(TownyAPI.class);
    private final World world = mock(World.class);
    private final UUID worldId = UUID.randomUUID();
    private final Town town = mock(Town.class);
    private final Resident mayor = mock(Resident.class);
    private final CompletableFuture<Collection<BattleRecord>> savedBattles = new CompletableFuture<>();

    @BeforeAll
    static void initializeTownyTypes() throws ClassNotFoundException {
        try (var settings = mockStatic(TownySettings.class)) {
            settings.when(TownySettings::getTownBlockSize).thenReturn(16);
            settings.when(TownySettings::getTownAccountPrefix).thenReturn("town-");
            Class.forName(WorldCoord.class.getName());
            Class.forName(Town.class.getName());
        }
    }

    BattleManagerTest() {
        when(plugin.getLogger()).thenReturn(logger);
        when(database.getBattles()).thenReturn(savedBattles);
        when(database.insertOrUpdate(any(BattleRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        when(world.getUID()).thenReturn(worldId);
        when(town.getName()).thenReturn("Fahd");
        when(town.getWorld()).thenReturn(world);
        when(mayor.getUUID()).thenReturn(UUID.randomUUID());
        when(towny.getTown("Fahd")).thenReturn(town);
        when(scheduler.runTask(any(Plugin.class), any(Runnable.class))).thenAnswer(invocation -> {
            invocation.<Runnable>getArgument(1).run();
            return null;
        });
    }

    @AfterEach
    void clearActiveBattles() {
        BattleManager.getActiveBattles().clear();
    }

    @Test
    void resumesFahdAfterMissingTownAndOtherRowFailure() {
        when(towny.getTown("Broken")).thenThrow(new IllegalStateException("Lookup failed"));

        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var battles = mockConstruction(Battle.class, (battle, context) -> stubBattle(battle, BattleStage.FLAG))) {
            configureServer(bukkit, api);
            var manager = new BattleManager(plugin, database, null);

            savedBattles.complete(List.of(record("Hemlockbridge", BattleStage.DORMANT),
                record("Broken", BattleStage.FLAG), record("Fahd", BattleStage.FLAG)));

            manager.whenBattlesResumed().join();
            assertEquals(1, battles.constructed().size());
            assertSame(battles.constructed().get(0), BattleManager.getBattle("Fahd"));
            verify(logger).warning(contains("Hemlockbridge (DORMANT)"));
            verify(pluginManager).callEvent(isA(BattleResumeEvent.class));
            verify(database, never()).deleteBattle(anyString());
        }
    }

    @Test
    void townDeletionRetiresDormantBattleWithoutEndingItAgain() {
        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var battles = mockConstruction(Battle.class, (battle, context) -> stubBattle(battle, BattleStage.DORMANT))) {
            configureServer(bukkit, api);
            var listener = new BattleListener(new BattleManager(plugin, database, null));
            savedBattles.complete(List.of(record("Fahd", BattleStage.DORMANT)));
            Battle battle = battles.constructed().get(0);
            verify(battle).retryRestoration();

            listener.onTownDisband(deleteEvent("Fahd"));

            assertNull(BattleManager.getBattle("Fahd"));
            verify(database).deleteBattle("Fahd");
            verify(battle).deleteBossBar();
            verify(battle, never()).prematurelyEndBattle();
        }
    }

    @Test
    void townDeletionBeforeStartupRecoveryDiscardsAlreadyReadRow() {
        var resumeTask = new AtomicReference<Runnable>();
        when(scheduler.runTask(any(Plugin.class), any(Runnable.class))).thenAnswer(invocation -> {
            resumeTask.set(invocation.getArgument(1));
            return null;
        });
        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var battles = mockConstruction(Battle.class)) {
            configureServer(bukkit, api);
            var manager = new BattleManager(plugin, database, null);

            savedBattles.complete(List.of(record("Fahd", BattleStage.DORMANT)));
            new BattleListener(manager).onTownDisband(deleteEvent("Fahd"));
            resumeTask.get().run();

            manager.whenBattlesResumed().join();
            verify(database).deleteBattle("Fahd");
            assertTrue(battles.constructed().isEmpty());
        }
    }

    private void configureServer(MockedStatic<Bukkit> bukkit, MockedStatic<TownyAPI> api) {
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        bukkit.when(() -> Bukkit.getWorld(worldId)).thenReturn(world);
        api.when(TownyAPI::getInstance).thenReturn(towny);
    }

    private void stubBattle(Battle battle, BattleStage stage) {
        when(battle.getContestedTown()).thenReturn(town);
        when(battle.getCurrentStage()).thenReturn(stage);
        when(battle.isInactive()).thenReturn(stage == BattleStage.DORMANT);
        when(battle.getInitialMayor()).thenReturn(mayor);
        when(battle.getHomeBlockCoords()).thenReturn(new WorldCoord("world", worldId, 0, 0));
    }

    private BattleRecord record(String townName, BattleStage stage) {
        return new BattleRecord(townName, "_", "_", 0, 0, 0, true, stage, worldId, List.of(),
            mayor.getUUID(), null, List.of(), null, null);
    }

    private DeleteTownEvent deleteEvent(String townName) {
        DeleteTownEvent event = mock(DeleteTownEvent.class);
        when(event.getTownName()).thenReturn(townName);
        return event;
    }
}
