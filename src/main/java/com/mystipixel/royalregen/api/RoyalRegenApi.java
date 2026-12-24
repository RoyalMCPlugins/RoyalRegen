package com.mystipixel.royalregen.api;

import com.mystipixel.royalregen.RoyalRegenPlugin;
import com.mystipixel.royalregen.Zone;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;

/** Lookups for other plugins. Main thread, and only while RoyalRegen is enabled. */
public final class RoyalRegenApi {

    private RoyalRegenApi() {
    }

    /** The id of the zone this block is in, or null. */
    public static String zoneIdAt(Block block) {
        Zone zone = plugin().zoneAt(block);
        return zone == null ? null : zone.id();
    }

    /** Whether this spot was harvested and is waiting for its block to return. */
    public static boolean isWaiting(Block block) {
        return plugin().regen().isPending(block);
    }

    private static RoyalRegenPlugin plugin() {
        return JavaPlugin.getPlugin(RoyalRegenPlugin.class);
    }
}
