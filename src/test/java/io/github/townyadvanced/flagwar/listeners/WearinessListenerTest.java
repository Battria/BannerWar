package io.github.townyadvanced.flagwar.listeners;

import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.TownyUniverse;
import com.palmergames.bukkit.towny.event.NewDayEvent;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.scheduling.ScheduledTask;
import com.palmergames.bukkit.towny.scheduling.TaskScheduler;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.config.BannerWarConfig;
import io.github.townyadvanced.flagwar.database.BattleDatabase;
import io.github.townyadvanced.flagwar.database.DatabaseManager;
import io.github.townyadvanced.flagwar.objects.BannerPlacerRecord;
import io.github.townyadvanced.flagwar.util.CivicsUtil;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.PluginManager;
import org.flintstqne.adminCore.identity.IdentityApi;
import org.flintstqne.townyCivics.UpkeepAPI.UpkeepAPI;
import org.flintstqne.townyCivics.api.TownyCivicsAPI;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WearinessListenerTest {
    @BeforeAll
    static void initializeTownyTypes() throws ClassNotFoundException {
        try (var settings = mockStatic(TownySettings.class); var bukkit = mockStatic(Bukkit.class)) {
            settings.when(TownySettings::getTownAccountPrefix).thenReturn("town-");
            settings.when(TownySettings::getNationAccountPrefix).thenReturn("nation-");
            var pluginManager = mock(PluginManager.class);
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            Class.forName(Town.class.getName());
            Class.forName(Nation.class.getName());
            Class.forName(FlagWar.class.getName());
        }
    }

    @Test
    void migratesBalancesAndRecoversOncePerOwnerUsingPersistedHistory(@TempDir Path folder) throws Exception {
        var plugin = mock(FlagWar.class);
        var scheduler = mock(TaskScheduler.class);
        when(plugin.getScheduler()).thenReturn(scheduler);
        var config = new YamlConfiguration();
        try (var reader = new InputStreamReader(getClass().getResourceAsStream("/config.yml"), StandardCharsets.UTF_8)) {
            config.load(reader);
        }
        config.set("universe.current_day", 100L);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("WearinessListenerTest"));
        when(plugin.getDataFolder()).thenReturn(folder.toFile());

        Town town = town("WearinessTestTown");
        Town newTown = town("WearinessTestNewTown");
        Town firstMember = town("WearinessTestFirstMember");
        Town latestMember = town("WearinessTestLatestMember");
        Nation nation = mock(Nation.class);
        when(nation.getName()).thenReturn("WearinessTestNation");
        when(nation.getUUID()).thenReturn(UUID.randomUUID());
        when(nation.getTowns()).thenReturn(List.of(firstMember, latestMember));

        var universe = mock(TownyUniverse.class);
        when(universe.getTowns()).thenReturn(List.of(town, newTown, firstMember, latestMember));
        when(universe.getNations()).thenReturn(List.of(nation));

        var upkeep = UpkeepAPI.getInstance();
        upkeep.addUpkeepModifier(town, "War Weariness (16%)", 157.5);
        upkeep.addUpkeepModifier(town, "Trade", 3);
        upkeep.addNationUpkeepModifier(nation, "War Weariness (95%)", 950);

        try (var flagWar = mockStatic(FlagWar.class);
             var towny = mockStatic(TownyUniverse.class);
             var civics = mockStatic(TownyCivicsAPI.class);
             var identity = mockStatic(IdentityApi.class)) {
            flagWar.when(FlagWar::getInstance).thenReturn(plugin);
            towny.when(TownyUniverse::getInstance).thenReturn(universe);
            var civicsApi = mock(TownyCivicsAPI.class);
            civics.when(TownyCivicsAPI::getInstance).thenReturn(civicsApi);
            identity.when(() -> IdentityApi.get()).thenReturn(Optional.empty());

            var manager = new DatabaseManager(plugin);
            var database = new BattleDatabase(plugin.getLogger(), manager);
            try {
                database.loadWearinessHistory().join();
                database.insertOrUpdate(new BannerPlacerRecord(firstMember, 93)).join();
                database.insertOrUpdate(new BannerPlacerRecord(latestMember, 100)).join();
                CivicsUtil.init(database);
                assertEquals(Map.of("War Weariness", 157.5, "Trade", 3.0), upkeep.getUpkeepModifiers(town));
                assertEquals(Map.of("War Weariness", 950.0), upkeep.getNationUpkeepModifiers(nation));
                assertEquals(15.75, CivicsUtil.getWearinessAsPercentage(town));
                assertEquals(95, CivicsUtil.getWearinessAsPercentage(nation));

                // A restart after writing the stable key can encounter old keys awaiting removal.
                upkeep.addUpkeepModifier(town, "War Weariness (16%)", 157.5);
                upkeep.addNationUpkeepModifier(nation, "War Weariness (95%)", 950);
                CivicsUtil.increaseWeariness(newTown, 20);
                CivicsUtil.decreaseWeariness(newTown, 25);
                assertFalse(upkeep.hasModifier(newTown, "War Weariness"));
            } finally {
                database.shutdown();
                manager.shutdown();
            }

            config.set("universe.current_day", 105L);
            var reopenedManager = new DatabaseManager(plugin);
            var reopened = new BattleDatabase(plugin.getLogger(), reopenedManager);
            try {
                reopened.loadWearinessHistory().join();
                CivicsUtil.init(reopened);
                assertEquals(Map.of("War Weariness", 157.5, "Trade", 3.0), upkeep.getUpkeepModifiers(town));
                assertEquals(Map.of("War Weariness", 950.0), upkeep.getNationUpkeepModifiers(nation));
                CivicsUtil.increaseWeariness(newTown, 20);
                var listener = new WearinessListener(plugin, reopened);

                var newDay = mock(NewDayEvent.class);
                when(newDay.isAsynchronous()).thenReturn(true);
                listener.onNewTownyDay(newDay);
                assertEquals(157.5, CivicsUtil.getWeariness(town));
                ArgumentCaptor<Consumer<ScheduledTask>> recovery = ArgumentCaptor.captor();
                verify(scheduler).runGlobal(recovery.capture());
                recovery.getValue().accept(null);
                assertEquals(117.5, CivicsUtil.getWeariness(town));
                assertEquals(160, CivicsUtil.getWeariness(newTown));
                assertEquals(910, CivicsUtil.getWeariness(nation));

                when(newDay.isAsynchronous()).thenReturn(false);
                listener.onNewTownyDay(newDay);
                assertEquals(37.5, CivicsUtil.getWeariness(town));
                assertEquals(80, CivicsUtil.getWeariness(newTown));
                assertEquals(830, CivicsUtil.getWeariness(nation));

                reopened.insertOrUpdate(new BannerPlacerRecord(firstMember, 107)).join();
                reopened.insertOrUpdate(new BannerPlacerRecord(newTown, 107)).join();
                listener.onNewTownyDay(newDay);
                assertEquals(Map.of("Trade", 3.0), upkeep.getUpkeepModifiers(town));
                assertEquals(40, CivicsUtil.getWeariness(newTown));
                assertEquals(790, CivicsUtil.getWeariness(nation));

                assertEquals(10, BannerWarConfig.getDefenseLostAttackerDecrease(true));
                config.set("civics.war_weariness.defense_lost.attacker.autocracy_decrease", 13);
                assertEquals(13, BannerWarConfig.getDefenseLostAttackerDecrease(true));
                assertEquals(0, BannerWarConfig.getDefenseLostAttackerDecrease(false));
            } finally {
                reopened.shutdown();
                reopenedManager.shutdown();
            }
        }
    }

    private static Town town(String name) {
        Town town = mock(Town.class);
        when(town.getName()).thenReturn(name);
        when(town.getUUID()).thenReturn(UUID.randomUUID());
        return town;
    }
}
