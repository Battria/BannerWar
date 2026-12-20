package io.github.townyadvanced.flagwar.managers;

import com.palmergames.bukkit.towny.Towny;
import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownyEconomyHandler;
import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.TownBlock;
import com.palmergames.bukkit.towny.object.WorldCoord;
import com.palmergames.bukkit.towny.object.economy.Account;
import com.palmergames.bukkit.towny.utils.TownRuinUtil;
import io.github.townyadvanced.flagwar.BannerWarAPI;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.config.BannerWarConfig;
import io.github.townyadvanced.flagwar.database.BattleDatabase;
import io.github.townyadvanced.flagwar.database.DatabaseManager;
import io.github.townyadvanced.flagwar.events.BattleEndEvent;
import io.github.townyadvanced.flagwar.events.BattleResumeEvent;
import io.github.townyadvanced.flagwar.events.BattleStartEvent;
import io.github.townyadvanced.flagwar.events.TownRegenerationFinishEvent;
import io.github.townyadvanced.flagwar.events.TownRegenerationSkippedEvent;
import io.github.townyadvanced.flagwar.listeners.BattleListener;
import io.github.townyadvanced.flagwar.objects.BannerPlacerRecord;
import io.github.townyadvanced.flagwar.objects.Battle;
import io.github.townyadvanced.flagwar.objects.BattleRecord;
import io.github.townyadvanced.flagwar.objects.BattleStage;
import io.github.townyadvanced.flagwar.objects.CellUnderAttack;
import io.github.townyadvanced.flagwar.util.CivicsUtil;
import io.github.townyadvanced.flagwar.worldedit.WorldEditService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.nio.file.Path;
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
        try (var settings = mockStatic(TownySettings.class); var bukkit = mockStatic(Bukkit.class);
             var townyPlugin = mockStatic(Towny.class)) {
            settings.when(TownySettings::getTownBlockSize).thenReturn(16);
            settings.when(TownySettings::getTownAccountPrefix).thenReturn("town-");
            settings.when(TownySettings::getNationAccountPrefix).thenReturn("nation-");
            bukkit.when(Bukkit::getBukkitVersion).thenReturn("1.21.11-R0.1-SNAPSHOT");
            var towny = mock(Towny.class);
            when(towny.getLogger()).thenReturn(mock(Logger.class));
            townyPlugin.when(Towny::getPlugin).thenReturn(towny);
            settings.when(TownySettings::getCachedBankTimeout).thenReturn(0L);
            Class.forName(WorldCoord.class.getName());
            Class.forName(Town.class.getName());
            Class.forName(Nation.class.getName());
            Class.forName(Account.class.getName());
        }
    }

    BattleManagerTest() {
        when(plugin.getLogger()).thenReturn(logger);
        when(database.getBattles()).thenReturn(savedBattles);
        when(database.insertOrUpdate(any(BattleRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        when(world.getUID()).thenReturn(worldId);
        when(world.getName()).thenReturn("world");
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
    void queuedStartsRecheckAttackingAndDefendingNationsBeforeCharging() {
        Nation attacker = mock(Nation.class);
        Nation defender = mock(Nation.class);
        Nation outsideNation = mock(Nation.class);
        Town otherTarget = mock(Town.class);
        when(otherTarget.getName()).thenReturn("OtherTown");
        when(towny.getTown("OtherTown")).thenReturn(otherTarget);
        when(mayor.getTownOrNull()).thenReturn(town);
        Account payer = mock(Account.class);
        when(mayor.getAccount()).thenReturn(payer);
        when(payer.canPayFromHoldings(100)).thenReturn(true);
        when(payer.withdraw(100, "War - WarBannerCost")).thenReturn(true);
        var tasks = new ArrayDeque<Runnable>();
        when(scheduler.runTask(any(Plugin.class), any(Runnable.class))).thenAnswer(invocation -> {
            tasks.add(invocation.getArgument(1));
            return null;
        });

        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var economy = mockStatic(TownyEconomyHandler.class);
             var bannerPlacements = mockStatic(BannerPlacerRecord.class);
             var battles = mockConstruction(Battle.class, (battle, context) -> {
                 stubBattle(battle, BattleStage.PRE_FLAG);
                 when(battle.getAttacker()).thenReturn((Nation) context.arguments().get(0));
                 when(battle.getDefender()).thenReturn((Nation) context.arguments().get(1));
                 when(battle.isActive()).thenReturn(true);
             })) {
            configureServer(bukkit, api);
            economy.when(TownyEconomyHandler::isActive).thenReturn(true);
            bannerPlacements.when(() -> BannerPlacerRecord.of(town)).thenReturn(new BannerPlacerRecord(town, 1));
            Server server = mock(Server.class);
            when(server.getPluginManager()).thenReturn(pluginManager);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            var manager = new BattleManager(plugin, database, null);
            assertNotNull(manager.getWarStartBlockReason(attacker));
            savedBattles.complete(List.of());
            tasks.remove().run();

            manager.startBattle(town, attacker, defender, mayor, 100, () -> null);
            manager.startBattle(town, attacker, defender, mayor, 100, () -> null);
            manager.startBattle(otherTarget, attacker, outsideNation, mayor, 100, () -> null);
            manager.startBattle(otherTarget, defender, outsideNation, mayor, 100, () -> null);
            while (!tasks.isEmpty()) tasks.remove().run();

            assertEquals(1, battles.constructed().size());
            verify(payer).withdraw(100, "War - WarBannerCost");
            verify(payer, never()).deposit(anyDouble(), anyString());
            verify(pluginManager).callEvent(isA(BattleStartEvent.class));
            assertNotNull(manager.getWarStartBlockReason(attacker));
            assertNotNull(manager.getWarStartBlockReason(defender));
            assertNull(manager.getWarStartBlockReason(outsideNation));

            when(battles.constructed().get(0).isActive()).thenReturn(false);
            assertNull(manager.getWarStartBlockReason(attacker));
            assertNull(manager.getWarStartBlockReason(defender));
        }
    }

    @Test
    void failedBannerWithdrawalCannotStartBattle() {
        Account payer = mock(Account.class);
        when(mayor.getAccount()).thenReturn(payer);
        when(payer.canPayFromHoldings(100)).thenReturn(false, true, true);
        when(payer.getHoldingBalance(false)).thenReturn(100.0, 100.0, 100.0, 0.0);

        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var economy = mockStatic(TownyEconomyHandler.class);
             var battles = mockConstruction(Battle.class)) {
            configureServer(bukkit, api);
            economy.when(TownyEconomyHandler::isActive).thenReturn(true);
            var manager = new BattleManager(plugin, database, null);
            savedBattles.complete(List.of());
            Nation attacker = mock(Nation.class);
            Nation defender = mock(Nation.class);

            manager.startBattle(town, attacker, defender, mayor, 100, () -> null);
            verify(payer, never()).withdraw(anyDouble(), anyString());
            manager.startBattle(town, attacker, defender, mayor, 100, () -> null);
            economy.verify(() -> TownyEconomyHandler.add(payer, 100), never());
            manager.startBattle(town, attacker, defender, mayor, 100, () -> null);

            verify(payer, times(2)).withdraw(100, "War - WarBannerCost");
            economy.verify(() -> TownyEconomyHandler.add(payer, 100));
            verify(payer, never()).deposit(anyDouble(), anyString());
            assertTrue(battles.constructed().isEmpty());
            assertNull(BattleManager.getBattle("Fahd"));
        }
    }

    @Test
    void failedBattleInitializationRefundsBannerFee() {
        Account payer = mock(Account.class);
        when(mayor.getAccount()).thenReturn(payer);
        when(payer.canPayFromHoldings(100)).thenReturn(true);
        when(payer.withdraw(100, "War - WarBannerCost")).thenReturn(true);
        when(payer.deposit(100, "War - WarBannerCost refund")).thenReturn(true);

        try (var bukkit = mockStatic(Bukkit.class);
             var api = mockStatic(TownyAPI.class);
             var economy = mockStatic(TownyEconomyHandler.class);
             var battles = mockConstruction(Battle.class, (battle, context) -> {
                 throw new IllegalStateException("Battle initialization failed");
             })) {
            configureServer(bukkit, api);
            economy.when(TownyEconomyHandler::isActive).thenReturn(true);
            var manager = new BattleManager(plugin, database, null);
            savedBattles.complete(List.of());

            manager.startBattle(town, mock(Nation.class), mock(Nation.class), mayor, 100, () -> null);

            var payment = inOrder(payer);
            payment.verify(payer).withdraw(100, "War - WarBannerCost");
            payment.verify(payer).deposit(100, "War - WarBannerCost refund");
            assertNull(BattleManager.getBattle("Fahd"));
            verify(pluginManager, never()).callEvent(isA(BattleStartEvent.class));
        }
    }

    @ParameterizedTest
    @CsvSource({
        "499.9, 0, 500, false, false, false",
        "500, 0, 500, false, false, true",
        "501, 0, 500, false, false, true",
        "500, 0, 600, false, false, false",
        "0, 500, 500, true, false, true",
        "500, 0, 500, true, false, false",
        "900, 900, 500, false, true, false"
    })
    void choosesWhetherToBackUpAtBattleStart(double nationWeariness, double townWeariness, int threshold,
                                             boolean federation, boolean cityState, boolean skipped) {
        Nation defender = mock(Nation.class);
        setUpHomeBlock();
        try (var bukkit = mockStatic(Bukkit.class); var api = mockStatic(TownyAPI.class);
             var config = mockStatic(BannerWarConfig.class); var civics = mockStatic(CivicsUtil.class);
             var snapshots = mockStatic(WorldEditService.class)) {
            configureServer(bukkit, api);
            config.when(BannerWarConfig::getNoRegenerationWearinessThreshold).thenReturn(threshold);
            civics.when(() -> CivicsUtil.isFederation(defender)).thenReturn(federation);
            civics.when(() -> CivicsUtil.getWearinessAsPercentage(defender)).thenReturn(nationWeariness);
            civics.when(() -> CivicsUtil.getWearinessAsPercentage(town)).thenReturn(townWeariness);
            snapshots.when(() -> WorldEditService.copyTownToDisk(eq(town), anyCollection(), any(UUID.class)))
                .thenReturn(new CompletableFuture<>());

            Battle battle = new Battle(null, defender, town, cityState, mock(BattleManager.class), mayor);

            assertEquals(skipped, battle.isRegenerationSkipped());
            if (skipped) {
                snapshots.verifyNoInteractions();
                assertNull(battle.getStageAdvanceBlockReason());
            } else {
                snapshots.verify(() -> WorldEditService.copyTownToDisk(eq(town), anyCollection(), any(UUID.class)));
                assertNotNull(battle.getStageAdvanceBlockReason());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
        "false, 'Your war weariness places your nation in crisis: Fahd WILL NOT REGENERATE FOLLOWING THIS WAR!'",
        "true, 'Your war weariness places Fahd in crisis: IT WILL NOT REGENERATE FOLLOWING THIS WAR!'"
    })
    void warnsOnlineDefendersAndAlliesAtBattleStart(boolean federation, String warning) {
        Nation attacker = mock(Nation.class);
        Nation defender = mock(Nation.class);
        Nation allyNation = mock(Nation.class);
        when(defender.hasAlly(allyNation)).thenReturn(true);
        Player defenderPlayer = playerIn(defender);
        Player allyPlayer = playerIn(allyNation);
        Player attackerPlayer = playerIn(attacker);
        Player outsider = mock(Player.class);
        setUpHomeBlock();
        when(mayor.getTownOrNull()).thenReturn(town);
        try (var bukkit = mockStatic(Bukkit.class); var api = mockStatic(TownyAPI.class);
             var config = mockStatic(BannerWarConfig.class); var civics = mockStatic(CivicsUtil.class);
             var bannerPlacements = mockStatic(BannerPlacerRecord.class)) {
            configureServer(bukkit, api);
            var server = mock(Server.class);
            when(server.getPluginManager()).thenReturn(pluginManager);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(call -> List.of(defenderPlayer, allyPlayer, attackerPlayer, outsider));
            config.when(BannerWarConfig::getNoRegenerationWearinessThreshold).thenReturn(500);
            civics.when(() -> CivicsUtil.isFederation(defender)).thenReturn(federation);
            civics.when(() -> CivicsUtil.getWearinessAsPercentage(defender)).thenReturn(500d);
            civics.when(() -> CivicsUtil.getWearinessAsPercentage(town)).thenReturn(500d);
            bannerPlacements.when(() -> BannerPlacerRecord.of(town)).thenReturn(new BannerPlacerRecord(town, 1));
            var manager = new BattleManager(plugin, database, null);
            savedBattles.complete(List.of());

            manager.startBattle(town, attacker, defender, mayor);

            var message = ArgumentCaptor.forClass(Component.class);
            verify(defenderPlayer).sendMessage(message.capture());
            verify(allyPlayer).sendMessage(message.getValue());
            Component component = message.getValue();
            assertEquals("[War] " + warning, PlainTextComponentSerializer.plainText().serialize(component));
            assertEquals(TextColor.color(0x792A31), component.children().get(1).color());
            assertEquals(TextColor.color(0xE28413), component.children().get(3).color());
            assertEquals(TextDecoration.State.FALSE, component.decoration(TextDecoration.BOLD));
            verify(attackerPlayer, never()).sendMessage(any(Component.class));
            verify(outsider, never()).sendMessage(any(Component.class));
            verify(database).insertOrUpdate(argThat(BattleRecord::regenerationSkipped));
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void resumesCrisisBattleAndCompletesCooldownWithoutSnapshot(boolean defenseWon) {
        setUpHomeBlock();
        when(town.isRuined()).thenReturn(!defenseWon);
        try (var bukkit = mockStatic(Bukkit.class); var api = mockStatic(TownyAPI.class);
             var config = mockStatic(BannerWarConfig.class); var civics = mockStatic(CivicsUtil.class);
             var snapshots = mockStatic(WorldEditService.class); var ruins = mockStatic(TownRuinUtil.class)) {
            configureServer(bukkit, api);
            var manager = new BattleManager(plugin, database, null);
            var saved = new BattleRecord("Fahd", "_", "_", 0, 0, 0, false, BattleStage.FLAG, worldId,
                List.of(), mayor.getUUID(), null, List.of(), mayor, UUID.randomUUID(), true);
            savedBattles.complete(List.of(saved));
            Battle battle = BattleManager.getBattle("Fahd");
            assertTrue(battle.isRegenerationSkipped());
            assertEquals(saved.snapshotId(), battle.getSnapshotIdForStorage());
            doAnswer(invocation -> {
                if (!defenseWon) ruins.verify(() -> TownRuinUtil.reclaimTown(mayor, town));
                assertTrue(battle.isRestorationComplete());
                return null;
            }).when(pluginManager).callEvent(isA(TownRegenerationSkippedEvent.class));

            battle.advanceStage(defenseWon);
            if (!defenseWon) {
                assertEquals(BattleStage.RUINED, battle.getCurrentStage());
                ruins.verify(() -> TownRuinUtil.putTownIntoRuinedState(town));
                verify(pluginManager, never()).callEvent(isA(TownRegenerationSkippedEvent.class));
                battle.advanceStage(true);
            }
            assertEquals(BattleStage.DORMANT, battle.getCurrentStage());
            assertNull(battle.getStageAdvanceBlockReason());
            battle.advanceStage(true);
            assertEquals(BattleStage.END, battle.getCurrentStage());

            verify(town).save();
            verify(pluginManager).callEvent(isA(BattleEndEvent.class));
            verify(pluginManager).callEvent(isA(TownRegenerationSkippedEvent.class));
            verify(pluginManager, never()).callEvent(isA(TownRegenerationFinishEvent.class));
            snapshots.verifyNoInteractions();
            civics.verifyNoInteractions();
        }
    }

    @Test
    void resumesAnOlderRecordThroughLegacySnapshotValidation() {
        setUpHomeBlock();
        try (var bukkit = mockStatic(Bukkit.class); var api = mockStatic(TownyAPI.class);
             var config = mockStatic(BannerWarConfig.class); var civics = mockStatic(CivicsUtil.class);
             var snapshots = mockStatic(WorldEditService.class)) {
            configureServer(bukkit, api);
            snapshots.when(() -> WorldEditService.prepareExistingSnapshot(eq(town), anyCollection(), any(UUID.class), eq(true)))
                .thenReturn(new CompletableFuture<>());
            var manager = new BattleManager(plugin, database, null);
            savedBattles.complete(List.of(record("Fahd", BattleStage.FLAG)));

            Battle battle = BattleManager.getBattle("Fahd");
            assertFalse(battle.isRegenerationSkipped());
            assertNotNull(battle.getStageAdvanceBlockReason());
            snapshots.verify(() -> WorldEditService.prepareExistingSnapshot(eq(town), anyCollection(), any(UUID.class), eq(true)));
            civics.verifyNoInteractions();
        }
    }

    @Test
    void migrationPreservesOlderRowsAndStoresTheSkipDecision(@TempDir Path data) throws Exception {
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(mayor.getName()).thenReturn("Mayor");
        var original = new DatabaseManager(plugin);
        var oldStorage = new BattleDatabase(logger, original);
        try {
            oldStorage.insertOrUpdate(new BattleRecord("OldTown", "_", "_", 0, 0, 0, false, BattleStage.FLAG,
                worldId, List.of(), mayor.getUUID(), null, List.of(), mayor, null)).join();
            try (var schema = original.getConnection().createStatement()) {
                schema.execute("ALTER TABLE Battle DROP COLUMN RegenerationSkipped");
            }
        } finally {
            oldStorage.shutdown();
            original.shutdown();
        }

        var migrated = new DatabaseManager(plugin);
        var storage = new BattleDatabase(logger, migrated);
        try {
            var snapshotId = UUID.randomUUID();
            storage.insertOrUpdate(new BattleRecord("Fahd", "_", "_", 0, 0, 0, false, BattleStage.RUINED,
                worldId, List.of(), mayor.getUUID(), null, List.of(), mayor, snapshotId, true)).join();
            try (var statement = migrated.getConnection().createStatement();
                 var rows = statement.executeQuery("SELECT RegenerationSkipped, SnapshotId FROM Battle ORDER BY ContestedTown")) {
                assertTrue(rows.next());
                assertTrue(rows.getBoolean("RegenerationSkipped"));
                assertEquals(snapshotId.toString(), rows.getString("SnapshotId"));
                assertTrue(rows.next());
                assertFalse(rows.getBoolean("RegenerationSkipped"));
                assertNull(rows.getString("SnapshotId"));
                assertFalse(rows.next());
            }
        } finally {
            storage.shutdown();
            migrated.shutdown();
        }
    }

    private void setUpHomeBlock() {
        var home = mock(TownBlock.class);
        var coords = new WorldCoord("world", worldId, 0, 0);
        when(home.getWorldCoord()).thenReturn(coords);
        when(towny.getTownBlock(coords)).thenReturn(home);
        when(town.getHomeBlockOrNull()).thenReturn(home);
        when(town.getMayor()).thenReturn(mayor);
        when(towny.getResident(mayor.getUUID())).thenReturn(mayor);
    }

    private Player playerIn(Nation nation) {
        Player player = mock(Player.class);
        Town playerTown = mock(Town.class);
        Resident resident = mock(Resident.class);
        when(towny.getResident(player)).thenReturn(resident);
        when(resident.getTownOrNull()).thenReturn(playerTown);
        when(playerTown.getNationOrNull()).thenReturn(nation);
        return player;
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
