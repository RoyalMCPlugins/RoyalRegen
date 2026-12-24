package com.mystipixel.royalregen;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * For a start with a config.yml that doesn't parse. Tells admins when they join, and while there is no
 * working copy to take the zones from, keeps the worlds they are in closed to building.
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

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        deny(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        deny(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        deny(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        deny(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (plugin.lockedDown(event.getLocation().getWorld())) {
            event.blockList().clear();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (plugin.lockedDown(event.getBlock().getWorld())) {
            event.blockList().clear();
        }
    }

    private void deny(Player player, Block block, Cancellable event) {
        if (plugin.lockedDown(block.getWorld()) && !RegenListener.editing(player)) {
            event.setCancelled(true);
            plugin.messages().send(player, "no-building");
        }
    }
}
