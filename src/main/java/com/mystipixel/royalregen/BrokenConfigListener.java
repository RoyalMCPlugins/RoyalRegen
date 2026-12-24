package com.mystipixel.royalregen;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Tells admins who join that the server started with a config.yml that doesn't parse.
 */
final class BrokenConfigListener implements Listener {

    private final RoyalRegenPlugin plugin;

    BrokenConfigListener(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        String problem = plugin.configProblem();
        if (problem != null && event.getPlayer().hasPermission("royalregen.admin")) {
            plugin.messages().reply(event.getPlayer(), "admin.config-broken", "%error%", problem);
        }
    }
}
