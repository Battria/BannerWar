package io.github.townyadvanced.flagwar.battle_tracking.listeners;

import io.github.townyadvanced.flagwar.battle_tracking.TrackedBattle;
import io.github.townyadvanced.flagwar.battle_tracking.TrackedBattleManager;
import io.github.townyadvanced.flagwar.battle_tracking.model.enums.FlagStatus;
import io.github.townyadvanced.flagwar.battle_tracking.model.enums.BattleStatus;
import io.github.townyadvanced.flagwar.battle_tracking.model.occurrences.FlagOccurrence;
import io.github.townyadvanced.flagwar.events.*;
import io.github.townyadvanced.flagwar.objects.Cell;
import io.github.townyadvanced.flagwar.objects.CellUnderAttack;
import org.apache.logging.log4j.util.Strings;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.HashMap;
import java.util.Map;

/** Listens for FlagWar and BannerWar related events, in order to know when to stop tracking battles or track flags. */
public class FlagWarListener implements Listener {

     private final Map<Location, FlagOccurrence> FLAG_OCCURRENCES = new HashMap<>();
     private final TrackedBattleManager TRACKED_BATTLE_MANAGER;

     public FlagWarListener(TrackedBattleManager trackedBattleManager) {
         this.TRACKED_BATTLE_MANAGER = trackedBattleManager;
     }

    @EventHandler (priority = EventPriority.MONITOR)
    public void onBattleStart(BattleStartEvent e) {
        TRACKED_BATTLE_MANAGER.trackBattle(e.getBattle());
    }

    @EventHandler (priority = EventPriority.MONITOR)
    public void onBattleEnd(BattleEndEvent e) {
        TRACKED_BATTLE_MANAGER.finalizeBattle(e.getBattle(),
            e.isDefenseWon() ? BattleStatus.DEFENDER_VICTORY : BattleStatus.ATTACKER_VICTORY);
    }

    @EventHandler (priority = EventPriority.MONITOR)
    public void onBattlePrematureEnd(BattlePrematureEndEvent e) {
        TRACKED_BATTLE_MANAGER.finalizeBattle(e.getBattle(), BattleStatus.PREMATURELY_ENDED);
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFlagPlace(CellAttackEvent e) {
        Location location = e.getFlagBlock().getLocation();
        if (TRACKED_BATTLE_MANAGER.getBattleAt(location) != null) {
            FLAG_OCCURRENCES.put(location, FlagOccurrence.create(e.getPlayer().getName()));
        }
    }

    @EventHandler (priority = EventPriority.MONITOR)
    public void onFlagWon(CellWonEvent e) {
        var cell = e.getCellUnderAttack();
        if (e.isCancelled()) {
            FLAG_OCCURRENCES.remove(cell.getFlagBaseBlock().getLocation());
            return;
        }
        recordFlagSuccess(cell);
    }

    public void recordFlagSuccess(CellUnderAttack cell) {
        Location location = cell.getFlagBaseBlock().getLocation();
        FlagOccurrence pending = FLAG_OCCURRENCES.remove(location);
        TrackedBattle battle = TRACKED_BATTLE_MANAGER.getBattleAt(location);
        if (battle != null) {
            // A flag can finish after the tracker reloads mid-attack.
            if (pending == null) pending = FlagOccurrence.create(cell.getNameOfFlagOwner());
            battle.flagSuccessEvent(pending.completed(FlagStatus.FLAG_SUCCESS, Strings.EMPTY));
        }
    }


    @EventHandler (priority = EventPriority.MONITOR)
    public void onFlagDefend(CellDefendedEvent e) {
        Player player = e.getPlayer();
        Cell cell = e.getCell();
        Location location = cell.getAttackData().getFlagBaseBlock().getLocation();
        FlagOccurrence pending = FLAG_OCCURRENCES.remove(location);
        TrackedBattle battle = TRACKED_BATTLE_MANAGER.getBattleAt(location);
        if (battle != null && pending != null) {
            battle.flagBreakEvent(pending.completed(FlagStatus.FLAG_DEFENDED, player.getName()));
        }

    }

    @EventHandler (priority = EventPriority.MONITOR)
    public void onFlagCancel(CellAttackCanceledEvent e) {
        Location location = e.getCell().getFlagBaseBlock().getLocation();
        FlagOccurrence pending = FLAG_OCCURRENCES.remove(location);
        TrackedBattle battle = TRACKED_BATTLE_MANAGER.getBattleAt(location);
        if (battle != null && pending != null) {
            battle.flagCancelEvent(pending.completed(FlagStatus.ATTACK_CANCELLED, Strings.EMPTY));
        }

    }

}
