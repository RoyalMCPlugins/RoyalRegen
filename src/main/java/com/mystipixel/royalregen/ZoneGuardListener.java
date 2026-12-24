package com.mystipixel.royalregen;

import org.bukkit.ExplosionResult;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.StructureGrowEvent;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Keeps the world itself from changing a zone. Players are held back by {@link RegenListener}; this
 * covers what has no player behind it: explosions, pistons, flowing liquid, fire, mobs, dispensers,
 * forming blocks, growing trees and sponges.
 * None of these fire a break event, so anything they took would never be queued to come back.
 */
public final class ZoneGuardListener implements Listener {

    /** A zone block an explosion is allowed to harvest. */
    record Taken(Block block, Zone zone) {
    }

    private final RoyalRegenPlugin plugin;
    private final RegenListener regen;

    public ZoneGuardListener(RoyalRegenPlugin plugin, RegenListener regen) {
        this.plugin = plugin;
        this.regen = regen;
    }

    // Zone blocks come out of the blast list at HIGHEST, so nothing later breaks or drops them; what a
    // harvest zone lets the blast take is only harvested at MONITOR, once no plugin can still cancel
    // the explosion. Keyed by the event itself; MONITOR always takes its entry out, cancelled or not.
    private final Map<Event, List<Taken>> harvests = new IdentityHashMap<>();

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        explode(event, event.blockList(), event.getExplosionResult());
    }

    // beds in the nether, respawn anchors in the overworld
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        explode(event, event.blockList(), event.getExplosionResult());
    }

    // Not ignoreCancelled: a plugin cancelling after HIGHEST must still clear this event's entry. A
    // cancelled explosion harvests nothing.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityExplodeDone(EntityExplodeEvent event) {
        harvest(event, event.isCancelled());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBlockExplodeDone(BlockExplodeEvent event) {
        harvest(event, event.isCancelled());
    }

    private void explode(Event event, List<Block> blast, ExplosionResult result) {
        harvests.remove(event);
        if (blast.isEmpty() || plugin.zones().isEmpty()) {
            return;
        }
        List<Taken> taken = shield(blast, plugin::zoneAt, regen::blastCanTake, harvests(result));
        keepSupports(blast, this::touchesZone);
        if (!taken.isEmpty()) {
            harvests.put(event, taken);
        }
    }

    private void harvest(Event event, boolean cancelled) {
        List<Taken> taken = harvests.remove(event);
        if (taken == null || cancelled) {
            return;
        }
        for (Taken t : taken) {
            Block block = t.block();
            Zone.Rule rule = t.zone().rule(block.getType());
            // something between HIGHEST and here changed the block, or another blast already took it
            if (rule == null || plugin.regen().isPending(block)) {
                continue;
            }
            // records the block first; it was taken out of the blast list, so setting it to air
            // ourselves is what keeps it from dropping
            plugin.regen().harvest(block, rule.regenMillis(), rule.placeholder());
            regen.recordAttached(block);
            block.setType(Material.AIR, false);
        }
    }

    /**
     * Whether a blast with this result breaks blocks. Wind charges trigger them (doors, buttons) and
     * leave them standing, and a KEEP explosion breaks nothing, so neither may harvest a zone.
     */
    static boolean harvests(ExplosionResult result) {
        return result == ExplosionResult.DESTROY || result == ExplosionResult.DESTROY_WITH_DECAY;
    }

    /**
     * Take every zone block out of {@code blast}, so the explosion neither breaks nor drops it. When the
     * blast breaks blocks ({@code harvest}), returns the ones a zone set to {@code explosions: harvest}
     * lets it harvest instead.
     */
    static List<Taken> shield(List<Block> blast, Function<Block, Zone> zoneAt, BiPredicate<Zone, Block> canTake,
                              boolean harvest) {
        List<Taken> taken = new ArrayList<>();
        Iterator<Block> it = blast.iterator();
        while (it.hasNext()) {
            Block block = it.next();
            Zone zone = zoneAt.apply(block);
            if (zone == null) {
                continue;
            }
            it.remove();
            if (harvest && zone.explosions() == Zone.Explosions.HARVEST && canTake.test(zone, block)) {
                taken.add(new Taken(block, zone));
            }
        }
        return taken;
    }

    /**
     * Take out of {@code blast} every block next to a zone. Plants, doors, torches and lanterns in a
     * zone hang on or stand on the block beside them, and sand falls when the block under it goes, so
     * blowing up the support outside the zone would still pop or drop what is inside it.
     */
    static void keepSupports(List<Block> blast, Predicate<Block> touchesZone) {
        blast.removeIf(touchesZone);
    }

    private boolean touchesZone(Block block) {
        for (BlockFace face : NEIGHBOURS) {
            if (plugin.zoneAt(block.getRelative(face)) != null) {
                return true;
            }
        }
        return false;
    }

    private static final BlockFace[] NEIGHBOURS = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH,
            BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    // the list holds blocks pushed and blocks the head will break (crops, torches); a block landing in a
    // zone would overwrite whatever is there, and a placeholder would be pushed away for good
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        BlockFace direction = event.getDirection();
        if (plugin.zoneAt(event.getBlock().getRelative(direction)) != null
                || touchesZone(event.getBlocks(), direction)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (touchesZone(event.getBlocks(), event.getDirection())) {
            event.setCancelled(true);
        }
    }

    // a retracting piston reports its facing, not the way the blocks move, so both sides are checked
    private boolean touchesZone(List<Block> moved, BlockFace direction) {
        for (Block block : moved) {
            if (plugin.zoneAt(block) != null
                    || plugin.zoneAt(block.getRelative(direction)) != null
                    || plugin.zoneAt(block.getRelative(direction.getOppositeFace())) != null) {
                return true;
            }
        }
        return false;
    }

    // Water and lava wash crops and torches out without a break, and fill a harvested hole before its
    // block returns. Liquid that starts inside the zone may still spread to open air there, so an
    // admin's water channel keeps working.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        Block to = event.getToBlock();
        Zone zone = plugin.zoneAt(to);
        if (zone == null) {
            return;
        }
        boolean open = to.isEmpty() || to.isLiquid();
        if (!flowAllowed(plugin.zoneAt(event.getBlock()), zone, plugin.regen().isPending(to), open)) {
            event.setCancelled(true);
        }
    }

    /** Whether liquid may move from a block in {@code from} (null: outside every zone) into one in {@code to}. */
    static boolean flowAllowed(Zone from, Zone to, boolean toPending, boolean toOpen) {
        if (to == null) {
            return true;
        }
        return from == to && !toPending && toOpen;
    }

    // Lava meeting water (cobblestone, stone, obsidian, basalt), water freezing, concrete powder setting,
    // snow golems and frost walker. Snow settling on open air is left alone; filling a harvested spot
    // or turning a zone block into something else is not.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onForm(BlockFormEvent event) {
        Block block = event.getBlock();
        if (plugin.zoneAt(block) == null) {
            return;
        }
        if (!block.isEmpty() || plugin.regen().isPending(block)) {
            event.setCancelled(true);
        }
    }

    // A tree or huge mushroom growing into a zone would overwrite its blocks or fill waiting spots. A
    // sapling that is itself a listed block of its zone may still grow there (regrowing a sapling is
    // the admin's choice), but never over a waiting spot or into another zone.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        if (plugin.zones().isEmpty()) {
            return;
        }
        Block origin = event.getLocation().getBlock();
        Zone own = plugin.zoneAt(origin);
        Zone grows = own != null && own.rule(origin.getType()) != null ? own : null;
        event.getBlocks().removeIf(state -> {
            Block block = state.getBlock();
            Zone zone = plugin.zoneAt(block);
            return zone != null && (zone != grows || plugin.regen().isPending(block));
        });
    }

    // a sponge outside a zone drying out a farm's irrigation, or the water a zone's crops need
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpongeAbsorb(SpongeAbsorbEvent event) {
        if (plugin.zones().isEmpty()) {
            return;
        }
        event.getBlocks().removeIf(state -> plugin.zoneAt(state.getBlock()) != null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (plugin.zoneAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    // spread, lava, lightning, fireballs and flint and steel alike: fire in a zone only ever destroys
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (plugin.zoneAt(event.getBlock()) == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player != null && editing(player)) {
            return;
        }
        event.setCancelled(true);
        if (player != null) {
            plugin.messages().send(player, "no-building");
        }
    }

    // Fire, grass and mycelium taking over dirt, sculk, and anything growing into a harvested spot.
    // Plants growing into open air (vines, mushrooms) are left to vanilla.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent event) {
        Block block = event.getBlock();
        if (plugin.zoneAt(block) == null) {
            return;
        }
        Material grows = event.getNewState().getType();
        if (grows == Material.FIRE || grows == Material.SOUL_FIRE || !block.isEmpty()
                || plugin.regen().isPending(block)) {
            event.setCancelled(true);
        }
    }

    // Bone meal would ripen a crop that is still waiting to return (it can't be harvested until then,
    // so it only looks ready) or scatter flowers and moss over the zone. Bone-mealing a listed crop that
    // isn't waiting is vanilla.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFertilize(BlockFertilizeEvent event) {
        Player player = event.getPlayer();
        if (player != null && editing(player)) {
            return;
        }
        Block clicked = event.getBlock();
        Zone zone = plugin.zoneAt(clicked);
        boolean onlyAListedCrop = zone != null && zone.rule(clicked.getType()) != null
                && !plugin.regen().isPending(clicked);
        for (BlockState state : event.getBlocks()) {
            Block changed = state.getBlock();
            boolean inZone = changed.equals(clicked) ? zone != null : plugin.zoneAt(changed) != null;
            if (inZone && !(onlyAListedCrop && changed.equals(clicked))) {
                event.setCancelled(true);
                if (player != null) {
                    plugin.messages().send(player, "no-bone-meal");
                }
                return;
            }
        }
    }

    // a crop ripening, or a stem putting a melon, where a block is still waiting to return
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGrow(BlockGrowEvent event) {
        if (plugin.regen().isPending(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    // Endermen, withers, ravagers, villagers farming, sheep eating grass, projectiles breaking pots and
    // chorus, and sand or gravel falling (it stays put rather than leave a hole that never refills).
    // A player's own change (brushing) is RegenListener's.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (event.getEntity() instanceof Player) {
            return;
        }
        if (plugin.zoneAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    // a dispenser outside the zone pouring water or lava, lighting fire, or placing a block into it
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (!changesWorld(event.getItem().getType())) {
            return;
        }
        Block dispenser = event.getBlock();
        if (!(dispenser.getBlockData() instanceof Directional directional)) {
            return;
        }
        if (plugin.zoneAt(dispenser.getRelative(directional.getFacing())) != null) {
            event.setCancelled(true);
        }
    }

    static boolean changesWorld(Material item) {
        if (item == Material.MILK_BUCKET) {
            return false;
        }
        return item == Material.BUCKET || item.name().endsWith("_BUCKET")
                || item == Material.FLINT_AND_STEEL || item == Material.FIRE_CHARGE
                || item == Material.CARVED_PUMPKIN || item == Material.WITHER_SKELETON_SKULL
                || item == Material.ARMOR_STAND || item.name().endsWith("SHULKER_BOX");
    }

    private static boolean editing(Player player) {
        return player.getGameMode() == GameMode.CREATIVE || player.hasPermission(RegenListener.BYPASS);
    }
}
