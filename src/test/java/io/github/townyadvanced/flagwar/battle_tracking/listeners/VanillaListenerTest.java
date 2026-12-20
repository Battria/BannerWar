package io.github.townyadvanced.flagwar.battle_tracking.listeners;

import io.github.townyadvanced.flagwar.battle_tracking.TrackedBattle;
import io.github.townyadvanced.flagwar.battle_tracking.TrackedBattleManager;
import io.github.townyadvanced.flagwar.battle_tracking.model.occurrences.KillOccurrence;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class VanillaListenerTest {
    private final TrackedBattleManager manager = mock(TrackedBattleManager.class);
    private final TrackedBattle battle = mock(TrackedBattle.class);
    private final Player victim = mock(Player.class);
    private final PlayerDeathEvent death = mock(PlayerDeathEvent.class);
    private final Location location = new Location(null, 10, 64, 20);
    private final VanillaListener listener = new VanillaListener(manager);

    @BeforeEach
    void setUp() {
        when(manager.getBattleAt(location)).thenReturn(battle);
        when(victim.getLocation()).thenReturn(location);
        when(victim.getName()).thenReturn("Victim");
        when(victim.getUniqueId()).thenReturn(UUID.randomUUID());
        when(death.getPlayer()).thenReturn(victim);
    }

    @Test
    void recordsEnvironmentalDeathWithoutAWeapon() {
        var damage = mock(EntityDamageEvent.class);
        when(damage.getCause()).thenReturn(DamageCause.LAVA);
        when(victim.getLastDamageCause()).thenReturn(damage);

        listener.onKilling(death);

        verify(battle).addKillOccurrence(null, victim, null, DamageCause.LAVA);
        verify(manager, never()).recordMapKill(any(), any(), anyString(), anyString());
        var occurrence = KillOccurrence.from(null, victim, null, DamageCause.LAVA);
        assertEquals("LAVA", occurrence.killer());
        assertEquals(Material.AIR, occurrence.weapon());
        assertEquals(occurrence, KillOccurrence.from(occurrence.toJSON()));
    }

    @Test
    void recordsDeathWhenDamageCauseIsUnavailable() {
        listener.onKilling(death);

        verify(battle).addKillOccurrence(null, victim, null, null);
        var occurrence = KillOccurrence.from(null, victim, null, null);
        assertEquals("UNKNOWN", occurrence.killer());
        assertEquals(Material.AIR, occurrence.weapon());
    }

    @Test
    void usesMobThatLandedTheFatalHit() {
        var zombie = mock(Zombie.class);
        var damage = mock(EntityDamageByEntityEvent.class);
        when(damage.getDamager()).thenReturn(zombie);
        when(damage.getCause()).thenReturn(DamageCause.ENTITY_ATTACK);
        when(victim.getLastDamageCause()).thenReturn(damage);
        when(victim.getKiller()).thenReturn(mock(Player.class));

        listener.onKilling(death);

        verify(battle).addKillOccurrence(zombie, victim, null, DamageCause.ENTITY_ATTACK);
        verify(manager, never()).recordMapKill(any(), any(), anyString(), anyString());
    }

    @Test
    void keepsPlayerCreditForAFallWithoutRecordingTheHeldItem() {
        var damage = mock(EntityDamageEvent.class);
        when(damage.getCause()).thenReturn(DamageCause.FALL);
        when(victim.getLastDamageCause()).thenReturn(damage);
        Player killer = playerAttacker();
        when(victim.getKiller()).thenReturn(killer);

        listener.onKilling(death);

        verify(battle).addKillOccurrence(killer, victim, null, DamageCause.FALL);
        verify(manager).recordMapKill(battle, location, "Victim", "Attacker");
    }

    @Test
    void usesCrossbowFromTheFatalProjectile() {
        Player shooter = playerAttacker();
        var arrow = mock(AbstractArrow.class);
        var damage = mock(EntityDamageByEntityEvent.class);
        when(arrow.getShooter()).thenReturn(shooter);
        when(arrow.isShotFromCrossbow()).thenReturn(true);
        when(damage.getDamager()).thenReturn(arrow);
        when(damage.getCause()).thenReturn(DamageCause.PROJECTILE);
        when(victim.getLastDamageCause()).thenReturn(damage);

        listener.onKilling(death);

        verify(battle).addKillOccurrence(eq(shooter), eq(victim),
            argThat(weapon -> weapon != null && weapon.getType() == Material.CROSSBOW), eq(DamageCause.PROJECTILE));
        verify(manager).recordMapKill(battle, location, "Victim", "Attacker");
    }

    private Player playerAttacker() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("Attacker");
        return player;
    }
}
