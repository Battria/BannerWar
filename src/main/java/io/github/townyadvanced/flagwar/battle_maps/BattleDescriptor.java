package io.github.townyadvanced.flagwar.battle_maps;

import io.github.townyadvanced.flagwar.battle_tracking.model.enums.Affiliation;
import io.github.townyadvanced.flagwar.battle_tracking.model.results.PlayerSnapshot;

import java.util.Collection;
import java.util.Objects;

/** Classification used by the battle stats heading and the replay watermark. */
public final class BattleDescriptor {
    private BattleDescriptor() {}

    public static String describe(Collection<PlayerSnapshot> players) {
        int attackers = 0;
        int defenders = 0;
        int attackerDeaths = 0;
        int defenderDeaths = 0;
        long flags = 0;
        for (PlayerSnapshot player : players) {
            if (player.affiliation() == Affiliation.ATTACKER) {
                attackers++;
                attackerDeaths += player.deaths().size();
            } else if (player.affiliation() == Affiliation.DEFENDER) {
                defenders++;
                defenderDeaths += player.deaths().size();
            }
            flags += player.flags().stream().filter(flag -> Objects.equals(flag.flagPlacer(), player.playerName())).count();
        }
        int deaths = attackerDeaths + defenderDeaths;
        if (deaths > 0 && Math.max(attackerDeaths, defenderDeaths) / (double) deaths >= 0.8) return "Massacre";
        if (defenders > 0 && attackers >= defenders * 3) return "Invasion";
        if (flags > 100) return "Siege";
        if (deaths >= 100) return "Bloodbath";
        if (attackers + defenders >= 30) return "Battle";
        if (attackers + defenders >= 10) return "Clash";
        return "Skirmish";
    }
}
