package io.github.townyadvanced.flagwar.battle_tracking.listeners;

import io.github.townyadvanced.flagwar.battle_tracking.TrackedBattleManager;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.ThrowableProjectile;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/** Listens for events that occur in Vanilla Minecraft (killing, damaging, consuming items, throwing potions). */
public class VanillaListener implements Listener {

    private final TrackedBattleManager TRACKED_BATTLE_MANAGER;

    public VanillaListener(TrackedBattleManager trackedBattleManager) {
        this.TRACKED_BATTLE_MANAGER = trackedBattleManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        TRACKED_BATTLE_MANAGER.rememberProfileSkinOnQuit(event.getPlayer());
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        Location loc = e.getDamager().getLocation();

        var battle = TRACKED_BATTLE_MANAGER.getBattleAt(loc);
        if (battle != null)
            battle.addDamageOccurrence(e.getDamager(), e.getEntity(), e.getFinalDamage());
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKilling(PlayerDeathEvent e) {
        Player deadPlayer = e.getPlayer();
        Location loc = deadPlayer.getLocation();
        var battle = TRACKED_BATTLE_MANAGER.getBattleAt(loc);
        if (battle == null) return;

        EntityDamageEvent finalDamage = deadPlayer.getLastDamageCause();
        var cause = finalDamage == null ? null : finalDamage.getCause();
        Entity damager = finalDamage instanceof EntityDamageByEntityEvent hit ? hit.getDamager() : null;
        // Keep Bukkit's credit for indirect kills such as knocking a player off a ledge.
        Entity killer = deadPlayer.getKiller();
        if (damager instanceof Projectile projectile) {
            killer = projectile.getShooter() instanceof Entity shooter ? shooter : null;
        } else if (damager instanceof LivingEntity) {
            killer = damager;
        }

        if (killer instanceof Player p && !p.getUniqueId().equals(deadPlayer.getUniqueId()))
            TRACKED_BATTLE_MANAGER.recordMapKill(battle, loc, deadPlayer.getName(), p.getName());
        battle.addKillOccurrence(killer, deadPlayer, findWeapon(damager, cause), cause);
    }

    private ItemStack findWeapon(Entity damager, EntityDamageEvent.DamageCause cause) {
        if (damager instanceof Trident) return new ItemStack(Material.TRIDENT);
        if (damager instanceof AbstractArrow arrow) {
            if (arrow.isShotFromCrossbow()) return new ItemStack(Material.CROSSBOW);
            if (arrow.getShooter() instanceof LivingEntity) return new ItemStack(Material.BOW);
            return arrow.getItemStack();
        }
        if (damager instanceof ThrowableProjectile projectile) return projectile.getItem();
        if (damager instanceof LivingEntity attacker && (cause == EntityDamageEvent.DamageCause.ENTITY_ATTACK
            || cause == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)) {
            var equipment = attacker.getEquipment();
            return equipment == null ? null : equipment.getItemInMainHand();
        }
        return null;
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = false)
    public void onPlayerConsume(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        ItemStack item = e.getItem();

        var battle = TRACKED_BATTLE_MANAGER.getBattleAt(p.getLocation());
        if (battle != null)
            battle.onConsume(p, item);
    }

    @EventHandler (priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSplash(ProjectileHitEvent e) {
        Projectile projectile = e.getEntity();
        Player player = projectile.getShooter() instanceof Player p ? p : null;

        if (player != null && projectile instanceof ThrownPotion thrownPotion) {
            var battle = TRACKED_BATTLE_MANAGER.getBattleAt(projectile.getLocation());
            if (battle != null)
                battle.onPotionThrow(player, thrownPotion);
        }
    }
}
