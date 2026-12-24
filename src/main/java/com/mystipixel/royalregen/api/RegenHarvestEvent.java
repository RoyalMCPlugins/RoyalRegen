package com.mystipixel.royalregen.api;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A player harvested a block in a zone and it is now waiting to return. Fired once the harvest is certain, so
 * it is safe to reward; to refuse one, cancel the BlockBreakEvent or PlayerHarvestBlockEvent instead. The
 * block still holds what was harvested. Every log of a felled tree fires its own; the
 * upper pieces of a cane column or the other half of a tall flower don't.
 */
public final class RegenHarvestEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    /** BREAK: broken. PICK: berries picked by hand. BRUSH: a suspicious block brushed out. */
    public enum Cause {
        BREAK, PICK, BRUSH
    }

    private final Player player;
    private final Block block;
    private final String zoneId;
    private final Cause cause;

    public RegenHarvestEvent(Player player, Block block, String zoneId, Cause cause) {
        this.player = player;
        this.block = block;
        this.zoneId = zoneId;
        this.cause = cause;
    }

    public Player getPlayer() {
        return player;
    }

    public Block getBlock() {
        return block;
    }

    public String getZoneId() {
        return zoneId;
    }

    public Cause getCause() {
        return cause;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
