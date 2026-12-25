package com.mystipixel.royalregen;

import com.destroystokyo.paper.event.block.AnvilDamagedEvent;
import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import com.mystipixel.royalregen.api.RegenHarvestEvent;
import com.mystipixel.royalregen.hook.Placeholders;
import io.papermc.paper.event.block.PlayerShearBlockEvent;
import io.papermc.paper.event.player.PlayerBedFailEnterEvent;
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent;
import io.papermc.paper.event.player.PlayerOpenSignEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.BrushableBlock;
import org.bukkit.block.Sign;
import org.bukkit.block.TileState;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Brushable;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.block.data.type.Lectern;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.data.type.Wall;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

// Inside a zone this plugin allows the listed blocks and denies everything else. With
// override-protection false (the default) the world's protection is opened for the zone and nothing
// cancels a harvest; with true onBreak revives the protection plugin's cancellation at HIGHEST in
// cornered zones, which also overrides any other plugin's cancellation there.
public final class RegenListener implements Listener {

    // generous: hand-built trees are large, and the search stops at the first leaf
    private static final int TREE_SCAN_LIMIT = 512;

    // breaking one pops every block above it, and those never fire a break event of their own
    private static final Set<Material> STACKED = RegenService.STACKED;

    // Two-block plants, hanging columns and other blocks a blast can't take one piece of: setting one
    // half to air pops the other on the next physics update, and that drop is never recorded.
    // Doors and beds are matched by name in multiBlock.
    private static final Set<Material> MULTI_BLOCK = EnumSet.of(Material.SUNFLOWER, Material.LILAC,
            Material.ROSE_BUSH, Material.PEONY, Material.TALL_GRASS, Material.LARGE_FERN,
            Material.TALL_SEAGRASS, Material.PITCHER_PLANT, Material.PITCHER_CROP, Material.SMALL_DRIPLEAF,
            Material.BIG_DRIPLEAF, Material.BIG_DRIPLEAF_STEM, Material.CAVE_VINES, Material.CAVE_VINES_PLANT,
            Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT, Material.CHORUS_PLANT, Material.CHORUS_FLOWER,
            Material.POINTED_DRIPSTONE, Material.SCAFFOLDING, Material.PISTON_HEAD, Material.MOVING_PISTON);

    /** Lets a player edit a zone's protected blocks without switching gamemode. */
    public static final String BYPASS = "royalregen.bypass";

    // EcoItems stores the item's id under ecoitems:item
    private static final NamespacedKey ECOITEMS_TAG = new NamespacedKey("ecoitems", "item");

    private final RoyalRegenPlugin plugin;

    // set while we break felled logs ourselves so they don't each fell a tree; main thread only
    private boolean felling;
    private Block treeCheckBlock;
    private int treeCheckTick;
    private boolean treeCheckResult;

    public RegenListener(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
    }

    // LOWEST so refusals land before skills, jobs and quests (around NORMAL) award progress for a
    // break that never happens
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBreakDeny(BlockBreakEvent event) {
        Block block = event.getBlock();
        Zone zone = plugin.zoneAt(block);
        if (zone == null) {
            return;
        }
        Player player = event.getPlayer();
        if (editing(player)) {
            return;
        }

        Zone.Rule rule = zone.rule(block.getType());
        if (rule == null) {
            // the world's protection may be opened for this area, so we do the denying
            event.setCancelled(true);
            refuse(player, zone);
            return;
        }
        if (plugin.regen().isPending(block)) {
            event.setCancelled(true);
            waiting(player, block);
            return;
        }
        if (rule.brush() != null) {
            // digging it out would empty the dig spot for its whole timer and pay nothing
            event.setCancelled(true);
            tell(player, "brush-only");
            return;
        }
        if (rule.requireMature() && !isMature(block)) {
            event.setCancelled(true);
            tell(player, "not-grown");
            return;
        }
        if (rule.requireLeaves() && !isTree(block)) {
            event.setCancelled(true);
            tell(player, "not-a-tree");
            return;
        }
        if (missing(player, zone, rule, true)) {
            event.setCancelled(true);
        }
    }

    // item frames and paintings are entities, so onPlace never sees them
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        Player player = event.getPlayer();
        if (player == null || editing(player)) {
            return;
        }
        if (plugin.zoneAt(event.getEntity().getLocation().getBlock()) != null) {
            event.setCancelled(true);
            plugin.messages().send(player, "no-building");
        }
    }

    // WorldGuard has no armour stand flag, so not placing them is their only protection. End crystals
    // and TNT minecarts blow up zone blocks (and a crystal sits happily on a bedrock placeholder).
    // Boats and other minecarts also come through here and are deliberately allowed.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        EntityType type = event.getEntityType();
        boolean breaksBlocks = type == EntityType.END_CRYSTAL || type == EntityType.TNT_MINECART;
        // cushions are newer than the API this is built against
        if (type != EntityType.ARMOR_STAND && !type.name().equals("CUSHION") && !breaksBlocks) {
            return;
        }
        Player player = event.getPlayer();
        if (player != null ? editing(player) : !breaksBlocks) {
            return;
        }
        if (plugin.zoneAt(event.getBlock()) != null
                || plugin.zoneAt(event.getEntity().getLocation().getBlock()) != null) {
            event.setCancelled(true);
            if (player != null) {
                plugin.messages().send(player, "no-building");
            }
        }
    }

    // whether this player lacks something the block or its zone requires, telling them what if asked to
    private boolean missing(Player player, Zone zone, Zone.Rule rule, boolean say) {
        return missing(player, player.getInventory().getItemInMainHand(), zone, rule, say);
    }

    private boolean missing(Player player, ItemStack held, Zone zone, Zone.Rule rule, boolean say) {
        if (rule.requirements().isEmpty()) {
            return false;
        }
        String tool = toolId(held);
        String key = held.getType().getKey().toString();
        for (Requirement requirement : rule.requirements()) {
            // one with a condition is unusable without PlaceholderAPI, so the hook class isn't touched then
            if (requirement.met(tool, key, player::hasPermission, text -> Placeholders.fill(player, text))) {
                continue;
            }
            if (say && !felling) {
                if (requirement.message() != null) {
                    plugin.messages().sendText(player, requirement.message(), "%zone%", zone.displayName());
                } else {
                    plugin.messages().send(player, "requirement", "%zone%", zone.displayName());
                }
            }
            return true;
        }
        return false;
    }

    // the item in use (a brush can be in either hand), otherwise the main hand
    private static ItemStack heldBy(Player player) {
        ItemStack active = player.getActiveItem();
        return active.getType().isAir() ? player.getInventory().getItemInMainHand() : active;
    }

    private static String toolId(ItemStack held) {
        String ecoId = held.hasItemMeta() ? held.getItemMeta().getPersistentDataContainer()
                .get(ECOITEMS_TAG, PersistentDataType.STRING) : null;
        return Brush.toolId(ecoId, held.getType().getKey().toString());
    }

    // the zone's own deny-message when it has one, otherwise messages.yml
    private void refuse(Player player, Zone zone) {
        if (zone.denyMessage() != null) {
            if (!felling) {
                plugin.messages().sendText(player, zone.denyMessage(), "%zone%", zone.displayName());
            }
            return;
        }
        tell(player, "not-harvestable", "%zone%", zone.displayName());
    }

    // silent for logs a felling breaks on the player's behalf, or a tree sends a line per refused log
    private void tell(Player player, String key, String... replacements) {
        if (!felling) {
            plugin.messages().send(player, key, replacements);
        }
    }

    private void waiting(Player player, Block block) {
        if (!felling && notice(player)) {
            long left = plugin.regen().dueAt(block) - System.currentTimeMillis();
            plugin.messages().send(player, "still-growing", "%seconds%",
                    String.valueOf(Math.max(1, (left + 999) / 1000)));
        }
    }

    // editors who asked to be treated as players (/royalregen bypass), until they log out
    private static final Set<UUID> TESTING = new HashSet<>();

    /** Switch between editing and being treated as a player. Returns whether they can edit now. */
    public static boolean toggleEditing(Player player) {
        if (!TESTING.remove(player.getUniqueId())) {
            TESTING.add(player.getUniqueId());
        }
        return editing(player);
    }

    static boolean editing(Player player) {
        if (!TESTING.isEmpty() && TESTING.contains(player.getUniqueId())) {
            return false;
        }
        return mayEdit(player);
    }

    /** Whether this player edits zones unless they switched that off. */
    public static boolean mayEdit(Player player) {
        return player.getGameMode() == GameMode.CREATIVE || player.hasPermission(BYPASS);
    }

    // walking off this far (or warping away) stops the felling
    private static final double FELL_RANGE = 96;

    // A few logs per tick: a whole tree in one tick renders as one distorted crack. Each log is
    // broken through the player so a real BlockBreakEvent fires and skills, jobs and regen all see it.
    private void fellTree(Player player, Zone zone, Block origin) {
        String permission = plugin.getConfig().getString("felling.permission", "royalregen.fell");
        if (permission != null && !permission.isBlank() && !player.hasPermission(permission)) {
            return;
        }
        int limit = Math.max(1, plugin.getConfig().getInt("felling.limit", 250));
        int perTick = Math.max(1, plugin.getConfig().getInt("felling.per-tick", 6));

        List<Block> logs = connectedLogs(zone, origin, limit);
        if (logs.isEmpty()) {
            return;
        }

        new BukkitRunnable() {
            private int index = 0;

            @Override
            public void run() {
                // breaking a block in a world the player has left throws
                if (!player.isOnline() || player.isDead() || !player.getWorld().equals(origin.getWorld())
                        || player.getLocation().distanceSquared(origin.getLocation()) > FELL_RANGE * FELL_RANGE) {
                    cancel();
                    return;
                }
                int broken = 0;
                while (index < logs.size() && broken < perTick) {
                    Block next = logs.get(index++);
                    if (!Tag.LOGS.isTagged(next.getType())) {
                        continue;
                    }
                    felling = true;
                    try {
                        player.breakBlock(next);
                    } finally {
                        felling = false;
                    }
                    broken++;
                }
                if (index >= logs.size()) {
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    // Upward and sideways, nearest first, origin excluded. Stops at the zone edge: a log past it
    // would never come back.
    private static List<Block> connectedLogs(Zone zone, Block origin, int limit) {
        List<Block> found = new ArrayList<>();
        Set<Block> seen = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        queue.add(origin);
        seen.add(origin);

        while (!queue.isEmpty() && found.size() < limit) {
            Block current = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        Block next = current.getRelative(dx, dy, dz);
                        if (Tag.LOGS.isTagged(next.getType()) && zone.contains(next) && seen.add(next)) {
                            found.add(next);
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return found;
    }

    // onBreakDeny and onBreak ask about the same block in the same tick, so the second reuses the answer.
    // Logs a felling breaks hang off an origin that was already checked.
    private boolean isTree(Block block) {
        if (felling) {
            return true;
        }
        int tick = plugin.getServer().getCurrentTick();
        if (tick != treeCheckTick || !block.equals(treeCheckBlock)) {
            treeCheckResult = partOfTree(block);
            treeCheckBlock = block;
            treeCheckTick = tick;
        }
        return treeCheckResult;
    }

    // A log is part of a tree if connected logs lead up or sideways to leaves. Built trunks lean and
    // branch, so a straight column check fails them. Never searches downward, or a wall would reach
    // the ground and wander. A heuristic: a post under a decorative canopy also counts.
    private boolean partOfTree(Block block) {
        Set<Block> seen = new HashSet<>();
        Deque<Block> queue = new ArrayDeque<>();
        queue.add(block);
        seen.add(block);

        int scanned = 0;
        while (!queue.isEmpty() && scanned < TREE_SCAN_LIMIT) {
            Block current = queue.poll();
            scanned++;

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        Block next = current.getRelative(dx, dy, dz);
                        Material type = next.getType();
                        if (Tag.LEAVES.isTagged(type)) {
                            return true;
                        }
                        // a pending log is air for now but still links the trunk to its canopy
                        if ((Tag.LOGS.isTagged(type) || plugin.regen().isPending(next))
                                && seen.add(next)) {
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return false;
    }

    // Not ignoreCancelled: with override-protection on, the world's protection has already
    // cancelled the break and this revives it. Every refusal from onBreakDeny is re-checked first,
    // or a refused block would be un-cancelled back into a harvest.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Zone zone = plugin.zoneAt(block);
        if (zone == null) {
            return;
        }
        if (event.isCancelled() && !zone.revivesCancelledBreaks(plugin.overrideProtection())) {
            return;
        }
        Player player = event.getPlayer();
        if (editing(player)) {
            // the admin is changing the zone: a pending restore here would undo their edit
            return;
        }
        Zone.Rule rule = zone.rule(block.getType());
        if (rule == null) {
            return;
        }
        if (plugin.regen().isPending(block) || rule.brush() != null) {
            return;
        }
        if (rule.requireMature() && !isMature(block)) {
            return;
        }
        if (rule.requireLeaves() && !isTree(block)) {
            return;
        }
        if (missing(player, zone, rule, false)) {
            event.setCancelled(true);       // held at first, but a plugin in between changed that
            return;
        }

        event.setCancelled(false);
        // Keep vanilla drops unless a list is configured: suppressing them stops BlockDropItemEvent
        // firing, which silently disables Fortune, telekinesis and drop multipliers.
        if (rule.replaceDrops()) {
            event.setDropItems(false);
        }
        harvests.put(event, new Harvest(zone, rule));
    }

    // What onBreak allowed is only recorded and paid out here, once no plugin can still cancel the break.
    // Keyed by the event itself, since a listener in between may break other blocks for the player.
    // MONITOR always takes the entry out, cancelled or not.
    private final Map<BlockBreakEvent, Harvest> harvests = new IdentityHashMap<>();

    private record Harvest(Zone zone, Zone.Rule rule) {
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBreakDone(BlockBreakEvent event) {
        Harvest harvest = harvests.remove(event);
        if (event.isCancelled()) {
            return;
        }
        Block block = event.getBlock();
        if (harvest == null) {
            // the admin is changing the zone: a pending restore here would undo their edit
            if (editing(event.getPlayer()) && plugin.zoneAt(block) != null) {
                edited(block);
            }
            return;
        }
        Zone zone = harvest.zone();
        Zone.Rule rule = harvest.rule();
        plugin.regen().harvest(block, rule.regenMillis(), rule.placeholder());
        harvestOtherHalf(zone, block, rule.regenMillis());
        harvestStackAbove(zone, block, rule.regenMillis());
        recordAttached(block);

        if (rule.fell() && !felling) {
            fellTree(event.getPlayer(), zone, block);
        }
        payDrops(event.getPlayer(), block, roll(event.getPlayer(), rule));
        new RegenHarvestEvent(event.getPlayer(), block, zone.id(), RegenHarvestEvent.Cause.BREAK).callEvent();
    }

    // Paper has no brush event. EntityChangeBlockEvent fires on every dust stage; the finish is the
    // one whose new data is no longer Brushable. It fires even with no loot table, unlike
    // BlockDropItemEvent. MONITOR so a cancelled brush pays nothing; there is no revival here.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBrush(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getBlockData() instanceof Brushable) {
            return;
        }
        Block block = event.getBlock();
        if (!(block.getBlockData() instanceof Brushable) || editing(player)) {
            return;
        }
        Zone zone = plugin.zoneAt(block);
        Zone.Rule rule = zone == null ? null : zone.rule(block.getType());
        if (rule == null || rule.brush() == null || plugin.regen().isPending(block)) {
            return;
        }

        payOut(player, block, rule.brush());
        plugin.regen().harvestBrushed(block, rule.regenMillis(), rule.placeholder());
        new RegenHarvestEvent(player, block, zone.id(), RegenHarvestEvent.Cause.BRUSH).callEvent();
    }

    // cancelling discards the vanilla brush loot (only blocks generated with a loot table have any)
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBrushDrop(BlockDropItemEvent event) {
        if (!(event.getBlockState() instanceof BrushableBlock) || editing(event.getPlayer())) {
            return;
        }
        Zone zone = plugin.zoneAt(event.getBlock());
        Zone.Rule rule = zone == null ? null : zone.rule(event.getBlockState().getType());
        if (rule != null && rule.brush() != null && rule.brush().replaceVanillaLoot()) {
            event.setCancelled(true);
        }
    }

    private void payOut(Player player, Block block, Brush brush) {
        String tool = toolId(heldBy(player));
        double bonus = brush.toolBonus(tool);
        Map<String, String> values = commandValues(player, block, tool);

        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (Brush.Drop drop : brush.drops()) {
            if (Brush.hit(Brush.chance(drop.chance(), drop.bonus(), bonus), random.nextDouble())) {
                run(drop.commands(), values);
            }
        }
        if (brush.rare() != null && Brush.hit(brush.rare().chance(), random.nextDouble())) {
            run(brush.rare().commands(), values);
        }
    }

    private static Map<String, String> commandValues(Player player, Block block, String tool) {
        return Map.of(
                "player", player.getName(), "uuid", player.getUniqueId().toString(),
                "x", String.valueOf(block.getX()), "y", String.valueOf(block.getY()),
                "z", String.valueOf(block.getZ()), "above_y", String.valueOf(block.getY() + 1),
                "world", block.getWorld().getName(), "tool", tool);
    }

    // what one harvest pays out of a drops: list
    private record Roll(List<ItemStack> items, List<String> commands, int xp) {
        static final Roll NOTHING = new Roll(List.of(), List.of(), 0);
    }

    private Roll roll(Player player, Zone.Rule rule) {
        if (rule.drops().isEmpty()) {
            return Roll.NOTHING;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int fortune = player.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.FORTUNE);
        List<ItemStack> items = new ArrayList<>();
        List<String> commands = new ArrayList<>();
        int xp = 0;
        for (ZoneDrop drop : rule.drops()) {
            if (!Brush.hit(drop.chance(), random.nextDouble())) {
                continue;
            }
            commands.addAll(drop.commands());
            xp += drop.xp().pick(random.nextDouble());
            ItemStack item = drop.item() != null ? new ItemStack(drop.item())
                    : drop.external() != null ? plugin.externalItem(drop.external()) : null;
            if (item == null) {
                continue;
            }
            int amount = drop.amount().pick(random.nextDouble());
            if (drop.fortune()) {
                amount *= ZoneDrop.fortuneMultiplier(fortune, random.nextDouble());
            }
            for (int left = amount; left > 0; left -= item.getMaxStackSize()) {
                items.add(item.asQuantity(Math.min(left, item.getMaxStackSize())));
            }
        }
        return new Roll(items, commands, xp);
    }

    // Through a BlockDropItemEvent, like the drops of any broken block, so that telekinesis, multipliers,
    // sacks and contests see them. The server only fires one for drops of its own.
    private void payDrops(Player player, Block block, Roll roll) {
        if (!roll.items().isEmpty()) {
            List<Item> dropped = new ArrayList<>();
            for (ItemStack stack : roll.items()) {
                Item item = block.getWorld().createEntity(block.getLocation().add(0.5, 0.2, 0.5), Item.class);
                item.setItemStack(stack);
                item.setPickupDelay(10);
                dropped.add(item);
            }
            if (new BlockDropItemEvent(block, block.getState(), player, dropped).callEvent()) {
                for (Item item : dropped) {
                    if (!item.isValid()) {          // a listener may add one it already dropped itself
                        block.getWorld().addEntity(item);
                    }
                }
            } else {
                dropped.stream().filter(Item::isValid).forEach(Item::remove);
            }
        }
        payRest(player, block, roll);
    }

    private void payRest(Player player, Block block, Roll roll) {
        if (roll.xp() > 0) {
            block.getWorld().spawn(block.getLocation().add(0.5, 0.5, 0.5), ExperienceOrb.class,
                    orb -> orb.setExperience(roll.xp()));
        }
        if (!roll.commands().isEmpty()) {
            // a tick later: the break isn't finished yet, and a command may move the player or take the tool
            Map<String, String> values = commandValues(player, block,
                    toolId(player.getInventory().getItemInMainHand()));
            plugin.getServer().getScheduler().runTask(plugin, () -> run(roll.commands(), values));
        }
    }

    private void run(List<String> commands, Map<String, String> values) {
        for (String command : commands) {
            String line = Brush.expand(command, values);
            try {
                if (!plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), line)) {
                    plugin.getLogger().warning("Reward command was not recognised: " + line);
                }
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Reward command failed (" + line + "): " + e.getMessage());
            }
        }
    }

    /**
     * Whether an explosion may harvest this block in a zone set to {@code explosions: harvest}: the
     * checks a player's break passes, minus the ones a blast can't honour. Brushable blocks pay out
     * only to a brush, a stacked plant would pop the rest of its column as drops, and taking one half of a
     * tall flower, door or bed pops the other.
     */
    boolean blastCanTake(Zone zone, Block block) {
        Material type = block.getType();
        Zone.Rule rule = zone.rule(type);
        if (rule == null || rule.brush() != null || STACKED.contains(type) || multiBlock(type)
                || plugin.regen().isPending(block)) {
            return false;
        }
        // anything two-halved the list above doesn't know of yet; stairs and trapdoors only use the
        // word for top or bottom placement and stand alone
        BlockData data = block.getBlockData();
        if (data instanceof Bed || (data instanceof Bisected && !(data instanceof Stairs)
                && !(data instanceof TrapDoor))) {
            return false;
        }
        if (rule.requireMature() && !isMature(block)) {
            return false;
        }
        return !rule.requireLeaves() || isTree(block);
    }

    /** Blocks that are one piece of a larger one, which a blast must never take on their own. */
    static boolean multiBlock(Material type) {
        String name = type.name();
        return MULTI_BLOCK.contains(type) || name.endsWith("_BED") || name.endsWith("_DOOR");
    }

    // Tall flowers, doors and beds: taking one half takes the other, so both share one timer.
    private void harvestOtherHalf(Zone zone, Block block, long regenMillis) {
        BlockData data = block.getBlockData();
        BlockFace towards;
        if (data instanceof Bed bed) {
            towards = bed.getPart() == Bed.Part.HEAD ? bed.getFacing().getOppositeFace() : bed.getFacing();
        } else if (data instanceof Bisected half && !(data instanceof Stairs) && !(data instanceof TrapDoor)) {
            towards = half.getHalf() == Bisected.Half.TOP ? BlockFace.DOWN : BlockFace.UP;
        } else {
            return;
        }
        Block other = block.getRelative(towards);
        if (other.getType() == block.getType() && zone.contains(other)) {
            plugin.regen().harvest(other, regenMillis);
        }
    }

    /**
     * Vanilla takes these away (or a side of them) without any event when the block they are on goes, so
     * they are recorded here, before that happens. Rails, redstone dust, repeaters and comparators are
     * lifted off, without a drop unless they are listed. Vines, glow lichen, fences, panes and walls
     * only lose the side that was on this block, and get it back.
     */
    void recordAttached(Block block) {
        long due = plugin.regen().dueAt(block);
        if (due < 0) {
            return;
        }
        for (BlockFace face : SIDES_AND_TOP_AND_BOTTOM) {
            Block next = block.getRelative(face);
            BlockData original = plugin.regen().original(next);
            BlockData data = original != null ? original : next.getBlockData();
            Material type = data.getMaterial();
            boolean lifted = popsSilently(type) && restsOn(data, face);
            boolean joined = joinedTo(data, face.getOppositeFace());
            if (!lifted && !joined) {
                continue;
            }
            Zone zone = plugin.zoneAt(next);
            if (original == null && zone != null && joined && !MULTI_FACE.contains(type) && zone.rule(type) != null) {
                plugin.regen().rememberShape(next);     // a listed fence can still be harvested meanwhile
                continue;
            }
            if (original != null) {
                // held by two harvested blocks: back too early, it would lose the later one's side again
                if (lifted || MULTI_FACE.contains(type)) {
                    plugin.regen().delay(next, due);
                }
                continue;
            }
            if (zone == null) {
                continue;
            }
            plugin.regen().harvestUntil(next, due);
            Zone.Rule rule = zone.rule(type);
            if (lifted && (rule == null || !rule.requirements().isEmpty())) {
                next.setType(Material.AIR, false);
            }
        }
    }

    /** Whether this vine, fence, pane or wall has a side joined to its neighbour there, which it would lose. */
    static boolean joinedTo(BlockData data, BlockFace towards) {
        if (data instanceof MultipleFacing faces) {
            return faces.getAllowedFaces().contains(towards) && faces.hasFace(towards);
        }
        return data instanceof Wall wall && towards.getModY() == 0 && wall.getHeight(towards) != Wall.Height.NONE;
    }

    private static final BlockFace[] SIDES_AND_TOP_AND_BOTTOM = {BlockFace.UP, BlockFace.NORTH, BlockFace.SOUTH,
            BlockFace.EAST, BlockFace.WEST, BlockFace.DOWN};

    // each side of these clings to its own neighbour
    private static final Set<Material> MULTI_FACE = EnumSet.of(Material.VINE, Material.GLOW_LICHEN,
            Material.SCULK_VEIN, Material.RESIN_CLUMP);

    static boolean popsSilently(Material type) {
        return switch (type) {
            case RAIL, POWERED_RAIL, DETECTOR_RAIL, ACTIVATOR_RAIL, REDSTONE_WIRE, REPEATER, COMPARATOR -> true;
            default -> false;
        };
    }

    /** Whether a rail or redstone part {@code from} this side of a block loses its support with it. */
    static boolean restsOn(BlockData data, BlockFace from) {
        if (from == BlockFace.UP) {
            return true;
        }
        // a sloped rail also leans on the block it climbs
        return data instanceof Rail rail && switch (rail.getShape()) {
            case ASCENDING_NORTH -> from == BlockFace.SOUTH;
            case ASCENDING_SOUTH -> from == BlockFace.NORTH;
            case ASCENDING_EAST -> from == BlockFace.WEST;
            case ASCENDING_WEST -> from == BlockFace.EAST;
            default -> false;
        };
    }

    /**
     * Something next to a harvested block lost its support: a torch, lantern or sign, a vine below a cut
     * one, cocoa on a felled log. Vanilla destroys it with no break event, so it never came back.
     * An unlisted one simply stays where it is until its block returns, which also keeps what a sign or
     * banner says. A listed one that could have been harvested is: it drops, and returns together with
     * the block beside it. Only unsupported blocks beside a pending one count, so commands and an admin's
     * own edits work as usual.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPhysicsPop(BlockDestroyEvent event) {
        Block block = event.getBlock();
        Zone zone = plugin.zoneAt(block);
        if (zone == null) {
            return;
        }
        BlockData data = block.getBlockData();
        long due = plugin.regen().latestNeighbourDue(block);
        if (due < 0 || data.isSupported(block)) {
            return;
        }
        if (touchesEdit(block)) {
            edited(block);                          // the next piece of the column follows it
            return;
        }
        if (plugin.regen().isPending(block)) {
            // A piece of the harvested column drops as vanilla does. A seedling standing in for a crop
            // doesn't, nor a vine or lichen that lost its last side and is unlisted or has requirements.
            Zone.Rule listed = zone.rule(block.getType());
            if (!plugin.regen().isOriginal(block, data) || MULTI_FACE.contains(block.getType())
                    && (listed == null || !listed.requirements().isEmpty())) {
                event.setWillDrop(false);
            }
            plugin.regen().delay(block, due);       // not before the block it hangs on
            return;
        }
        Zone.Rule rule = zone.rule(block.getType());
        if (rule == null || rule.requireMature() && !isMature(block) || !rule.requirements().isEmpty()
                || block.getState(false) instanceof TileState) {
            event.setCancelled(true);
            return;
        }
        plugin.regen().harvestUntil(block, due);
        if (rule.replaceDrops()) {
            event.setWillDrop(false);
        }
    }

    // Where editors just broke or placed something, with the tick. What pops off those spots is part of
    // their edit; columns pop one piece a tick, so an entry outlives its own tick.
    private final Map<Block, Integer> edits = new HashMap<>();

    private void edited(Block block) {
        int now = plugin.getServer().getCurrentTick();
        edits.values().removeIf(tick -> now - tick > EDIT_TICKS);
        edits.put(block, now);
        plugin.regen().forget(block);
    }

    private static final int EDIT_TICKS = 3;

    private boolean touchesEdit(Block block) {
        if (edits.isEmpty()) {
            return false;
        }
        int now = plugin.getServer().getCurrentTick();
        for (BlockFace face : SIDES_AND_TOP_AND_BOTTOM) {
            Integer tick = edits.get(block.getRelative(face));
            if (tick != null && now - tick <= EDIT_TICKS) {
                return true;
            }
        }
        return false;
    }

    // the blocks above pop on physics without an event, so record them here or only one comes back
    private void harvestStackAbove(Zone zone, Block block, long regenMillis) {
        if (!STACKED.contains(block.getType())) {
            return;
        }
        Block above = block.getRelative(BlockFace.UP);
        while (STACKED.contains(above.getType()) && zone.contains(above)) {
            plugin.regen().harvest(above, regenMillis);
            above = above.getRelative(BlockFace.UP);
        }
    }

    /**
     * Picking sweet berries or glow berries by right-click is a harvest that never breaks the block. Unlisted,
     * unripe or still-waiting plants are refused, at LOWEST for the same reason as onBreakDeny.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickDeny(PlayerHarvestBlockEvent event) {
        Block block = event.getHarvestedBlock();
        Zone zone = plugin.zoneAt(block);
        Player player = event.getPlayer();
        if (zone == null || editing(player)) {
            return;
        }
        Zone.Rule rule = pickRule(zone, block.getType());
        if (rule == null) {
            event.setCancelled(true);
            refuse(player, zone);
        } else if (plugin.regen().isPending(block)) {
            event.setCancelled(true);
            waiting(player, block);
        } else if (rule.requireMature() && !pickable(block)) {
            event.setCancelled(true);
            tell(player, "not-grown");
        } else if (missing(player, zone, rule, true)) {
            event.setCancelled(true);
        }
    }

    // a configured drops: list replaces the berries, as it does for a break
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPick(PlayerHarvestBlockEvent event) {
        Zone zone = plugin.zoneAt(event.getHarvestedBlock());
        Zone.Rule rule = zone == null || editing(event.getPlayer()) ? null
                : pickRule(zone, event.getHarvestedBlock().getType());
        if (rule == null) {
            return;
        }
        if (rule.replaceDrops()) {
            event.getItemsHarvested().clear();
        }
        Roll roll = roll(event.getPlayer(), rule);
        event.getItemsHarvested().addAll(roll.items());
        picks.put(event, roll);
    }

    // xp and commands wait until no plugin can still cancel the pick
    private final Map<PlayerHarvestBlockEvent, Roll> picks = new IdentityHashMap<>();

    // recorded as it is now, so it comes back ripe
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPickDone(PlayerHarvestBlockEvent event) {
        Roll roll = picks.remove(event);
        if (event.isCancelled()) {
            return;
        }
        Block block = event.getHarvestedBlock();
        Zone zone = plugin.zoneAt(block);
        Zone.Rule rule = zone == null || editing(event.getPlayer()) ? null : pickRule(zone, block.getType());
        if (rule != null) {
            plugin.regen().harvest(block, rule.regenMillis());
            payRest(event.getPlayer(), block, roll == null ? Roll.NOTHING : roll);
            new RegenHarvestEvent(event.getPlayer(), block, zone.id(), RegenHarvestEvent.Cause.PICK).callEvent();
        }
    }

    // a glow-berry vine is two block types, the tip and the rest; listing either allows picking both
    private static Zone.Rule pickRule(Zone zone, Material type) {
        Zone.Rule rule = zone.rule(type);
        if (rule == null && type == Material.CAVE_VINES_PLANT) {
            return zone.rule(Material.CAVE_VINES);
        }
        if (rule == null && type == Material.CAVE_VINES) {
            return zone.rule(Material.CAVE_VINES_PLANT);
        }
        return rule;
    }

    // a vine's age is how far it still grows, not ripeness; it can only be picked with berries on it
    private static boolean pickable(Block block) {
        return block.getBlockData() instanceof CaveVinesPlant || isMature(block);
    }

    // Brushing a suspicious block without a brush rule turned it into plain sand for good. Each dust stage
    // is an EntityChangeBlockEvent, so cancelling the first stops the brush.
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBrushDeny(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof Player player) || editing(player)) {
            return;
        }
        Block block = event.getBlock();
        if (!(block.getBlockData() instanceof Brushable)) {
            return;
        }
        Zone zone = plugin.zoneAt(block);
        if (zone == null) {
            return;
        }
        Zone.Rule rule = zone.rule(block.getType());
        if (rule == null || rule.brush() == null || plugin.regen().isPending(block)) {
            event.setCancelled(true);
            if (notice(player)) {
                refuse(player, zone);
            }
        } else if (missing(player, heldBy(player), zone, rule, false)) {
            event.setCancelled(true);
            if (notice(player)) {
                missing(player, heldBy(player), zone, rule, true);
            }
        }
    }

    // Stripping a log, making a path, waxing or scraping copper: a tool turning a block into another one is
    // not a break, so nothing would ever turn it back. A block only changing state (berries picked, a
    // dripleaf tilting) keeps its material and is left alone.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onToolChange(EntityChangeBlockEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getTo() == event.getBlock().getType()
                || event.getBlock().getBlockData() instanceof Brushable
                || editing(player) || plugin.zoneAt(event.getBlock()) == null) {
            return;
        }
        event.setCancelled(true);
        if (notice(player)) {
            plugin.messages().send(player, "no-building");
        }
    }

    // tilling has no block event of its own to refuse
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTill(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null || event.getItem() == null
                || !Tag.ITEMS_HOES.isTagged(event.getItem().getType()) || !tillable(block.getType())
                || editing(event.getPlayer()) || plugin.zoneAt(block) == null) {
            return;
        }
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
    }

    // Right-clicks that change or use up a zone's block without a break or a block-change event. Doors,
    // buttons, levers, containers, beehives and reading a lectern stay usable.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onUse(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        Player player = event.getPlayer();
        if (block == null || event.getAction() != Action.RIGHT_CLICK_BLOCK && (event.getAction()
                != Action.LEFT_CLICK_BLOCK || block.getType() != Material.DRAGON_EGG)
                || plugin.zoneAt(block) == null || editing(player)) {
            return;
        }
        Material held = event.getItem() == null ? Material.AIR : event.getItem().getType();
        boolean item = itemChanges(block, held);
        boolean used = usedUp(block, held);
        if (item) {
            event.setUseItemInHand(Event.Result.DENY);
        }
        if (item || used) {
            // for an item too: in some versions the block handles the click with that item itself
            event.setUseInteractedBlock(Event.Result.DENY);
        }
        // someone eating or drinking while looking at a cauldron isn't trying to change it
        boolean consuming = (held.isEdible() || held == Material.POTION) && block.getType() != Material.CAKE;
        if ((item || used) && !consuming && notice(player)) {
            plugin.messages().send(player, "no-building");
        }
    }

    // what the block itself does when clicked
    private static boolean usedUp(Block block, Material held) {
        Material type = block.getType();
        if (Tag.FLOWER_POTS.isTagged(type) || Tag.CANDLE_CAKES.isTagged(type) || Tag.CANDLES.isTagged(type)
                || Tag.CAULDRONS.isTagged(type) || Tag.WOODEN_SHELVES.isTagged(type)
                || type.name().endsWith("COPPER_GOLEM_STATUE")
                || type.name().equals("STRAW_BED")) {           // gone after one night
            return true;
        }
        if (Tag.BEDS.isTagged(type)) {
            World.Environment dimension = block.getWorld().getEnvironment();
            return dimension == World.Environment.NETHER || dimension == World.Environment.THE_END; // it blows up
        }
        if (block.getState(false) instanceof Sign) {
            return held == Material.HONEYCOMB || held == Material.INK_SAC || held == Material.GLOW_INK_SAC
                    || held.name().endsWith("_DYE");
        }
        return switch (type) {
            case CAKE, CHISELED_BOOKSHELF, DECORATED_POT, JUKEBOX, COMPOSTER, DRAGON_EGG, REPEATER, COMPARATOR,
                 DAYLIGHT_DETECTOR, REDSTONE_WIRE, NOTE_BLOCK -> true;
            case TNT -> held == Material.FLINT_AND_STEEL || held == Material.FIRE_CHARGE;
            case LECTERN -> block.getBlockData() instanceof Lectern lectern && !lectern.hasBook()
                    && Tag.ITEMS_LECTERN_BOOKS.isTagged(held);
            case RESPAWN_ANCHOR -> held == Material.GLOWSTONE || !block.getWorld().isRespawnAnchorWorks();
            default -> false;
        };
    }

    // what the held item does to the block
    private static boolean itemChanges(Block block, Material held) {
        return Tag.CAMPFIRES.isTagged(block.getType()) && Tag.ITEMS_SHOVELS.isTagged(held)
                || block.getType() == Material.END_PORTAL_FRAME && held == Material.ENDER_EYE
                || (block.getType() == Material.SPAWNER || block.getType() == Material.TRIAL_SPAWNER)
                && held.name().endsWith("_SPAWN_EGG")
                || block.getType() == Material.PUMPKIN && held == Material.SHEARS
                || held == Material.SHEARS && switch (block.getType()) {    // the tip would never grow again
                    case KELP, WEEPING_VINES, TWISTING_VINES -> true;
                    case CAVE_VINES -> !((CaveVinesPlant) block.getBlockData()).hasBerries();
                    default -> false;
                };
    }

    // a bed in a dimension where sleeping blows it up
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBedFail(PlayerBedFailEnterEvent event) {
        if (plugin.zoneAt(event.getBed()) != null && !editing(event.getPlayer())) {
            event.setWillExplode(false);
        }
    }

    // using an anvil wears it down, until it is gone
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAnvilDamage(AnvilDamagedEvent event) {
        Location at = event.getInventory().getLocation();
        if (at != null && plugin.zoneAt(at.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLecternTake(PlayerTakeLecternBookEvent event) {
        denyChange(event.getPlayer(), event.getLectern().getBlock(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignOpen(PlayerOpenSignEvent event) {
        if (event.getCause() == PlayerOpenSignEvent.Cause.INTERACT) {
            denyChange(event.getPlayer(), event.getSign().getBlock(), event);
        }
    }

    private void denyChange(Player player, Block block, Cancellable event) {
        if (editing(player) || plugin.zoneAt(block) == null) {
            return;
        }
        event.setCancelled(true);
        if (notice(player)) {
            plugin.messages().send(player, "no-building");
        }
    }

    static boolean tillable(Material type) {
        return switch (type) {
            case DIRT, GRASS_BLOCK, DIRT_PATH, COARSE_DIRT, ROOTED_DIRT -> true;
            default -> false;
        };
    }

    // shears carve pumpkins (and drop seeds) in place, without a break
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onShearBlock(PlayerShearBlockEvent event) {
        // shearing a beehive leaves the hive as it was
        if (event.getBlock().getType() == Material.PUMPKIN && !editing(event.getPlayer())
                && plugin.zoneAt(event.getBlock()) != null) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "no-building");
        }
    }

    // Item frames, paintings and armour stands are entities, so no block rule covers them. In a zone only an
    // editor may break, empty, fill or turn them. Breaks from any other cause (a blast, the wall behind a
    // painting being mined) are refused too: the wall comes back, the painting would not.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakEvent event) {
        denyDecorationBreak(event.getEntity(),
                event instanceof HangingBreakByEntityEvent byEntity ? byEntity.getRemover() : null, event);
    }

    /**
     * Cushions, new in Minecraft 26.3, have a break event of their own. The plugin also runs on versions
     * without it, so it is looked up by name.
     */
    void guardCushions() {
        try {
            Class<? extends Event> broken = Class.forName("io.papermc.paper.event.entity.EntityBreakEvent")
                    .asSubclass(Event.class);
            Class<?> byEntity = Class.forName("io.papermc.paper.event.entity.EntityBreakByEntityEvent");
            Method remover = byEntity.getMethod("getRemover");
            plugin.getServer().getPluginManager().registerEvent(broken, this, EventPriority.HIGHEST,
                    (listener, event) -> {
                        try {
                            denyDecorationBreak(((EntityEvent) event).getEntity(), byEntity.isInstance(event)
                                    ? (Entity) remover.invoke(event) : null, (Cancellable) event);
                        } catch (ReflectiveOperationException e) {
                            throw new EventException(e);
                        }
                    }, plugin, true);
        } catch (ClassNotFoundException e) {
            // before 26.3: no cushions
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Cushions in zones can't be protected on this server version: " + e);
        }
    }

    private void denyDecorationBreak(Entity decoration, Entity remover, Cancellable event) {
        if (plugin.zoneAt(decoration.getLocation()) == null) {
            return;
        }
        Player player = responsible(remover);
        if (player != null && editing(player)) {
            return;
        }
        event.setCancelled(true);
        if (player != null && notice(player)) {
            plugin.messages().send(player, "no-building");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrameChange(PlayerItemFrameChangeEvent event) {
        denyEntityEdit(event.getPlayer(), event.getItemFrame(), event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onArmorStandEdit(PlayerArmorStandManipulateEvent event) {
        denyEntityEdit(event.getPlayer(), event.getRightClicked(), event);
    }

    // Hitting a frame knocks its item out and hitting an armour stand breaks it; blasts and fire do too.
    // The void and /kill still work.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDecorationHit(EntityDamageEvent event) {
        Entity target = event.getEntity();
        if (!(target instanceof ItemFrame) && !(target instanceof ArmorStand)
                || event.getCause() == EntityDamageEvent.DamageCause.VOID
                || event.getCause() == EntityDamageEvent.DamageCause.KILL) {
            return;
        }
        Player player = event instanceof EntityDamageByEntityEvent hit ? responsible(hit.getDamager()) : null;
        if (player != null) {
            denyEntityEdit(player, target, event);
        } else if (plugin.zoneAt(target.getLocation()) != null) {
            event.setCancelled(true);
        }
    }

    private void denyEntityEdit(Player player, Entity target, Cancellable event) {
        if (editing(player) || plugin.zoneAt(target.getLocation()) == null) {
            return;
        }
        event.setCancelled(true);
        if (notice(player)) {
            plugin.messages().send(player, "no-building");
        }
    }

    // the player behind a hit or a removal: themselves, or the shooter of their arrow
    private static Player responsible(Entity cause) {
        if (cause instanceof Player player) {
            return player;
        }
        if (cause instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    // some refusals fire many times a second (each brush stage, each hit); say so once every 2 seconds
    private final Map<UUID, Long> lastNotice = new HashMap<>();

    private boolean notice(Player player) {
        long now = System.currentTimeMillis();
        Long last = lastNotice.get(player.getUniqueId());
        if (last != null && now - last < 2000) {
            return false;
        }
        lastNotice.put(player.getUniqueId(), now);
        return true;
    }

    // the area's protection may be opened for harvesting, so building is denied here
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (editing(event.getPlayer())) {
            return;
        }
        if (plugin.zoneAt(event.getBlock()) != null) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "no-building");
        }
    }

    // the admin's block stays: a restore waiting on that spot would overwrite it
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceDone(BlockPlaceEvent event) {
        if (!editing(event.getPlayer())) {
            return;
        }
        List<BlockState> replaced = event instanceof BlockMultiPlaceEvent multi
                ? multi.getReplacedBlockStates() : List.of(event.getBlockReplacedState());
        for (BlockState state : replaced) {
            if (plugin.zoneAt(state.getBlock()) != null) {
                edited(state.getBlock());
            }
        }
    }

    // Buckets aren't BlockPlaceEvents. Poured liquid or removed irrigation pops crops without a
    // break event, so they would never come back.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        denyBucket(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        ItemStack result = event.getItemStack();
        if (result != null && result.getType() == Material.MILK_BUCKET) {
            return;                                      // milking a cow
        }
        denyBucket(event);
    }

    private void denyBucket(PlayerBucketEvent event) {
        if (editing(event.getPlayer())) {
            return;
        }
        if (plugin.zoneAt(event.getBlock()) != null || plugin.zoneAt(event.getBlockClicked()) != null) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "no-building");
        }
    }

    // mob trampling arrives as an entity interact, not the player's PHYSICAL one
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityTrample(EntityInteractEvent event) {
        Block block = event.getBlock();
        if (block.getType() == Material.FARMLAND && plugin.zoneAt(block) != null) {
            event.setCancelled(true);
        }
    }

    // dried farmland pops its crop without a break, so the crop would never come back
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFarmlandDry(BlockFadeEvent event) {
        Block block = event.getBlock();
        if (block.getType() == Material.FARMLAND && plugin.zoneAt(block) != null) {
            event.setCancelled(true);
        }
    }

    // felled logs leave the canopy unattached; decayed leaves would make the regrown trunk fail
    // require-leaves
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        if (plugin.zoneAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    // trampling is a PHYSICAL interact, not a break, so regen would never restore the soil
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTrample(PlayerInteractEvent event) {
        if (event.getAction() != Action.PHYSICAL) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block != null && block.getType() == Material.FARMLAND && plugin.zoneAt(block) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (sameBlock(event.getFrom(), event.getTo())) {
            return;
        }
        plugin.discovery().update(event.getPlayer(), event.getTo());
    }

    // teleports have their own handler list, so onMove never sees them
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        plugin.discovery().update(event.getPlayer(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        plugin.discovery().update(event.getPlayer(), event.getPlayer().getLocation());
    }

    // a passenger's movement doesn't fire a player move
    @EventHandler(priority = EventPriority.MONITOR)
    public void onVehicleMove(VehicleMoveEvent event) {
        if (sameBlock(event.getFrom(), event.getTo())) {
            return;
        }
        for (Entity passenger : event.getVehicle().getPassengers()) {
            if (passenger instanceof Player player) {
                plugin.discovery().update(player, event.getTo());
            }
        }
    }

    private static boolean sameBlock(Location from, Location to) {
        return from.getBlockX() == to.getBlockX()
                && from.getBlockY() == to.getBlockY()
                && from.getBlockZ() == to.getBlockZ()
                && java.util.Objects.equals(from.getWorld(), to.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.discovery().forget(event.getPlayer());
        lastNotice.remove(event.getPlayer().getUniqueId());
        TESTING.remove(event.getPlayer().getUniqueId());
    }

    private static boolean isMature(Block block) {
        return !(block.getBlockData() instanceof Ageable ageable)
                || ageable.getAge() >= ageable.getMaximumAge();
    }
}
