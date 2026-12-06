package io.github.townyadvanced.flagwar.managers;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.WorldCoord;
import io.github.townyadvanced.flagwar.BannerWarAPI;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.database.BattleDatabase;
import io.github.townyadvanced.flagwar.events.BattleResumeEvent;
import io.github.townyadvanced.flagwar.events.BattleStartEvent;
import io.github.townyadvanced.flagwar.listeners.BattleListener;
import io.github.townyadvanced.flagwar.objects.BannerPlacerRecord;
import io.github.townyadvanced.flagwar.objects.Battle;
import io.github.townyadvanced.flagwar.objects.BattleRecord;
import io.github.townyadvanced.flagwar.objects.BattleStage;
import io.github.townyadvanced.flagwar.objects.CellUnderAttack;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayDeque;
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
            settings.when(TownySettings::getNationAccountPrefix).thenReturn("nation-");
            Class.forName(WorldCoord.class.getName());
            Class.forName(Town.class.getName());
            Class.forName(Nation.class.getName());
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
    void recordsWinningHomeFlagBeforeEndingTheBattle() {
        try (var bukkit = mockStatic(Bukkit.class); var townyApi = mockStatic(TownyAPI.class)) {
            configureServer(bukkit, townyApi);
            var server = mock(Server.class);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            when(server.getWorld("world")).thenReturn(world);
            try (var api = mockStatic(BannerWarAPI.class); var flags = mockStatic(FlagWar.class)) {
                flags.when(FlagWar::getInstance).thenReturn(plugin);
                var cell = mock(CellUnderAttack.class);
                when(cell.getWorldName()).thenReturn("world");
                when(cell.getNameOfFlagOwner()).thenReturn("Atlas");
                when(cell.getX()).thenReturn(4);
                when(cell.getZ()).thenReturn(7);
                var home = new WorldCoord("world", 4, 7);
                var battle = mock(Battle.class);
                when(battle.getHomeBlockCoords()).thenReturn(home);
                when(battle.isFlagging()).thenReturn(true);
                api.when(() -> BannerWarAPI.getBattleAt(home)).thenReturn(battle);
                doAnswer(invocation -> {
                    flags.verify(() -> FlagWar.recordFinalFlagSuccess(cell));
                    return null;
                }).when(battle).loseDefense();

                var manager = new BattleManager(plugin, database, mock(WaypointManager.class));
                assertTrue(manager.registerAttackWon(cell));
                verify(battle).loseDefense();
            }
        }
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

    @Test
    void queuedStartsRecheckAttackingAndDefendingNations() {
        Nation attacker = mock(Nation.class);
        Nation defender = mock(Nation.class);
        Nation outsideNation = mock(Nation.class);
        Town otherTarget = mock(Town.class);
        when(otherTarget.getName()).thenReturn("OtherTown");
        when(towny.getTown("OtherTown")).thenReturn(otherTarget);
        when(mayor.getTownOrNull()).thenReturn(town);
        var tasks = new ArrayDeque<Runnable>();
        when(scheduler.runTask(any(Plugin.class), any(Runnable.class))).thenAnswer(invocation -> {
            tasks.add(invocation.getArgument(1));
            return null;
        });

        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var bannerPlacements = mockStatic(BannerPlacerRecord.class);
             var battles = mockConstruction(Battle.class, (battle, context) -> {
                 stubBattle(battle, BattleStage.PRE_FLAG);
                 when(battle.getAttacker()).thenReturn((Nation) context.arguments().get(0));
                 when(battle.getDefender()).thenReturn((Nation) context.arguments().get(1));
                 when(battle.isActive()).thenReturn(true);
             })) {
            configureServer(bukkit, api);
            bannerPlacements.when(() -> BannerPlacerRecord.of(town)).thenReturn(new BannerPlacerRecord(town, 1));
            Server server = mock(Server.class);
            when(server.getPluginManager()).thenReturn(pluginManager);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            var manager = new BattleManager(plugin, database, null);
            assertNotNull(manager.getWarStartBlockReason(attacker));
            savedBattles.complete(List.of());
            tasks.remove().run();

            manager.startBattle(town, attacker, defender, mayor);
            manager.startBattle(otherTarget, attacker, outsideNation, mayor);
            manager.startBattle(otherTarget, defender, outsideNation, mayor);
            while (!tasks.isEmpty()) tasks.remove().run();

            assertEquals(1, battles.constructed().size());
            verify(pluginManager).callEvent(isA(BattleStartEvent.class));
            assertNotNull(manager.getWarStartBlockReason(attacker));
            assertNotNull(manager.getWarStartBlockReason(defender));
            assertNull(manager.getWarStartBlockReason(outsideNation));

            when(battles.constructed().get(0).isActive()).thenReturn(false);
            assertNull(manager.getWarStartBlockReason(attacker));
            assertNull(manager.getWarStartBlockReason(defender));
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
