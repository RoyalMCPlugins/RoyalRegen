package com.mystipixel.royalregen.command;

import com.mystipixel.royalregen.RegenListener;
import com.mystipixel.royalregen.RoyalRegenPlugin;
import com.mystipixel.royalregen.Zone;
import com.mystipixel.royalregen.discovery.ProfileCommands;
import com.mystipixel.royalregen.util.DataFiles;
import com.mystipixel.royalregen.util.Text;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** {@code /royalregen}: admin tools, including making and changing zones in game. */
public final class RoyalRegenCommand implements CommandExecutor, TabCompleter, Listener {

    // zone ids become config keys
    private static final Pattern ZONE_ID = Pattern.compile("[a-z0-9_-]{1,32}");

    private static final List<String> ACTIONS = List.of("reload", "status", "wand", "pos1", "pos2", "create",
            "info", "show", "redefine", "addblock", "removeblock", "restore", "clear", "delete", "bypass",
            "old-data", "skyblock-removed", "hand-back");
    private static final Set<String> ZONE_ACTIONS = Set.of("info", "show", "redefine", "addblock", "removeblock",
            "restore", "clear", "delete");

    private final RoyalRegenPlugin plugin;
    private final Map<UUID, Location> pos1 = new HashMap<>();
    private final Map<UUID, Location> pos2 = new HashMap<>();

    private final ZoneOutlines outlines;
    private final ProfileCommands profiles;
    private final NamespacedKey wandKey;

    public RoyalRegenCommand(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
        this.outlines = new ZoneOutlines(plugin);
        this.profiles = new ProfileCommands(plugin);
        this.wandKey = new NamespacedKey(plugin, "wand");
        plugin.getServer().getPluginManager().registerEvents(outlines, plugin);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, String[] args) {
        if (!sender.hasPermission("royalregen.admin")) {
            plugin.messages().reply(sender, "admin.no-permission");
            return true;
        }
        String action = args.length == 0 ? "status" : args[0].toLowerCase();
        switch (action) {
            case "reload" -> {
                String broken = plugin.reloadAll();
                if (broken != null) {
                    plugin.messages().send(sender, "reload-failed", "%zones%", String.valueOf(plugin.zones().size()),
                            "%files%", broken);
                } else {
                    plugin.messages().send(sender, "reloaded", "%zones%", String.valueOf(plugin.zones().size()));
                }
            }
            case "status" -> {
                plugin.messages().reply(sender, "admin.status.header",
                        "%zones%", String.valueOf(plugin.zones().size()),
                        "%pending%", String.valueOf(plugin.regen().pendingCount()));
                for (Zone zone : plugin.zones()) {
                    plugin.messages().reply(sender, "admin.status.zone", "%zone%", zone.id(),
                            "%world%", zone.world(), "%blocks%", String.valueOf(zone.blockCount()),
                            "%seconds%", String.valueOf(zone.regenMillis() / 1000));
                }
            }
            case "pos1", "pos2" -> corner(sender, action);
            case "create" -> create(sender, args);
            case "restore", "clear" -> pending(sender, action, args);
            case "wand" -> wand(sender);
            case "show" -> show(sender, args);
            case "info" -> info(sender, args);
            case "redefine" -> redefine(sender, args);
            case "addblock", "removeblock" -> block(sender, action, args);
            case "delete" -> delete(sender, args);
            case "bypass" -> bypass(sender);
            case "old-data", "skyblock-removed", "hand-back" -> profiles.run(sender, args);
            default -> plugin.messages().reply(sender, "admin.help", "%label%", label);
        }
        return true;
    }

    // restore: bring a zone's waiting blocks back now. clear: forget them, keeping what is there now.
    private void pending(CommandSender sender, String action, String[] args) {
        if (args.length < 2) {
            plugin.messages().reply(sender, "admin.pending.usage", "%action%", action);
            return;
        }
        Zone zone = zone(sender, args[1]);
        if (zone == null) {
            return;
        }
        if (action.equals("restore")) {
            plugin.messages().reply(sender, "admin.pending.restored", "%zone%", zone.id(),
                    "%count%", String.valueOf(plugin.regen().restoreZone(zone)));
        } else {
            plugin.messages().reply(sender, "admin.pending.cleared", "%zone%", zone.id(),
                    "%count%", String.valueOf(plugin.regen().clearZone(zone)));
        }
    }

    // The block being looked at, so a corner can be put exactly on the soil or the top crop. Standing in a
    // field gives the farmland's Y (it is lower than a full block) and misses the crops above.
    private void corner(CommandSender sender, String which) {
        if (!(sender instanceof Player player)) {
            plugin.messages().reply(sender, "admin.corner.players-only");
            return;
        }
        Block target = player.getTargetBlockExact(6);
        setCorner(player, which, target != null && !target.getType().isAir() ? target.getLocation()
                : player.getLocation());
    }

    private void setCorner(Player player, String which, Location at) {
        (which.equals("pos1") ? pos1 : pos2).put(player.getUniqueId(), at);
        plugin.messages().reply(player, "admin.corner.set", "%corner%", String.valueOf(which.charAt(3)),
                "%x%", String.valueOf(at.getBlockX()), "%y%", String.valueOf(at.getBlockY()),
                "%z%", String.valueOf(at.getBlockZ()), "%world%", at.getWorld().getName());
        Location a = pos1.get(player.getUniqueId());
        Location b = pos2.get(player.getUniqueId());
        if (a != null && b != null && a.getWorld() != null && a.getWorld().equals(b.getWorld())) {
            outlines.show(player, ZoneOutlines.Box.of(a, b));
        }
    }

    private Zone zone(CommandSender sender, String id) {
        for (Zone zone : plugin.zones()) {
            if (zone.id().equals(id)) {
                return zone;
            }
        }
        for (Zone zone : plugin.zones()) {
            if (zone.id().equalsIgnoreCase(id)) {
                return zone;
            }
        }
        plugin.messages().reply(sender, "admin.pending.unknown-zone", "%zone%", id);
        return null;
    }

    // The file as it is on disk, so saving keeps the admin's unloaded edits. Null, with a message, when it is
    // broken: writing it back would wipe every zone.
    private YamlConfiguration readConfig(CommandSender sender) {
        try {
            YamlConfiguration cfg = DataFiles.load(new File(plugin.getDataFolder(), "config.yml"));
            if (cfg.getKeys(false).isEmpty()) {
                throw new IOException("config.yml is empty");
            }
            return cfg;
        } catch (IOException | InvalidConfigurationException broken) {
            plugin.messages().reply(sender, "admin.create.config-broken", "%error%",
                    String.valueOf(broken.getMessage()));
            return null;
        }
    }

    // a loaded zone can be gone from the file, or renamed there, when the admin hasn't reloaded yet
    private boolean inFile(CommandSender sender, YamlConfiguration cfg, Zone zone) {
        if (cfg.isConfigurationSection("zones." + zone.id() + ".blocks")) {
            return true;
        }
        plugin.messages().reply(sender, "admin.not-in-file", "%zone%", zone.id());
        return false;
    }

    private boolean writeConfig(CommandSender sender, YamlConfiguration cfg) {
        try {
            DataFiles.write(new File(plugin.getDataFolder(), "config.yml"), cfg.saveToString());
        } catch (IOException e) {
            plugin.messages().reply(sender, "admin.create.config-broken", "%error%", String.valueOf(e.getMessage()));
            return false;
        }
        plugin.reloadZones();
        return true;
    }

    private Player player(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        plugin.messages().reply(sender, "admin.players-only");
        return null;
    }

    private void wand(CommandSender sender) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        ItemStack wand = new ItemStack(Material.BLAZE_ROD);
        wand.editMeta(meta -> {
            meta.displayName(Text.chat(plugin.messages().get("admin.wand.name"))
                    .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        });
        if (!player.getInventory().addItem(wand).isEmpty()) {
            plugin.messages().reply(player, "admin.wand.full");
            return;
        }
        plugin.messages().reply(player, "admin.wand.given");
    }

    // LOWEST, and cancelled, so the click doesn't also break the block or open something
    @EventHandler(priority = EventPriority.LOWEST)
    public void onWand(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack held = player.getInventory().getItemInMainHand();
        Block clicked = event.getClickedBlock();
        boolean left = event.getAction() == Action.LEFT_CLICK_BLOCK;
        if (clicked == null || !left && event.getAction() != Action.RIGHT_CLICK_BLOCK
                || held.getType() != Material.BLAZE_ROD || !held.getPersistentDataContainer().has(wandKey)
                || !player.hasPermission("royalregen.admin")) {
            return;
        }
        event.setCancelled(true);
        // a right click tries the off hand next; cancelled too, or a torch there gets placed
        if (event.getHand() == EquipmentSlot.HAND) {
            setCorner(player, left ? "pos1" : "pos2", clicked.getLocation());
        }
    }

    private void show(CommandSender sender, String[] args) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        Zone zone;
        if (args.length >= 2) {
            zone = zone(sender, args[1]);
            if (zone == null) {
                return;
            }
        } else if (outlines.hide(player)) {
            plugin.messages().reply(player, "admin.show.stopped");
            return;
        } else {
            zone = plugin.zoneAt(player.getLocation());
            if (zone == null) {
                plugin.messages().reply(player, "admin.show.usage");
                return;
            }
        }
        if (zone.wholeWorld()) {
            plugin.messages().reply(player, "admin.show.whole-world", "%zone%", zone.id());
            return;
        }
        if (!player.getWorld().getName().equalsIgnoreCase(zone.world())) {
            plugin.messages().reply(player, "admin.show.other-world", "%zone%", zone.id(), "%world%", zone.world());
            return;
        }
        outlines.show(player, new ZoneOutlines.Box(player.getWorld().getName(), zone.minX(), zone.minY(),
                zone.minZ(), zone.maxX(), zone.maxY(), zone.maxZ()));
        plugin.messages().reply(player, "admin.show.started", "%zone%", zone.id());
    }

    private void info(CommandSender sender, String[] args) {
        Zone zone = null;
        if (args.length >= 2) {
            zone = zone(sender, args[1]);
            if (zone == null) {
                return;
            }
        } else if (sender instanceof Player player) {
            zone = plugin.zoneAt(player.getLocation());
        }
        if (zone == null) {
            plugin.messages().reply(sender, "admin.info.usage");
            return;
        }
        plugin.messages().reply(sender, "admin.info.header", "%zone%", zone.id(), "%world%", zone.world(),
                "%seconds%", String.valueOf(zone.regenMillis() / 1000),
                "%pending%", String.valueOf(plugin.regen().pendingCount(zone)));
        if (zone.wholeWorld()) {
            plugin.messages().reply(sender, "admin.info.whole-world");
        } else {
            plugin.messages().reply(sender, "admin.info.corners",
                    "%min%", zone.minX() + ", " + zone.minY() + ", " + zone.minZ(),
                    "%max%", zone.maxX() + ", " + zone.maxY() + ", " + zone.maxZ(),
                    "%size%", (zone.maxX() - zone.minX() + 1) + " x " + (zone.maxY() - zone.minY() + 1)
                            + " x " + (zone.maxZ() - zone.minZ() + 1));
        }
        plugin.messages().reply(sender, "admin.info.blocks", "%blocks%", zone.blocks().stream()
                .map(m -> m.getKey().getKey()).collect(Collectors.joining(", ")));
    }

    private void redefine(CommandSender sender, String[] args) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        if (args.length < 2) {
            plugin.messages().reply(sender, "admin.redefine.usage");
            return;
        }
        Zone zone = zone(sender, args[1]);
        Location a = pos1.get(player.getUniqueId());
        Location b = pos2.get(player.getUniqueId());
        if (zone == null) {
            return;
        }
        if (a == null || b == null) {
            plugin.messages().reply(sender, "admin.create.no-corners");
            return;
        }
        if (a.getWorld() == null || !a.getWorld().equals(b.getWorld())) {
            plugin.messages().reply(sender, "admin.create.different-worlds");
            return;
        }
        YamlConfiguration cfg = readConfig(sender);
        if (cfg == null) {
            return;
        }
        if (!inFile(sender, cfg, zone)) {
            return;
        }
        setCorners(cfg, "zones." + zone.id(), a, b);
        if (writeConfig(sender, cfg)) {
            plugin.messages().reply(sender, "admin.redefine.done", "%zone%", zone.id());
            warnThin(sender, zone.id(), a, b);
        }
    }

    private static void setCorners(YamlConfiguration cfg, String base, Location a, Location b) {
        cfg.set(base + ".world", a.getWorld().getName());
        cfg.set(base + ".min.x", Math.min(a.getBlockX(), b.getBlockX()));
        cfg.set(base + ".min.y", Math.min(a.getBlockY(), b.getBlockY()));
        cfg.set(base + ".min.z", Math.min(a.getBlockZ(), b.getBlockZ()));
        cfg.set(base + ".max.x", Math.max(a.getBlockX(), b.getBlockX()));
        cfg.set(base + ".max.y", Math.max(a.getBlockY(), b.getBlockY()));
        cfg.set(base + ".max.z", Math.max(a.getBlockZ(), b.getBlockZ()));
    }

    private void warnThin(CommandSender sender, String id, Location a, Location b) {
        int height = Math.abs(a.getBlockY() - b.getBlockY()) + 1;
        if (height <= 2) {
            plugin.messages().reply(sender, "admin.create.thin", "%height%", String.valueOf(height), "%zone%", id);
        }
    }

    // the block being looked at; addblock may give it its own timer
    private void block(CommandSender sender, String action, String[] args) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        if (args.length < 2) {
            plugin.messages().reply(sender, "admin.block.usage", "%action%", action);
            return;
        }
        Zone zone = zone(sender, args[1]);
        if (zone == null) {
            return;
        }
        Block looking = player.getTargetBlockExact(6);
        if (looking == null || looking.getType().isAir()) {
            plugin.messages().reply(sender, "admin.block.no-target");
            return;
        }
        int seconds = 0;
        if (action.equals("addblock") && args.length >= 3) {
            try {
                seconds = Math.max(1, Integer.parseInt(args[2]));
            } catch (NumberFormatException bad) {
                plugin.messages().reply(sender, "admin.create.bad-seconds");
                return;
            }
        }
        Material type = looking.getType();
        String key = type.getKey().toString();
        boolean listed = zone.rule(type) != null;
        if (listed == action.equals("addblock")) {
            if (listed) {
                plugin.messages().reply(sender, "admin.block.listed", "%zone%", zone.id(), "%block%", key);
            } else {
                plugin.messages().reply(sender, "admin.block.not-listed", "%zone%", zone.id(), "%block%", key);
            }
            return;
        }
        if (!listed && plugin.regen().isPending(looking)) {
            // a mine's placeholder, not the block that belongs here
            plugin.messages().reply(sender, "admin.block.waiting");
            return;
        }
        if (listed && zone.blockCount() == 1) {
            plugin.messages().reply(sender, "admin.block.last", "%zone%", zone.id());
            return;
        }
        YamlConfiguration cfg = readConfig(sender);
        if (cfg == null) {
            return;
        }
        if (!inFile(sender, cfg, zone)) {
            return;
        }
        ConfigurationSection blocks = cfg.getConfigurationSection("zones." + zone.id() + ".blocks");
        if (listed) {
            // however the admin spelled it: STONE, stone or minecraft:stone
            for (String name : List.copyOf(blocks.getKeys(false))) {
                if (Zone.material(name) == type) {
                    blocks.set(name, null);
                }
            }
        } else {
            // it may be in the file already, with options that weren't reloaded yet
            String written = blocks.getKeys(false).stream().filter(name -> Zone.material(name) == type)
                    .findFirst().orElse(key);
            if (!blocks.isConfigurationSection(written)) {
                blocks.createSection(written);
            }
            if (seconds > 0) {
                blocks.set(written + ".regen-seconds", seconds);
            }
        }
        if (!writeConfig(sender, cfg)) {
            return;
        }
        if (listed) {
            plugin.messages().reply(sender, "admin.block.removed", "%zone%", zone.id(), "%block%", key);
        } else {
            plugin.messages().reply(sender, "admin.block.added", "%zone%", zone.id(), "%block%", key);
        }
    }

    private void delete(CommandSender sender, String[] args) {
        if (args.length < 2) {
            plugin.messages().reply(sender, "admin.delete.usage");
            return;
        }
        Zone zone = zone(sender, args[1]);
        if (zone == null) {
            return;
        }
        if (args.length < 3 || !args[2].equalsIgnoreCase("confirm")) {
            plugin.messages().reply(sender, "admin.delete.confirm", "%zone%", zone.id());
            return;
        }
        YamlConfiguration cfg = readConfig(sender);
        if (cfg == null) {
            return;
        }
        if (!inFile(sender, cfg, zone)) {
            return;
        }
        cfg.set("zones." + zone.id(), null);
        // what is still waiting in unloaded chunks stays pending and returns on its timer
        int restored = plugin.regen().restoreZone(zone);
        if (writeConfig(sender, cfg)) {
            plugin.messages().reply(sender, "admin.delete.done", "%zone%", zone.id(),
                    "%count%", String.valueOf(restored));
        }
    }

    private void bypass(CommandSender sender) {
        Player player = player(sender);
        if (player == null) {
            return;
        }
        if (!RegenListener.mayEdit(player)) {
            plugin.messages().reply(player, "admin.bypass.not-editing");
        } else if (RegenListener.toggleEditing(player)) {
            plugin.messages().reply(player, "admin.bypass.editing");
        } else {
            plugin.messages().reply(player, "admin.bypass.testing");
        }
    }

    // Writes a zone from the stored corners into config.yml and loads it. The block list is seeded
    // from the block the admin is looking at, with require-mature set for crops.
    private void create(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            plugin.messages().reply(sender, "admin.create.players-only");
            return;
        }
        if (args.length < 2 || !ZONE_ID.matcher(args[1].toLowerCase(Locale.ROOT)).matches()) {
            plugin.messages().reply(sender, "admin.create.usage");
            return;
        }
        String id = args[1].toLowerCase(Locale.ROOT);
        YamlConfiguration cfg = readConfig(sender);
        if (cfg == null) {
            return;
        }
        ConfigurationSection zones = cfg.getConfigurationSection("zones");
        if (zones != null && zones.getKeys(false).stream().anyMatch(id::equalsIgnoreCase)) {
            plugin.messages().reply(sender, "admin.create.exists", "%zone%", id);
            return;
        }
        Location a = pos1.get(player.getUniqueId());
        Location b = pos2.get(player.getUniqueId());
        if (a == null || b == null) {
            plugin.messages().reply(sender, "admin.create.no-corners");
            return;
        }
        if (a.getWorld() == null || !a.getWorld().equals(b.getWorld())) {
            plugin.messages().reply(sender, "admin.create.different-worlds");
            return;
        }
        Block looking = player.getTargetBlockExact(6);
        if (looking == null || looking.getType().isAir() || !looking.getType().isSolid()
                && !(looking.getBlockData() instanceof org.bukkit.block.data.Ageable)) {
            plugin.messages().reply(sender, "admin.create.no-target");
            return;
        }
        int seconds = 45;
        if (args.length >= 3) {
            try {
                seconds = Math.max(1, Integer.parseInt(args[2]));
            } catch (NumberFormatException bad) {
                plugin.messages().reply(sender, "admin.create.bad-seconds");
                return;
            }
        }

        String base = "zones." + id;
        cfg.set(base + ".enabled", true);
        cfg.set(base + ".world", a.getWorld().getName());
        cfg.set(base + ".display-name", plugin.messages().get("zone-defaults.display-name", "%id%", id));
        setCorners(cfg, base, a, b);
        cfg.set(base + ".regen-seconds", seconds);
        String blockKey = looking.getType().getKey().toString();
        if (Zone.isCrop(looking.getType())) {
            cfg.set(base + ".blocks." + blockKey + ".require-mature", true);
        } else {
            cfg.createSection(base + ".blocks." + blockKey);
        }
        if (!writeConfig(sender, cfg)) {
            return;
        }
        plugin.messages().reply(sender, "admin.create.done", "%zone%", id, "%block%", blockKey,
                "%seconds%", String.valueOf(seconds));
        warnThin(sender, id, a, b);
        plugin.messages().reply(sender, "admin.create.hint", "%zone%", id);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pos1.remove(event.getPlayer().getUniqueId());
        pos2.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission("royalregen.admin")) {
            return ACTIONS.stream()
                    .filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && sender.hasPermission("royalregen.admin")
                && ZONE_ACTIONS.contains(args[0].toLowerCase(Locale.ROOT))) {
            return plugin.zones().stream().map(Zone::id)
                    .filter(s -> s.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        return List.of();
    }
}
