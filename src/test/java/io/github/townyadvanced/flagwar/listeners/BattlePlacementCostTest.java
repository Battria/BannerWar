package io.github.townyadvanced.flagwar.listeners;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownyEconomyHandler;
import com.palmergames.bukkit.towny.TownySettings;
import com.palmergames.bukkit.towny.event.PlayerChangePlotEvent;
import com.palmergames.bukkit.towny.event.actions.TownyBuildEvent;
import com.palmergames.bukkit.towny.object.Nation;
import com.palmergames.bukkit.towny.object.PlayerCache.TownBlockStatus;
import com.palmergames.bukkit.towny.object.Resident;
import com.palmergames.bukkit.towny.object.Town;
import com.palmergames.bukkit.towny.object.TownBlock;
import com.palmergames.bukkit.towny.object.TownyWorld;
import com.palmergames.bukkit.towny.object.WorldCoord;
import com.palmergames.bukkit.towny.utils.PlayerCacheUtil;
import io.github.townyadvanced.flagwar.BannerWarAPI;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.managers.BattleManager;
import io.github.townyadvanced.flagwar.objects.Battle;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.flintstqne.townyCivics.api.TownyCivicsAPI;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class BattlePlacementCostTest {
    @Test
    void quotesHotbarAndClaimEntryCostsAndHonorsPlacementCancellation() {
        try (var bukkit = mockStatic(Bukkit.class);
             var settings = mockStatic(TownySettings.class);
             var flagWar = mockStatic(FlagWar.class);
             var economy = mockStatic(TownyEconomyHandler.class);
             var townyApi = mockStatic(TownyAPI.class);
             var civics = mockStatic(TownyCivicsAPI.class);
             var coords = mockStatic(WorldCoord.class);
             var wars = mockStatic(BannerWarAPI.class);
             var cache = mockStatic(PlayerCacheUtil.class)) {
            bukkit.when(() -> Bukkit.getTag("blocks", NamespacedKey.minecraft("banners"), Material.class))
                .thenReturn(new MaterialTag(NamespacedKey.minecraft("banners"), Material.WHITE_BANNER));
            bukkit.when(() -> Bukkit.getTag("blocks", NamespacedKey.minecraft("fences"), Material.class))
                .thenReturn(new MaterialTag(NamespacedKey.minecraft("fences"), Material.OAK_FENCE));
            settings.when(TownySettings::getTownBlockSize).thenReturn(16);
            settings.when(TownySettings::getTownAccountPrefix).thenReturn("town-");
            settings.when(TownySettings::getNationAccountPrefix).thenReturn("nation-");

            var plugin = mock(Plugin.class);
            var config = new YamlConfiguration();
            config.set("timer_blocks.use_default", true);
            config.set("rules.allow_attacks", true);
            config.set("economy.war_flag_cost", 12.375);
            when(plugin.getConfig()).thenReturn(config);
            flagWar.when(FlagWar::getInstance).thenReturn(plugin);
            economy.when(TownyEconomyHandler::isActive).thenReturn(true);
            var scheduler = mock(BukkitScheduler.class);
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            var server = mock(Server.class);
            when(server.isPrimaryThread()).thenReturn(true);
            bukkit.when(Bukkit::getServer).thenReturn(server);
            var tasks = new ArrayDeque<Runnable>();
            doAnswer(call -> {
                tasks.add(call.getArgument(1));
                return null;
            }).when(scheduler).runTask(same(plugin), any(Runnable.class));

            var towny = mock(TownyAPI.class);
            townyApi.when(TownyAPI::getInstance).thenReturn(towny);
            var civicsApi = mock(TownyCivicsAPI.class);
            civics.when(TownyCivicsAPI::getInstance).thenReturn(civicsApi);
            var town = mock(Town.class);
            var home = mock(Town.class);
            var attacker = mock(Nation.class);
            var defender = mock(Nation.class);
            var claim = mock(TownBlock.class);
            var world = mock(TownyWorld.class);
            var coord = mock(WorldCoord.class);
            var resident = mock(Resident.class);
            var player = mock(Player.class);
            var inventory = mock(PlayerInventory.class);
            var playerId = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(playerId);
            when(player.isOnline()).thenReturn(true);
            when(player.getInventory()).thenReturn(inventory);
            when(towny.getResident(playerId)).thenReturn(resident);
            when(resident.getTownOrNull()).thenReturn(home);
            when(home.getNationOrNull()).thenReturn(attacker);
            when(home.getTownBlocks()).thenReturn(List.of(claim));
            when(town.getNationOrNull()).thenReturn(defender);
            when(town.isAllowedToWar()).thenReturn(true);
            when(town.hasHomeBlock()).thenReturn(true);
            when(town.getHomeBlockOrNull()).thenReturn(claim);
            when(attacker.hasEnemy(defender)).thenReturn(true);
            when(claim.getTownOrNull()).thenReturn(town);
            when(claim.getWorld()).thenReturn(world);
            when(claim.getWorldCoord()).thenReturn(coord);
            when(world.isWarAllowed()).thenReturn(true);
            when(coord.getTownBlockOrNull()).thenReturn(claim);
            coords.when(() -> WorldCoord.parseWorldCoord(player)).thenReturn(coord);
            var banner = new ItemStack(Material.WHITE_BANNER);
            when(inventory.getItem(2)).thenReturn(banner);
            var manager = mock(BattleManager.class);
            var listener = new BattleListener(manager);

            var held = new PlayerItemHeldEvent(player, 0, 2);
            listener.onItemHeld(held);
            verify(player).sendActionBar(price("Banner cost: ", "$100"));
            config.set("economy.war_banner_cost", -1);
            listener.onItemHeld(held);
            verify(player, times(2)).sendActionBar(price("Banner cost: ", "$100"));
            config.set("economy.war_banner_cost", 25.5);
            listener.onItemHeld(held);
            verify(player).sendActionBar(price("Banner cost: ", "$25.5"));
            when(attacker.hasEnemy(defender)).thenReturn(false);
            listener.onItemHeld(held);
            when(attacker.hasEnemy(defender)).thenReturn(true);
            when(coord.getTownBlockOrNull()).thenReturn(null);
            listener.onItemHeld(held);
            when(coord.getTownBlockOrNull()).thenReturn(claim);
            economy.when(TownyEconomyHandler::isActive).thenReturn(false);
            listener.onItemHeld(held);
            economy.when(TownyEconomyHandler::isActive).thenReturn(true);
            verify(player, times(3)).sendActionBar(any(Component.class));

            var air = new ItemStack(Material.AIR);
            when(inventory.getHeldItemSlot()).thenReturn(2);
            when(inventory.getItemInMainHand()).thenReturn(air);
            var click = mock(InventoryClickEvent.class);
            when(click.getWhoClicked()).thenReturn(player);
            when(click.getAction()).thenReturn(InventoryAction.PLACE_ALL);
            when(click.getClickedInventory()).thenReturn(inventory);
            when(click.getHotbarButton()).thenReturn(-1);
            when(click.getSlot()).thenReturn(3);
            listener.onInventoryClick(click);
            verify(player, times(3)).sendActionBar(any(Component.class));
            assertTrue(tasks.isEmpty());

            when(click.getSlot()).thenReturn(2);
            listener.onInventoryClick(click);
            verify(player, times(3)).sendActionBar(any(Component.class));
            when(inventory.getItemInMainHand()).thenReturn(banner);
            tasks.remove().run();
            verify(player, times(2)).sendActionBar(price("Banner cost: ", "$25.5"));

            when(click.getAction()).thenReturn(InventoryAction.MOVE_TO_OTHER_INVENTORY);
            when(click.getSlot()).thenReturn(9);
            listener.onInventoryClick(click);
            tasks.remove().run();
            verify(player, times(2)).sendActionBar(price("Banner cost: ", "$25.5"));

            when(inventory.getItemInMainHand()).thenReturn(air);
            listener.onInventoryClick(click);
            when(inventory.getItemInMainHand()).thenReturn(banner);
            tasks.remove().run();
            verify(player, times(3)).sendActionBar(price("Banner cost: ", "$25.5"));

            var drag = mock(InventoryDragEvent.class);
            var view = mock(InventoryView.class);
            when(drag.getWhoClicked()).thenReturn(player);
            when(drag.getView()).thenReturn(view);
            when(drag.getRawSlots()).thenReturn(Set.of(38));
            when(view.getInventory(38)).thenReturn(inventory);
            when(view.convertSlot(38)).thenReturn(2);
            when(inventory.getItemInMainHand()).thenReturn(air);
            listener.onInventoryDrag(drag);
            when(inventory.getItemInMainHand()).thenReturn(banner);
            tasks.remove().run();
            verify(player, times(4)).sendActionBar(price("Banner cost: ", "$25.5"));

            var move = mock(PlayerMoveEvent.class);
            var changePlot = new PlayerChangePlotEvent(player, coord, coord, move);
            var battle = mock(Battle.class);
            wars.when(() -> BannerWarAPI.getBattleAt(claim)).thenReturn(battle);
            cache.when(() -> PlayerCacheUtil.fetchTownBlockStatus(player, coord)).thenReturn(TownBlockStatus.ENEMY);
            when(inventory.getItemInMainHand()).thenReturn(new ItemStack(Material.OAK_FENCE));
            listener.onClaimEntry(changePlot);
            tasks.remove().run();
            verify(player, never()).sendActionBar(price("Flag cost: ", "$12.38"));
            when(battle.isFlagging()).thenReturn(true);
            listener.onClaimEntry(changePlot);
            tasks.remove().run();
            verify(player).sendActionBar(price("Flag cost: ", "$12.38"));
            when(move.isCancelled()).thenReturn(true);
            listener.onClaimEntry(changePlot);
            tasks.remove().run();
            verify(player).sendActionBar(price("Flag cost: ", "$12.38"));

            config.set("economy.war_banner_cost", 0);
            wars.when(() -> BannerWarAPI.getBattleAt(claim)).thenReturn(null);
            var block = mock(Block.class);
            when(block.getLocation()).thenReturn(new Location(null, 1, 64, 1));
            when(block.getType()).thenReturn(Material.WHITE_BANNER);
            coords.when(() -> WorldCoord.parseWorldCoord(block)).thenReturn(coord);
            var build = mock(TownyBuildEvent.class);
            when(build.getPlayer()).thenReturn(player);
            when(build.getTownBlock()).thenReturn(claim);
            when(build.getMaterial()).thenReturn(Material.WHITE_BANNER);
            when(build.getBlock()).thenReturn(block);
            var place = mock(BlockPlaceEvent.class);
            when(place.getPlayer()).thenReturn(player);
            when(place.getBlockPlaced()).thenReturn(block);
            when(place.canBuild()).thenReturn(true);
            listener.onBannerBlockPlace(build);
            listener.onConfirmedBannerPlace(place);
            when(place.isCancelled()).thenReturn(true);
            while (!tasks.isEmpty()) tasks.remove().run();
            verify(manager, never()).startBattle(any(), any(), any(), any(), anyDouble(), any());

            when(place.isCancelled()).thenReturn(false);
            listener.onBannerBlockPlace(build);
            listener.onConfirmedBannerPlace(place);
            while (!tasks.isEmpty()) tasks.remove().run();
            verify(manager).startBattle(same(town), same(attacker), same(defender), same(resident), eq(0.0), any());
        }
    }

    private static Component price(String label, String amount) {
        return Component.text(label, TextColor.color(0xE2E2E2)).append(Component.text(amount, TextColor.color(0xE28413)));
    }

    private record MaterialTag(NamespacedKey key, Material material) implements Tag<Material> {
        @Override public NamespacedKey getKey() { return key; }
        @Override public boolean isTagged(Material value) { return value == material; }
        @Override public Set<Material> getValues() { return Set.of(material); }
    }
}
