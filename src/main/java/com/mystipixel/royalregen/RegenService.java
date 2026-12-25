package com.mystipixel.royalregen;

import com.mystipixel.royalregen.api.RegenRestoreEvent;
import com.mystipixel.royalregen.util.DataFiles;
import com.mystipixel.royalregen.util.SnapshotWriter;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Brushable;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.block.data.type.Wall;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Remembers what a harvested block used to be and puts it back. Main thread only. Insertion order
 * is not due order: regen times are per block.
 */
public final class RegenService {

    // row is the pending.yml line, built once here so the periodic save only copies strings
    private record Pending(BlockData original, long dueAt, String row) {
        static Pending of(Spot at, BlockData original, long dueAt) {
            return new Pending(original, dueAt, at.world() + "|" + at.x() + "|" + at.y() + "|" + at.z()
                    + "|" + dueAt + "|" + original.getAsString());
        }
    }

    // by world name, not Location, so rows survive a world that loads late or is unloaded
    record Spot(String world, int x, int y, int z) {
        static Spot of(Block block) {
            return new Spot(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        }

        Spot below() {
            return new Spot(world, x, y - 1, z);
        }

        Spot above() {
            return new Spot(world, x, y + 1, z);
        }
    }

    /**
     * Plants that stand on the block below and grow in a column: breaking one pops every piece above it,
     * and a piece restored over air floats until the next neighbour update pops it for good.
     */
    static final Set<Material> STACKED = EnumSet.of(Material.SUGAR_CANE, Material.CACTUS,
            Material.BAMBOO, Material.KELP, Material.KELP_PLANT,
            Material.TWISTING_VINES, Material.TWISTING_VINES_PLANT, Material.BIG_DRIPLEAF,
            Material.BIG_DRIPLEAF_STEM);

    /** Plants that hang from the block above: the same as {@link #STACKED}, upside down. */
    static final Set<Material> HANGING = EnumSet.of(Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT,
            Material.CAVE_VINES, Material.CAVE_VINES_PLANT);

    private final RoyalRegenPlugin plugin;
    private final Map<Spot, Pending> pending = new LinkedHashMap<>();

    // fired after the pass that restored them: a listener may harvest or clear blocks itself
    private final List<RegenRestoreEvent> restored = new ArrayList<>();

    // blocks restored in this pass, by the effect their zone plays for them
    private final Map<ReturnEffect, List<Block>> back = new HashMap<>();

    private void announceRestored() {
        back.forEach(ReturnEffect::play);
        back.clear();
        if (restored.isEmpty()) {
            return;
        }
        List<RegenRestoreEvent> events = List.copyOf(restored);
        restored.clear();
        events.forEach(RegenRestoreEvent::callEvent);
    }

    // set on every change to pending; the write-behind save only snapshots when true
    private boolean dirty;
    private SnapshotWriter<List<String>> writer;

    public RegenService(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
    }

    public int pendingCount() {
        return pending.size();
    }

    public int pendingCount(Zone zone) {
        return (int) pending.keySet().stream()
                .filter(at -> zone.contains(at.world(), at.x(), at.y(), at.z())).count();
    }

    public boolean isPending(Block block) {
        return pending.containsKey(Spot.of(block));
    }

    /** Take the block now and schedule its return. Crops are reset to age 0 rather than left as air. */
    public void harvest(Block block, long regenMillis) {
        harvest(block, regenMillis, null);
    }

    /**
     * As {@link #harvest(Block, long)}, with {@code placeholder} standing in until the block returns,
     * or null to leave it empty. Crops ignore it.
     */
    public void harvest(Block block, long regenMillis, org.bukkit.Material placeholder) {
        Spot key = Spot.of(block);
        if (pending.containsKey(key)) {
            return;
        }
        BlockData shape = shapes.remove(key);
        BlockData original = shape != null && shape.getMaterial() == block.getType() ? shape : block.getBlockData();
        if (original.getMaterial() == Material.REDSTONE_ORE
                || original.getMaterial() == Material.DEEPSLATE_REDSTONE_ORE) {
            ((Lightable) original).setLit(false);   // the first hit lights it, and it would return glowing
        }
        pending.put(key, Pending.of(key, returning(block, original), System.currentTimeMillis() + regenMillis));
        dirty = true;

        // next tick: the server sets the block to air after the break event, overwriting anything now
        if (original instanceof Ageable && Zone.isCrop(original.getMaterial())) {
            if (original instanceof Bisected half && half.getHalf() == Bisected.Half.TOP) {
                return;                             // a pitcher seedling is one block tall
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!block.getType().isAir()) {
                    return;                     // something else already refilled it
                }
                BlockData reset = original.clone();
                ((Ageable) reset).setAge(0);
                block.setBlockData(reset, false);
            });
        } else if (placeholder != null) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (block.getType().isAir()) {  // else something already refilled it
                    block.setType(placeholder, false);
                }
            });
        }
    }

    // in a zone with mixes, another ore may take this one's place
    private BlockData returning(Block block, BlockData original) {
        Zone zone = plugin.zoneAt(block);
        Material next = zone == null ? original.getMaterial()
                : zone.returning(original.getMaterial(), ThreadLocalRandom.current().nextDouble());
        if (next == original.getMaterial()) {
            return original;
        }
        BlockData other = next.createBlockData();
        if (other instanceof Orientable turned && original instanceof Orientable before
                && turned.getAxes().contains(before.getAxis())) {
            turned.setAxis(before.getAxis());
        }
        return other;
    }

    // Harvestable fences, panes and walls next to a harvested block, as they were while it stood. Vanilla
    // takes the side off them, and mined after that they would be recorded, and come back, as a loose post.
    private final Map<Spot, BlockData> shapes = new HashMap<>();

    void rememberShape(Block block) {
        shapes.putIfAbsent(Spot.of(block), block.getBlockData());
    }

    private static final Map<BlockFace, int[]> SIDES = Map.of(BlockFace.NORTH, new int[]{0, -1},
            BlockFace.SOUTH, new int[]{0, 1}, BlockFace.EAST, new int[]{1, 0}, BlockFace.WEST, new int[]{-1, 0});

    // the block at this spot is back: whatever was joined to it and is still standing joins it again
    private void rejoin(World world, Spot at, BlockData returned) {
        SIDES.forEach((face, d) -> {
            Spot beside = new Spot(at.world(), at.x() + d[0], at.y(), at.z() + d[1]);
            if (!world.isChunkLoaded(beside.x() >> 4, beside.z() >> 4)) {
                return;
            }
            BlockData shape = shapes.get(beside);
            Block block = world.getBlockAt(beside.x(), beside.y(), beside.z());
            if (shape == null) {
                // shapes don't outlive a restart, but a returning fence still knows its own sides
                if (RegenListener.joinedTo(returned, face) && !pending.containsKey(beside)) {
                    joinTo(block, face.getOppositeFace(), returned, face);
                }
                return;
            }
            boolean allBack = SIDES.values().stream()
                    .map(s -> new Spot(at.world(), beside.x() + s[0], at.y(), beside.z() + s[1]))
                    .noneMatch(s -> !s.equals(at) && pending.containsKey(s));
            if (allBack) {
                shapes.remove(beside);
            }
            if (block.getType() != shape.getMaterial()) {
                return;
            }
            BlockData now = block.getBlockData();
            BlockFace back = face.getOppositeFace();
            if (allBack) {
                now = shape.clone();
            } else if (now instanceof MultipleFacing sides && shape instanceof MultipleFacing before) {
                sides.setFace(back, before.hasFace(back));
            } else if (now instanceof Wall wall && shape instanceof Wall before) {
                wall.setHeight(back, before.getHeight(back));
            }
            block.setBlockData(now, false);
        });
    }

    // gives a listed fence, pane or wall the side its returned neighbour has towards it
    private void joinTo(Block block, BlockFace side, BlockData returned, BlockFace face) {
        Zone zone = plugin.zoneAt(block);
        if (zone == null || zone.rule(block.getType()) == null) {
            return;
        }
        BlockData now = block.getBlockData();
        if (RegenListener.joinedTo(now, side)) {
            return;
        }
        if (now instanceof MultipleFacing sides && returned instanceof MultipleFacing
                && sides.getAllowedFaces().contains(side)) {
            sides.setFace(side, true);
        } else if (now instanceof Wall wall) {
            wall.setHeight(side, returned instanceof Wall other ? other.getHeight(face) : Wall.Height.LOW);
        } else {
            return;
        }
        block.setBlockData(now, false);
    }

    /**
     * Record a block that is about to be destroyed by physics because something next to it was harvested,
     * due back at {@code dueAt}. Nothing stands in for it.
     */
    public void harvestUntil(Block block, long dueAt) {
        Spot key = Spot.of(block);
        if (pending.containsKey(key)) {
            return;
        }
        pending.put(key, Pending.of(key, block.getBlockData(), dueAt));
        dirty = true;
    }

    /** The latest due time of a pending block touching this one on any face, or -1 when none is pending. */
    public long latestNeighbourDue(Block block) {
        Spot at = Spot.of(block);
        long latest = -1;
        for (int[] d : FACES) {
            Pending neighbour = pending.get(new Spot(at.world(), at.x() + d[0], at.y() + d[1], at.z() + d[2]));
            if (neighbour != null && neighbour.dueAt() > latest) {
                latest = neighbour.dueAt();
            }
        }
        return latest;
    }

    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /** When this block is due back, or -1 when it isn't pending. */
    public long dueAt(Block block) {
        Pending at = pending.get(Spot.of(block));
        return at == null ? -1 : at.dueAt();
    }

    /** What will be restored here, or null when nothing is pending. */
    BlockData original(Block block) {
        Pending at = pending.get(Spot.of(block));
        return at == null ? null : at.original();
    }

    /** Whether {@code data} is what will be restored here, rather than something standing in for it. */
    boolean isOriginal(Block block, BlockData data) {
        Pending at = pending.get(Spot.of(block));
        return at != null && at.original().equals(data);
    }

    /** Hold a pending block back until {@code dueAt}, if it was due sooner. */
    void delay(Block block, long dueAt) {
        Spot at = Spot.of(block);
        Pending old = pending.get(at);
        if (old != null && old.dueAt() < dueAt) {
            pending.put(at, Pending.of(at, old.original(), dueAt));
            dirty = true;
        }
    }

    /**
     * Drop the pending restore at this block, so an admin's edit there is kept, along with the rest of a
     * plant that would return floating without it.
     */
    public void forget(Block block) {
        Spot edited = Spot.of(block);
        shapes.remove(edited);
        SIDES.values().forEach(d -> shapes.remove(new Spot(edited.world(), edited.x() + d[0], edited.y(),
                edited.z() + d[1])));
        if (forget(pending, Spot.of(block), p -> p.original().getMaterial(),
                p -> p.original() instanceof Bisected half ? half.getHalf() : null)) {
            dirty = true;
        }
    }

    /** Pure, for tests. Returns whether anything was dropped. */
    static <P> boolean forget(Map<Spot, P> pending, Spot at, Function<P, Material> type,
                              Function<P, Bisected.Half> half) {
        P gone = pending.remove(at);
        boolean any = gone != null;
        if (gone != null && half.apply(gone) != null) {
            Spot other = half.apply(gone) == Bisected.Half.TOP ? at.below() : at.above();
            P rest = pending.get(other);
            if (rest != null && type.apply(rest) == type.apply(gone)) {
                pending.remove(other);
            }
        }
        for (Spot up = at.above(); pending.get(up) != null && STACKED.contains(type.apply(pending.get(up)));
             up = up.above()) {
            pending.remove(up);
            any = true;
        }
        for (Spot down = at.below(); pending.get(down) != null && HANGING.contains(type.apply(pending.get(down)));
             down = down.below()) {
            pending.remove(down);
            any = true;
        }
        return any;
    }

    /** Put back every pending block in this zone now, whatever its timer says. Unloaded chunks stay pending. */
    public int restoreZone(Zone zone) {
        int n = 0;
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Spot at = entry.getKey();
            if (zone.contains(at.world(), at.x(), at.y(), at.z()) && restore(at, entry.getValue().original())) {
                it.remove();
                n++;
            }
        }
        if (n > 0) {
            dirty = true;
        }
        announceRestored();
        return n;
    }

    /** Forget every pending block in this zone without restoring it: the spots keep what is there now. */
    public int clearZone(Zone zone) {
        int before = pending.size();
        shapes.keySet().removeIf(at -> zone.contains(at.world(), at.x(), at.y(), at.z()));
        pending.keySet().removeIf(at -> zone.contains(at.world(), at.x(), at.y(), at.z()));
        int n = before - pending.size();
        if (n > 0) {
            dirty = true;
        }
        return n;
    }

    /**
     * A finished brush: schedule the suspicious block's return and stand the placeholder in its place.
     * The block turns into plain sand or gravel rather than air, and is stored with its dusting reset.
     */
    public void harvestBrushed(Block block, long regenMillis, org.bukkit.Material placeholder) {
        Spot key = Spot.of(block);
        if (pending.containsKey(key)) {
            return;
        }
        BlockData original = block.getBlockData().clone();
        if (original instanceof Brushable brushable) {
            brushable.setDusted(0);
        }
        pending.put(key, Pending.of(key, returning(block, original), System.currentTimeMillis() + regenMillis));
        dirty = true;

        // next tick, once the brush has swapped in the plain form; that form always goes (sand would fall)
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (block.getType() != original.getMaterial() && pending.containsKey(key)) {
                block.setType(placeholder != null ? placeholder : org.bukkit.Material.AIR, false);
            }
        });
    }

    public void tick() {
        if (pending.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        Map<Spot, Material> due = new LinkedHashMap<>();
        for (var entry : pending.entrySet()) {
            if (now >= entry.getValue().dueAt()) {  // per-block regen times: a later entry can be due sooner
                due.put(entry.getKey(), entry.getValue().original().getMaterial());
            }
        }
        if (due.isEmpty()) {
            return;
        }
        for (Spot at : restoreOrder(due, pending::containsKey)) {
            // re-checked against the live map: restoreOrder assumes every earlier spot came back
            if (waitsForSupport(at, due.get(at), pending::containsKey) || playerInside(at, due.get(at))) {
                continue;
            }
            // only forget it once it is back; unloaded chunks are retried on a later tick
            if (restore(at, pending.get(at).original())) {
                pending.remove(at);
                dirty = true;
            }
        }
        announceRestored();
    }

    // someone standing in the hole they mined would be walled in and suffocate, so it waits for them to leave
    private boolean playerInside(Spot at, Material type) {
        World world = plugin.getServer().getWorld(at.world());
        if (world == null || !type.isCollidable() || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) {
            return false;
        }
        for (Player player : world.getPlayers()) {
            if (player.getGameMode() != GameMode.SPECTATOR
                    && player.getBoundingBox().overlaps(new Vector(at.x(), at.y(), at.z()),
                            new Vector(at.x() + 1, at.y() + 1, at.z() + 1))
                    && world.getBlockAt(at.x(), at.y(), at.z()).isPassable()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The due spots to restore this tick. A stacked plant waits while the block it stands on is still
     * pending and not restored earlier in the same pass, and a hanging plant waits the same way for the
     * block it hangs from, so a column never comes back floating over a gap. Standing blocks go lowest
     * first, then hanging ones highest first. Pure, for tests: {@code pending} answers for every pending
     * spot, due or not.
     */
    static List<Spot> restoreOrder(Map<Spot, Material> due, Predicate<Spot> pending) {
        List<Spot> sorted = new ArrayList<>(due.keySet());
        sorted.sort(Comparator.comparingInt(Spot::y));
        Set<Spot> order = new LinkedHashSet<>();
        for (Spot at : sorted) {
            Material type = due.get(at);
            if (HANGING.contains(type)) {
                continue;
            }
            Spot below = at.below();
            if (standsOnBelow(type) && pending.test(below) && !order.contains(below)) {
                continue;
            }
            order.add(at);
        }
        for (int i = sorted.size() - 1; i >= 0; i--) {
            Spot at = sorted.get(i);
            if (!HANGING.contains(due.get(at))) {
                continue;
            }
            Spot above = at.above();
            if (pending.test(above) && !order.contains(above)) {
                continue;
            }
            order.add(at);
        }
        return List.copyOf(order);
    }

    // vanilla drops a rail or redstone part over a gap for good, on the next change beside it
    private static boolean standsOnBelow(Material type) {
        return STACKED.contains(type) || RegenListener.popsSilently(type);
    }

    // whether the block this plant grows on (or hangs from) is still waiting to return
    static boolean waitsForSupport(Spot at, Material type, Predicate<Spot> pending) {
        if (standsOnBelow(type)) {
            return pending.test(at.below());
        }
        return HANGING.contains(type) && pending.test(at.above());
    }

    /**
     * Put everything back at once, whatever its timer says. Called on shutdown. Blocks in unloaded
     * chunks and worlds stay pending and are written to pending.yml: loading every chunk here would hold
     * up the shutdown.
     */
    public int restoreAll() {
        int n = 0;
        var it = pending.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Spot at = entry.getKey();
            World world = plugin.getServer().getWorld(at.world());
            if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) {
                continue;
            }
            try {
                restore(at, entry.getValue().original());
                it.remove();
                n++;
            } catch (Exception e) {
                plugin.getLogger().warning("Could not restore a block at " + at
                        + " during shutdown: " + e.getMessage());
            }
        }
        if (!pending.isEmpty()) {
            plugin.getLogger().info(pending.size() + " pending restore(s) are in chunks or worlds that"
                    + " aren't loaded; they are kept in pending.yml for the next start.");
        }
        dirty = true;
        return n;
    }

    /**
     * Snapshot the pending map if it changed since the last save and hand it to the background writer, so
     * a crash loses nothing. Main thread only; the YAML dump and the disk write happen off it.
     */
    public void savePendingIfDirty() {
        if (writer == null || (!dirty && !writer.lastWriteFailed())) {
            return;
        }
        writer.submit(snapshot());
        dirty = false;
    }

    /** Write the pending map synchronously and stop the writer. Called on shutdown. */
    public void closePending() {
        if (writer != null) {
            writer.close(snapshot());
            writer = null;
        }
    }

    private List<String> snapshot() {
        List<String> rows = new ArrayList<>(pending.size());
        for (Pending entry : pending.values()) {
            rows.add(entry.row());
        }
        return List.copyOf(rows);
    }

    static String serialise(List<String> rows) {
        YamlConfiguration out = new YamlConfiguration();
        out.set("pending", rows);
        return out.saveToString();
    }

    /**
     * Load restores left behind by an unclean shutdown and start the background writer for {@code file}.
     * Rows for worlds not loaded yet are kept: another plugin often loads them later.
     */
    public void loadPending(File file) {
        writer = new SnapshotWriter<>(file, plugin.getLogger(), RegenService::serialise);
        int queued = 0;
        Set<String> missingWorlds = new TreeSet<>();
        for (String row : readRows(file, plugin.getLogger())) {
            String[] parts = row.split("\\|", 6);
            if (parts.length != 6) {
                plugin.getLogger().warning("pending.yml has a malformed row: " + row);
                continue;
            }
            if (plugin.getServer().getWorld(parts[0]) == null) {
                missingWorlds.add(parts[0]);
            }
            try {
                Spot at = new Spot(parts[0], Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                pending.put(at, Pending.of(at, plugin.getServer().createBlockData(parts[5]),
                        Long.parseLong(parts[4])));
                queued++;
            } catch (IllegalArgumentException bad) {
                plugin.getLogger().warning("pending.yml row could not be parsed: " + row);
            }
        }
        if (queued > 0) {
            dirty = true;
            plugin.getLogger().info("Recovered " + queued + " pending restore(s) from the last "
                    + "run; they return on their timers (or immediately if already due).");
        }
        if (!missingWorlds.isEmpty()) {
            plugin.getLogger().info("Some recovered restores are in worlds that aren't loaded yet "
                    + missingWorlds + "; they return once those worlds load.");
        }
    }

    // an unreadable file is copied aside before the next save replaces it, and its rows are not loaded
    static List<String> readRows(File file, Logger logger) {
        if (!file.exists()) {
            return List.of();
        }
        String problem;
        try {
            // the old in-place save left an empty file when the server died mid-write; a real save never does
            if (file.length() == 0) {
                problem = "it is empty";
            } else {
                return DataFiles.load(file).getStringList("pending");
            }
        } catch (IOException | InvalidConfigurationException e) {
            problem = "it could not be read (" + e.getMessage() + ")";
        }
        try {
            File copy = DataFiles.keepCorruptCopy(file);
            logger.severe(file.getName() + " is damaged: " + problem + ". No pending restores were loaded, so "
                    + "blocks harvested before the last shutdown will not come back on their own. The damaged "
                    + "file was kept as " + copy.getName() + ".");
        } catch (IOException copyFailed) {
            logger.log(Level.SEVERE, file.getName() + " is damaged: " + problem + ". No pending restores were "
                    + "loaded, and a copy could not be kept, so the next save will overwrite it. Back it up now "
                    + "if you want to recover it by hand.", copyFailed);
        }
        return List.of();
    }

    // false when the world or chunk isn't loaded, so the caller retries later
    private boolean restore(Spot at, BlockData original) {
        World world = plugin.getServer().getWorld(at.world());
        if (world == null || !world.isChunkLoaded(at.x() >> 4, at.z() >> 4)) {
            return false;
        }
        Block block = world.getBlockAt(at.x(), at.y(), at.z());
        block.setBlockData(original, false);
        joinColumn(block, original.getMaterial());
        rejoin(world, at, original);
        Zone zone = plugin.zoneAt(block);
        if (zone != null && zone.returnEffect() != null) {
            back.computeIfAbsent(zone.returnEffect(), effect -> new ArrayList<>()).add(block);
        }
        // most servers have no listener, and a mine can bring back thousands at once
        if (plugin.isEnabled() && RegenRestoreEvent.getHandlerList().getRegisteredListeners().length > 0) {
            restored.add(new RegenRestoreEvent(block, zone == null ? null : zone.id()));
        }
        return true;
    }

    // Cutting a vine or kelp turns the piece it grew from into the growing tip. With a piece on it again
    // that one is part of the body, which vanilla would only notice on the next update.
    private static void joinColumn(Block block, Material type) {
        Material tip = tipOf(type);
        if (tip == null) {
            return;
        }
        Block grewFrom = block.getRelative(HANGING.contains(type) ? BlockFace.UP : BlockFace.DOWN);
        if (grewFrom.getType() != tip) {
            return;
        }
        BlockData body = bodyOf(tip).createBlockData();
        if (body instanceof CaveVinesPlant now && grewFrom.getBlockData() instanceof CaveVinesPlant before) {
            now.setBerries(before.hasBerries());
        }
        grewFrom.setBlockData(body, false);
    }

    /** The growing end of the two-type plant this block belongs to, or null for anything else. */
    static Material tipOf(Material type) {
        return switch (type) {
            case WEEPING_VINES, WEEPING_VINES_PLANT -> Material.WEEPING_VINES;
            case CAVE_VINES, CAVE_VINES_PLANT -> Material.CAVE_VINES;
            case TWISTING_VINES, TWISTING_VINES_PLANT -> Material.TWISTING_VINES;
            case KELP, KELP_PLANT -> Material.KELP;
            default -> null;
        };
    }

    private static Material bodyOf(Material tip) {
        return switch (tip) {
            case WEEPING_VINES -> Material.WEEPING_VINES_PLANT;
            case CAVE_VINES -> Material.CAVE_VINES_PLANT;
            case TWISTING_VINES -> Material.TWISTING_VINES_PLANT;
            default -> Material.KELP_PLANT;
        };
    }
}
