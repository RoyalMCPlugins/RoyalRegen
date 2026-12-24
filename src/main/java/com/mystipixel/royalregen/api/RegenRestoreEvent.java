package com.mystipixel.royalregen.api;

import org.bukkit.block.Block;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A harvested block is back. Not fired for the blocks put back while the server stops. {@code zoneId} is null
 * when the zone was removed in the meantime.
 */
public final class RegenRestoreEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Block block;
    private final String zoneId;

    public RegenRestoreEvent(Block block, String zoneId) {
        this.block = block;
        this.zoneId = zoneId;
    }

    public Block getBlock() {
        return block;
    }

    public String getZoneId() {
        return zoneId;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
