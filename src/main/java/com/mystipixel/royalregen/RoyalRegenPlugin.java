package com.mystipixel.royalregen;

import com.mystipixel.royalcommon.config.MissingKeys;
import com.mystipixel.royalcommon.config.BadYamlException;
import com.mystipixel.royalcommon.config.ConfigFile;
import com.mystipixel.royalcommon.config.Yaml;
import com.mystipixel.royalcommon.util.StartupLock;
import com.mystipixel.royalregen.command.RoyalRegenCommand;
import com.mystipixel.royalregen.message.MessageManager;
import com.mystipixel.royalregen.discovery.DiscoveryService;
import com.mystipixel.royalregen.hook.ExternalItems;
import com.mystipixel.royalregen.hook.RegenPlaceholders;
import com.mystipixel.royalregen.util.DataFiles;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SimplePie;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Blocks in defined zones can be harvested and come back on a timer. Standalone: no dependency on
 * the rest of the suite.
 */
public final class RoyalRegenPlugin extends JavaPlugin {

    // identifies the plugin's bStats project, so it is not configurable
    private static final int BSTATS_PLUGIN_ID = 33889;

    // replaced as a whole, never changed in place: other plugins may ask from another thread
    private volatile List<Zone> zones = List.of();
    private volatile ZoneIndex index = ZoneIndex.of(List.of());
    private RegenService regen;
    private MessageManager messages;
    private DiscoveryService discovery;
    private boolean overrideProtection;
    private ConfigFile config;
    private StartupLock lock;
    // what getConfig() answers: config.yml, or its last working copy when it doesn't parse at startup
    private YamlConfiguration active = new YamlConfiguration();
    private String configProblem;

    @Override
    public void onEnable() {
        this.config = ConfigFile.of(this, "config.yml").noDefaultsUnder("zones").build();
        this.lock = new StartupLock(this);
        this.messages = new MessageManager(this);
        this.regen = new RegenService(this);
        this.discovery = new DiscoveryService(this);
        loadAtStartup();

        RegenListener listener = new RegenListener(this);
        getServer().getPluginManager().registerEvents(listener, this);
        listener.guardCushions();
        getServer().getPluginManager().registerEvents(new ZoneGuardListener(this, listener), this);
        getServer().getPluginManager().registerEvents(new BrokenConfigListener(this), this);

        RoyalRegenCommand command = new RoyalRegenCommand(this);
        if (getCommand("royalregen") != null) {
            getCommand("royalregen").setExecutor(command);
            getCommand("royalregen").setTabCompleter(command);
        }
        getServer().getPluginManager().registerEvents(command, this);

        // once a second is plenty for regen delays of tens of seconds
        getServer().getScheduler().runTaskTimer(this, regen::tick, 20L, 20L);

        // crash safety: recover what an unclean shutdown left, then write behind on change
        java.io.File pendingFile = new File(getDataFolder(), "pending.yml");
        regen.loadPending(pendingFile);
        getServer().getScheduler().runTaskTimer(this, regen::savePendingIfDirty, 100L, 100L);
        // not on a config that can't be read: it may have named another storage
        if (!lock.isLocked()) {
            discovery.start();
        }

        setupMetrics();
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new RegenPlaceholders(this).register();
        }

        if (configProblem != null && !lock.isLocked()) {
            getLogger().severe("RoyalRegen enabled with " + zones.size() + " zone(s) from the last config that"
                    + " worked. Fix config.yml and run /royalregen reload.");
        } else if (zones.isEmpty() && !lock.isLocked()) {
            // the shipped config's zones are disabled examples
            getLogger().info("RoyalRegen enabled, no zones active yet. Set the corners of a zone in "
                    + "config.yml, flip enabled: true, then /royalregen reload.");
        } else if (!lock.isLocked()) {
            getLogger().info("RoyalRegen enabled: " + zones.size() + " zone(s).");
        }
    }

    @Override
    public void onDisable() {
        if (regen != null) {
            int restored = regen.restoreAll();
            if (restored > 0) {
                getLogger().info("Restored " + restored + " harvested block(s) before shutdown.");
            }
            // only restores for unloaded worlds are left; this keeps them for the next start
            regen.closePending();
        }
        if (discovery != null) {
            discovery.close();          // last: a database that doesn't answer makes it wait
        }
    }

    // owners opt out globally in plugins/bStats/config.yml
    private void setupMetrics() {
        Metrics metrics = new Metrics(this, BSTATS_PLUGIN_ID);
        metrics.addCustomChart(new SimplePie("zone_count", () -> String.valueOf(zones.size())));
        // tells installed-but-unconfigured apart from in use
        metrics.addCustomChart(new SimplePie("configured", () -> String.valueOf(!zones.isEmpty())));
        metrics.addCustomChart(new SimplePie("discovery_used",
                () -> String.valueOf(zones.stream().anyMatch(Zone::announce))));
    }

    /**
     * Re-read messages.yml and the zones, for /royalregen reload. Both files are checked first: if either
     * doesn't parse, neither is reloaded and the names of the broken files are returned; null on success.
     */
    public String reloadAll() {
        List<String> broken = new ArrayList<>();
        for (String name : List.of("config.yml", "messages.yml")) {
            File file = new File(getDataFolder(), name);
            String error = name.equals("config.yml") && file.length() == 0 ? "config.yml is missing or empty"
                    : Yaml.problem(file, name);
            if (error != null) {
                broken.add(name);
                getLogger().severe(error + ". Nothing was reloaded; the " + zones.size()
                        + " zone(s) already loaded stay as they were. Fix it and run /royalregen reload.");
            }
        }
        if (!broken.isEmpty()) {
            return String.join(", ", broken);
        }
        messages.reload();
        if (reloadZones() != null) {
            return "config.yml";
        }
        discovery.start();              // does nothing unless the config was unreadable until now
        return null;
    }

    /**
     * Re-read the zones. Invalid entries are skipped with a reason rather than being fatal. If config.yml
     * itself can't be read, nothing changes: the zones already loaded stay protected and regenerating, and
     * the problem is returned (and logged) instead of null.
     */
    public String reloadZones() {
        // reload() would take a missing file for a new install, and open every zone
        if (!config.file().isFile()) {
            return "config.yml is missing";
        }
        ConfigFile.Reload reload = config.reload();
        if (!reload.ok()) {
            return reload.problem();
        }
        useConfig();
        return null;
    }

    // A config that doesn't parse must not leave the zones open: their protection is often switched off in
    // favour of this plugin. So it runs on the last copy that worked, and without one it locks the worlds
    // the broken file names.
    private void loadAtStartup() {
        try {
            config.load();
            MissingKeys.in(config).applyAndLog();   // never the example zones: see noDefaultsUnder
            useConfig();
        } catch (BadYamlException broken) {
            configProblem = broken.getMessage();
            getLogger().severe(configProblem);
            try {
                if (lastGood().isFile()) {
                    active = Yaml.parse(lastGood(), LAST_GOOD);
                    readZones();
                    return;
                }
            } catch (BadYamlException alsoBroken) {
                getLogger().severe(alsoBroken.getMessage());
            }
            Set<String> worlds = worldsIn(config.file());
            lock.lock(configProblem + (worlds.isEmpty()
                    ? ". It names no world either, so NOTHING is protected until it is fixed"
                    : ". Nobody can build or break in " + String.join(", ", worlds)));
            zones = worlds.stream().map(Zone::closed).toList();
            index = ZoneIndex.of(zones);
        }
    }

    private void useConfig() {
        active = config.yaml();
        configProblem = null;
        lock.unlock();
        readZones();
        try {
            String text = read(config.file());
            if (!lastGood().isFile() || !text.equals(read(lastGood()))) {
                DataFiles.write(lastGood(), text);
            }
        } catch (IOException e) {
            getLogger().warning("Could not keep a copy of the working config.yml: " + e.getMessage());
        }
    }

    // Files.readString refuses a file that isn't valid UTF-8, which Bukkit loads happily
    private static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static final String LAST_GOOD = "config.last-good.yml";

    private File lastGood() {
        return new File(getDataFolder(), LAST_GOOD);
    }

    private static final Pattern COMMENT = Pattern.compile("(?m)(^|\\s)#.*$");
    private static final Pattern WORLD = Pattern.compile("(?m)[\\s{,][\"']?world[\"']?:\\s*[\"']?([^\"',}\\r\\n]+)");

    /** The worlds a config that doesn't parse mentions, as far as its text can tell. */
    static Set<String> worldsIn(File file) {
        Set<String> worlds = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try {
            Matcher m = WORLD.matcher(COMMENT.matcher(read(file)).replaceAll(""));
            while (m.find()) {
                worlds.add(m.group(1).strip());
            }
        } catch (IOException unreadable) {
            return Set.of();
        }
        return worlds;
    }

    /** Why config.yml could not be used at startup, or null when it is in use. */
    public String configProblem() {
        return configProblem;
    }

    @Override
    public @NotNull FileConfiguration getConfig() {
        return active;
    }

    private void readZones() {
        overrideProtection = getConfig().getBoolean("override-protection", false);
        ConfigurationSection section = getConfig().getConfigurationSection("zones");
        if (section == null) {
            zones = List.of();
            index = ZoneIndex.of(zones);
            getLogger().warning("No 'zones:' section in config.yml, nothing will regenerate.");
            return;
        }
        String explosionSetting = getConfig().getString("explosions");
        Zone.Explosions explosions = Zone.Explosions.parse(explosionSetting, Zone.Explosions.PROTECT);
        if (explosions == null) {
            getLogger().warning("explosions '" + explosionSetting + "' isn't protect or harvest, using protect.");
            explosions = Zone.Explosions.PROTECT;
        }
        Zone.Defaults defaults = new Zone.Defaults(messages.get("zone-defaults.display-name"),
                messages.get("zone-defaults.discovery-title"), messages.get("zone-defaults.discovery-subtitle"));
        List<Zone> loaded = new ArrayList<>();
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null || !entry.getBoolean("enabled", true)) {
                continue;
            }
            Zone zone = Zone.load(id, entry, defaults, explosions, getLogger());
            if (zone != null) {
                loaded.add(zone);
            }
        }
        zones = List.copyOf(loaded);
        checkExternalItems();
        index = ZoneIndex.of(zones);
        String warning = overrideIgnoredWarning(overrideProtection, zones);
        if (warning != null) {
            getLogger().warning(warning);
        }
    }

    static String overrideIgnoredWarning(boolean overrideProtection, List<Zone> zones) {
        if (!overrideProtection) {
            return null;
        }
        List<String> ids = zones.stream().filter(Zone::wholeWorld).map(Zone::id).toList();
        if (ids.isEmpty()) {
            return null;
        }
        return "override-protection is true, but it is ignored for whole-world zone(s) " + String.join(", ", ids)
                + ". A zone without min and max covers islands, claims and minion fields, so breaks other"
                + " plugins cancel there stay cancelled. Give the zone corners, or open your protection"
                + " for it and set override-protection: false.";
    }

    /** The zone containing this block, or null. Where zones overlap, the first in config.yml. */
    public Zone zoneAt(Block block) {
        return index.at(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    /** The zone containing this location, or null. Doesn't load the chunk to find out. */
    public Zone zoneAt(Location location) {
        if (location.getWorld() == null) {
            return null;
        }
        return index.at(location.getWorld().getName(), location.getBlockX(), location.getBlockY(),
                location.getBlockZ());
    }

    public List<Zone> zones() {
        return zones;
    }

    /** Whether a harvest the world's protection cancelled is revived. See {@link RegenListener}. */
    public boolean overrideProtection() {
        return overrideProtection;
    }

    public RegenService regen() {
        return regen;
    }

    // ids nothing knew the last time a harvest asked, so the console hears of each once
    private final Set<String> unknownItems = new HashSet<>();

    /** An item of another plugin for a {@code drops:} entry, or null (logged) when there is none. */
    ItemStack externalItem(String id) {
        ItemStack item = ExternalItems.create(id);
        if (item == null && unknownItems.add(id)) {
            getLogger().warning("Drop '" + id + "' isn't an item any installed plugin knows, so it drops nothing."
                    + " EcoItems ids are written ecoitems:<id>.");
        }
        return item;
    }

    // other plugins finish registering their items a moment after the server has started
    private void checkExternalItems() {
        unknownItems.clear();
        getServer().getScheduler().runTaskLater(this, () -> zones.stream().flatMap(zone -> zone.blocks().stream()
                .flatMap(block -> zone.rule(block).drops().stream())).map(ZoneDrop::external)
                .filter(Objects::nonNull).distinct().forEach(this::externalItem), 100L);
    }

    public DiscoveryService discovery() {
        return discovery;
    }

    public MessageManager messages() {
        return messages;
    }
}
