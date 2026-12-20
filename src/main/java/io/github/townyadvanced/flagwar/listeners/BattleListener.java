package io.github.townyadvanced.flagwar.listeners;

import com.palmergames.bukkit.towny.TownyAPI;
import com.palmergames.bukkit.towny.TownyEconomyHandler;
import com.palmergames.bukkit.towny.event.DeleteNationEvent;
import com.palmergames.bukkit.towny.event.DeleteTownEvent;
import com.palmergames.bukkit.towny.event.PlayerChangePlotEvent;
import com.palmergames.bukkit.towny.event.TownPreClaimEvent;
import com.palmergames.bukkit.towny.event.actions.TownyBuildEvent;
import com.palmergames.bukkit.towny.object.*;
import io.github.townyadvanced.flagwar.BannerWarAPI;
import io.github.townyadvanced.flagwar.FlagWar;
import io.github.townyadvanced.flagwar.config.BannerWarConfig;
import io.github.townyadvanced.flagwar.managers.BattleManager;
import io.github.townyadvanced.flagwar.objects.CellUnderAttack;
import io.github.townyadvanced.flagwar.util.Broadcasts;
import io.github.townyadvanced.flagwar.config.FlagWarConfig;
import io.github.townyadvanced.flagwar.events.*;
import io.github.townyadvanced.flagwar.objects.Battle;
import io.github.townyadvanced.flagwar.objects.BattleStage;
import io.github.townyadvanced.flagwar.util.BattleUtil;
import io.github.townyadvanced.flagwar.util.FormatUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.flintstqne.townyCivics.api.TownyCivicsAPI;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class BattleListener implements Listener {

    /** Holds the {@link BattleManager} instance. */
    private final BattleManager BATTLE_MANAGER;

    /** The error message for a minimum number of players. */
    private static final String PLAYERS_ONLINE_ERROR =
        "There must be a minimum of %s online in %s for a battle to occur!";

    private static final TextColor BASE_TEXT = TextColor.color(0xE2E2E2);
    private static final TextColor CHARGE = TextColor.color(0xE28413);
    private final Map<PlacementKey, BannerPlacement> approvedBanners = new HashMap<>();

    private record PlacementKey(UUID playerId, Location location) {}

    private record BannerPlacement(TownyBuildEvent event, Town town, Nation attacker, Nation defender,
                                   Resident resident, double cost) {}

    public BattleListener(final BattleManager manager) {
        this.BATTLE_MANAGER = manager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onItemHeld(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        showPlacementCost(player, WorldCoord.parseWorldCoord(player), player.getInventory().getItem(event.getNewSlot()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player) || event.getAction() == InventoryAction.NOTHING) return;

        int heldSlot = player.getInventory().getHeldItemSlot();
        if (event.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
            || event.getHotbarButton() == heldSlot
            || (event.getClickedInventory() instanceof PlayerInventory && event.getSlot() == heldSlot)) {
            previewAfterInventoryMove(player, heldSlot);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        int heldSlot = player.getInventory().getHeldItemSlot();
        var view = event.getView();
        if (event.getRawSlots().stream().anyMatch(slot ->
            view.getInventory(slot) instanceof PlayerInventory && view.convertSlot(slot) == heldSlot)) {
            previewAfterInventoryMove(player, heldSlot);
        }
    }

    private void previewAfterInventoryMove(Player player, int heldSlot) {
        PlayerInventory inventory = player.getInventory();
        ItemStack previous = inventory.getItemInMainHand();
        Material previousType = previous.getType();
        int previousAmount = previous.getAmount();

        // Inventory events run before Minecraft applies the transfer, including the shift-click destination.
        Bukkit.getScheduler().runTask(FlagWar.getInstance(), () -> {
            if (!player.isOnline() || inventory.getHeldItemSlot() != heldSlot) return;

            ItemStack current = inventory.getItemInMainHand();
            if (current.getType() != previousType || current.getAmount() > previousAmount) {
                showPlacementCost(player, WorldCoord.parseWorldCoord(player), current);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClaimEntry(PlayerChangePlotEvent event) {
        WorldCoord destination = event.getTo();
        if (destination.getTownBlockOrNull() == null) return;

        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(FlagWar.getInstance(), () -> {
            if ((event.getMoveEvent() == null || !event.getMoveEvent().isCancelled())
                && player.isOnline() && destination.equals(WorldCoord.parseWorldCoord(player))) {
                showPlacementCost(player, destination, player.getInventory().getItemInMainHand());
            }
        });
    }

    private void showPlacementCost(Player player, WorldCoord coord, ItemStack item) {
        if (item == null || !TownyEconomyHandler.isActive()) return;

        boolean banner = Tag.BANNERS.isTagged(item.getType());
        if (!banner && !Tag.FENCES.isTagged(item.getType())) return;

        TownBlock claim = coord.getTownBlockOrNull();
        Town town = claim == null ? null : claim.getTownOrNull();
        if (town == null) return;

        Resident resident = TownyAPI.getInstance().getResident(player.getUniqueId());
        if (banner) {
            Town home = resident == null ? null : resident.getTownOrNull();
            Nation attacker = home == null ? null : home.getNationOrNull();
            Nation defender = town.getNationOrNull();
            if (attacker != null && defender != null && !BannerWarAPI.isAssociatedWithNation(resident, defender)
                && BATTLE_MANAGER.getWarStartBlockReason(attacker) == null
                && getBannerBlockReason(claim, town, home, attacker, defender) == null) {
                sendPlacementCost(player, "Banner cost: ", FlagWarConfig.getCostToPlaceWarBanner());
            }
        } else if (FlagWarBlockListener.canPreviewFlag(player, claim, town, resident)) {
            sendPlacementCost(player, "Flag cost: ", FlagWarConfig.getCostToPlaceWarFlag());
        }
    }

    private static void sendPlacementCost(Player player, String label, double cost) {
        if (!Double.isFinite(cost)) return;
        player.sendActionBar(Component.text(label, BASE_TEXT)
            .append(Component.text(FormatUtil.formatPlacementCost(Math.max(0, cost)), CHARGE)));
    }

    @EventHandler (priority = EventPriority.HIGH)
    public void onBannerBlockPlace(TownyBuildEvent event) {
        if (!Tag.BANNERS.isTagged(event.getMaterial())) return;

        TownBlock townBlock = event.getTownBlock();
        Town town = townBlock == null ? null : townBlock.getTownOrNull();
        if (town == null) return;

        Resident resident = TownyAPI.getInstance().getResident(event.getPlayer().getUniqueId());
        Town home = resident == null ? null : resident.getTownOrNull();
        Nation attacker = home == null ? null : home.getNationOrNull();
        Nation defender = town.getNationOrNull();
        if (attacker == null || BannerWarAPI.isAssociatedWithNation(resident, defender)) return;

        String blocked = getBannerBlockReason(townBlock, town, home, attacker, defender);
        if (blocked != null) {
            Broadcasts.sendErrorMessage(event.getPlayer(), blocked);
            return;
        }

        blocked = BATTLE_MANAGER.getWarStartBlockReason(attacker);
        if (blocked != null) {
            event.setCancelled(true);
            Broadcasts.sendErrorMessage(event.getPlayer(), blocked);
            return;
        }

        double cost = TownyEconomyHandler.isActive()
            ? FormatUtil.roundMoney(BigDecimal.valueOf(FlagWarConfig.getCostToPlaceWarBanner())).doubleValue() : 0;
        if (cost > 0 && !resident.getAccount().canPayFromHoldings(cost)) {
            event.setCancelled(true);
            event.setCancelMessage("You do not have enough money to place a war banner.");
            return;
        }

        var key = new PlacementKey(event.getPlayer().getUniqueId(), event.getBlock().getLocation());
        var approval = new BannerPlacement(event, town, attacker, defender, resident, cost);
        approvedBanners.put(key, approval);
        Bukkit.getScheduler().runTask(FlagWar.getInstance(), () -> approvedBanners.remove(key, approval));
        event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConfirmedBannerPlace(BlockPlaceEvent event) {
        if (approvedBanners.isEmpty()) return;
        var key = new PlacementKey(event.getPlayer().getUniqueId(), event.getBlockPlaced().getLocation());
        BannerPlacement approval = approvedBanners.remove(key);
        if (approval == null || !Tag.BANNERS.isTagged(event.getBlockPlaced().getType())) return;

        // Towny's build check runs inside the Bukkit placement event. Wait for Bukkit to finish dispatching it.
        Bukkit.getScheduler().runTask(FlagWar.getInstance(), () -> {
            if (event.isCancelled() || !event.canBuild() || approval.event().isCancelled()) return;

            WorldCoord coord = WorldCoord.parseWorldCoord(event.getBlockPlaced());
            BATTLE_MANAGER.startBattle(approval.town(), approval.attacker(), approval.defender(), approval.resident(),
                approval.cost(), () -> recheckBannerPlacement(approval, coord));
        });
    }

    private String recheckBannerPlacement(BannerPlacement approval, WorldCoord coord) {
        TownBlock claim = coord.getTownBlockOrNull();
        Town home = approval.resident().getTownOrNull();
        if (claim == null || claim.getTownOrNull() != approval.town() || home == null
            || home.getNationOrNull() != approval.attacker() || approval.town().getNationOrNull() != approval.defender()
            || BannerWarAPI.isAssociatedWithNation(approval.resident(), approval.defender())) {
            return "The claim or nation membership changed before the battle could start.";
        }
        return getBannerBlockReason(claim, approval.town(), home, approval.attacker(), approval.defender());
    }

    private static String getBannerBlockReason(TownBlock townBlock, Town town, Town attackingTown,
                                               Nation attacker, Nation defender) {
        if (!townBlock.getWorld().isWarAllowed()) {
            return "The world is not allowed to war!";
        }

        if (!town.isAllowedToWar()) {
            return "The town is not allowed to war!";
        }

        if (!FlagWarConfig.isAllowingAttacks()) {
            return "This server is not configured to allow attacks!";
        }

        if (attackingTown.getTownBlocks().isEmpty()) {
            return "You cannot attack another nation if your town has 0 claims!";
        }

        Battle battle = BannerWarAPI.getBattleAt(townBlock);
        if (defender == null && battle == null) {
            return "This town is not part of a nation!";
        }

        if (!town.hasHomeBlock() || town.getHomeBlockOrNull() == null) {
            return "A town with no home block is a town not worth attacking!";
        }

        if (defender != null && TownyCivicsAPI.getInstance().isNationNeutral(defender)) {
            return "You cannot attack a peaceful nation!";
        }

        if (attacker.isNeutral()) {
            return "You cannot attack as a peaceful nation!";
        }

        if (battle != null) {
            if (battle.getCurrentStage() == BattleStage.DORMANT) {
                return "This town has recently been in a battle! You can attack it again in "
                    + FormatUtil.getFormattedTime(battle.getTimeRemainingForCurrentStage()) + ".";
            }
            return "This town is already under a battle!";
        }

        if (!attacker.hasEnemy(defender)) {
            return "You are not enemies with this nation!";
        }

        long onlineResidents = town.getResidents().stream().filter(Resident::isOnline).count();
        int minOnInTown = FlagWarConfig.getMinPlayersOnlineInTownForWar();
        if (onlineResidents < minOnInTown) {
            return String.format(PLAYERS_ONLINE_ERROR, FormatUtil.tryGetPlural("player", minOnInTown), town.getName());
        }

        int minOnInNation = FlagWarConfig.getMinPlayersOnlineInNationForWar();
        if (onlineResidents < minOnInNation) {
            return String.format(PLAYERS_ONLINE_ERROR, FormatUtil.tryGetPlural("player", minOnInNation), defender.getName());
        }

        int minOnInAttackerNation = FlagWarConfig.getMinAttackingPlayersOnlineInNationForWar();
        if (onlineResidents < minOnInAttackerNation) {
            return String.format(PLAYERS_ONLINE_ERROR, FormatUtil.tryGetPlural("player", minOnInAttackerNation), attacker);
        }

        int minOnInAttackerTown = FlagWarConfig.getMinAttackingPlayersOnlineInTownForWar();
        if (onlineResidents < minOnInAttackerTown) {
            return String.format(PLAYERS_ONLINE_ERROR, FormatUtil.tryGetPlural("player", minOnInAttackerTown), attackingTown.getName());
        }

        return null;
    }

    @EventHandler
    public void onBattleStart(BattleStartEvent event) {
        Battle battle = event.getBattle();
        Town contestedTown = battle.getContestedTown();
        Nation defender = battle.getDefender();
        Nation attacker = battle.getAttacker();

        Broadcasts.broadcastMessage( attacker.getName() + " has initiated a battle on " + defender.getName() + " at " + contestedTown.getName() + "!");
        Broadcasts.broadcastMessage( "The battle will last " + FormatUtil.getFormattedTime(BattleUtil.getActivePeriod(battle)) + "!");
    }

    @EventHandler
    public void onBattleEnd(BattleEndEvent event) {
        Battle battle = event.getBattle();
        String def = battle.getDefender().getName();
        String att = battle.getAttacker().getName();
        String twn = battle.getContestedTown().getName();

        String message;
        if (event.isDefenseWon()) {
            message = def + " has successfully defended " + twn + " from " + att + ". The defender is victorious!";
        } else if (battle.isCityState()) {
            message = att + " has defeated the city-state of " + twn + "!";
        } else {
            message = att + " has defeated " + def + " in battle, and reduced " + twn + " to ruins! The attacker is victorious!";
        }

        Broadcasts.broadcastMessage(message);
    }

    @EventHandler
    public void onFlaggable(BattleFlaggableEvent event) {
        Battle battle = event.getBattle();
        Broadcasts.broadcastMessage(
            "The battle at " + battle.getContestedTown().getName()
                + " has begun its " + ChatColor.AQUA + "FLAG" + ChatColor.RESET + " state. Flags may now be placed!");
    }

     @EventHandler
     public void onPrematureEnd(BattlePrematureEndEvent event) {
        Battle battle = event.getBattle();
         Broadcasts.broadcastMessage("The battle at " + battle.getContestedTown().getName()
             + " has prematurely ended!");
     }

    @EventHandler
    public void onTownDisband(DeleteTownEvent e) {
        BATTLE_MANAGER.onTownDeleted(e.getTownName());
    }

    @EventHandler
    public void onNationDisband(DeleteNationEvent e) {
        for (var b : BattleManager.getActiveBattles()) {
            if (b.isInactive()) continue;
            if (b.getAttacker().getName().equals(e.getNationName())) b.prematurelyEndBattle();
            if (b.getDefender().getName().equals(e.getNationName())) b.prematurelyEndBattle();
        }
    }

    @EventHandler
    public void onTownBlockClaim(TownPreClaimEvent e) {
        if (BannerWarAPI.isInBattle(e.getTown()) && BannerWarAPI.isNotDormant(e.getTown())) {
            e.setCancelled(true);
            e.setCancelMessage(Broadcasts.prepareErrorMessage("You cannot claim town blocks while under battle!"));
        }
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlagStart(CellAttackEvent e) {

        var c = e.getData();
        String flagOwner = c.getNameOfFlagOwner();
        Block fbb = c.getFlagBaseBlock();

        BATTLE_MANAGER.registerAttackStarted(flagOwner, fbb);

    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlagAttackWon(CellWonEvent e) {
        var c = e.getCellUnderAttack();

        if (BATTLE_MANAGER.registerAttackWon(c)) {
            e.setCancelled(true);
        }
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlagAttackLost(CellDefendedEvent e) {
        var c = e.getCell();
        BATTLE_MANAGER.registerAttackLost(c);
    }

    @EventHandler (priority = EventPriority.MONITOR)
    public void onAddFlagLife(PlayerInteractEvent e) {

        Block b = e.getClickedBlock();
        Resident adder = TownyAPI.getInstance().getResident(e.getPlayer());

        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getHand() == EquipmentSlot.HAND && b != null) {

            TownBlock tb = TownyAPI.getInstance().getTownBlock(b.getLocation());
            Battle battle = BannerWarAPI.getBattleAt(tb);

            if (adder != null && tb != null && battle != null) {
                CellUnderAttack cell = battle.getCellUnderAttack(tb.getX(), tb.getZ());

                if (cell != null) {
                    Resident placer = TownyAPI.getInstance().getResident(cell.getNameOfFlagOwner());

                    if ((adder.isAlliedWith(placer) ||
                        adder.getTownOrNull().getNationOrNull().equals(placer.getTownOrNull().getNationOrNull()))) {

                        ItemStack held = e.getPlayer().getInventory().getItemInMainHand();

                        Material required = BannerWarConfig.getFlagLifePaymentItem();

                        // how much the next life costs, hence + 1.
                        int price = BannerWarConfig.getFlagLifePrice(cell.getLifeAdditions() + 1);

                        if (held.getType() == required && held.getAmount() >= price && cell.tryAddLife(e.getPlayer())) {

                            held.setAmount(held.getAmount() - price);
                            e.getPlayer().getInventory().setItemInMainHand(held);
                        }
                    }
                }
            }
        }
    }
}
