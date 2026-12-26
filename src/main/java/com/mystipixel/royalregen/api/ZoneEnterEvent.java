package com.mystipixel.royalregen.api;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * A player walked, warped or logged in to a zone. {@code firstVisit} is true the first time they discover it, on
 * each profile where RoyalSkyblock runs. Zones with discovery switched off are never discovered, so there it is always
 * false, as it is while the player's discoveries can't be read.
 *
 * <p>Called on the main thread, but it can come a moment after the player arrived.
 */
public final class ZoneEnterEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String zoneId;
    private final boolean firstVisit;

    public ZoneEnterEvent(Player player, String zoneId, boolean firstVisit) {
        this.player = player;
        this.zoneId = zoneId;
        this.firstVisit = firstVisit;
    }

    public Player getPlayer() {
        return player;
    }

    public String getZoneId() {
        return zoneId;
    }

    public boolean isFirstVisit() {
        return firstVisit;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
