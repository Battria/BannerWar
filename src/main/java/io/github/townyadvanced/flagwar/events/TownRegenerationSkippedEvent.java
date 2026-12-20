package io.github.townyadvanced.flagwar.events;

import com.palmergames.bukkit.towny.object.Town;
import io.github.townyadvanced.flagwar.objects.Battle;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired when a battle enters cooldown without block regeneration, after any Towny reclaim. */
public class TownRegenerationSkippedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Battle battle;

    public TownRegenerationSkippedEvent(Battle battle) {
        this.battle = battle;
    }

    public Battle getBattle() {
        return battle;
    }

    public Town getTown() {
        return battle.getContestedTown();
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
