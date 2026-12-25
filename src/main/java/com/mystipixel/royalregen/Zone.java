package com.mystipixel.royalregen;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.Brushable;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * A cuboid where listed blocks may be harvested and then come back. Only the listed blocks are
 * breakable; everything else is left to the world's protection.
 */
public final class Zone {

    /**
     * What one harvestable block gives, and the conditions on taking it.
     *
     * @param drops         rolled on every harvest, on top of the vanilla drops or instead of them
     * @param replaceDrops  whether {@code drops} stands in for the vanilla ones; with an empty list the
     *                      block gives nothing
     * @param requireMature refuses an unripe plant; defaults on for crops only (see {@link #isCrop})
     * @param requireLeaves logs only: refuses a log that is not part of a living tree
     * @param regenMillis   how long this block takes to come back; defaults to the zone's timer
     * @param fell          logs only: harvesting one brings the connected tree down over several ticks
     * @param placeholder   block shown until it returns (bedrock in a mine), or null for empty.
     *                      Crops ignore it.
     * @param brush         suspicious sand and gravel only: the brush payout, or null for none
     * @param requirements  what the player needs, the zone's first and then the block's own
     */
    public record Rule(List<ZoneDrop> drops, boolean replaceDrops, boolean requireMature, boolean requireLeaves,
                       long regenMillis, boolean fell, Material placeholder, Brush brush,
                       List<Requirement> requirements) {
    }

    private final String id;
    private final String world;
    private final boolean wholeWorld;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;
    private final long regenMillis;
    private final Map<Material, Rule> rules;
    private final String displayName;
    private final boolean announce;
    private final String discoveryTitle;
    private final String discoverySubtitle;
    private final Explosions explosions;
    private final String denyMessage;
    private final Extras extras;

    /** Optional behaviour on return: blocks that take each other's place, and an effect (or null). */
    record Extras(Map<Material, OreMix> mixes, ReturnEffect effect) {
        static final Extras NONE = new Extras(Map.of(), null);
    }

    /**
     * What an explosion does to the zone's blocks.
     * PROTECT: nothing; every zone block is taken out of the blast.
     * HARVEST: harvestable blocks the blast reaches are taken without drops and come back on their
     * timer, as a break would; everything else is still taken out of the blast.
     */
    public enum Explosions {
        PROTECT, HARVEST;

        /** The mode a config value names, {@code fallback} when unset, or null when it names none. */
        public static Explosions parse(String raw, Explosions fallback) {
            if (raw == null || raw.isBlank()) {
                return fallback;
            }
            for (Explosions mode : values()) {
                if (mode.name().equalsIgnoreCase(raw.strip())) {
                    return mode;
                }
            }
            return null;
        }
    }

    Zone(String id, String world, boolean wholeWorld,
                 int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                 long regenMillis, Map<Material, Rule> rules, String displayName, boolean announce,
                 String discoveryTitle, String discoverySubtitle) {
        this(id, world, wholeWorld, minX, minY, minZ, maxX, maxY, maxZ, regenMillis, rules, displayName,
                announce, discoveryTitle, discoverySubtitle, Explosions.PROTECT, null);
    }

    Zone(String id, String world, boolean wholeWorld,
                 int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                 long regenMillis, Map<Material, Rule> rules, String displayName, boolean announce,
                 String discoveryTitle, String discoverySubtitle, Explosions explosions, String denyMessage) {
        this(id, world, wholeWorld, minX, minY, minZ, maxX, maxY, maxZ, regenMillis, rules, displayName,
                announce, discoveryTitle, discoverySubtitle, explosions, denyMessage, Extras.NONE);
    }

    private Zone(String id, String world, boolean wholeWorld,
                 int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                 long regenMillis, Map<Material, Rule> rules, String displayName, boolean announce,
                 String discoveryTitle, String discoverySubtitle, Explosions explosions, String denyMessage,
                 Extras extras) {
        this.id = id;
        this.world = world;
        this.wholeWorld = wholeWorld;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.regenMillis = regenMillis;
        this.rules = rules;
        this.displayName = displayName;
        this.announce = announce;
        this.discoveryTitle = discoveryTitle;
        this.discoverySubtitle = discoverySubtitle;
        this.explosions = explosions;
        this.denyMessage = denyMessage;
        this.extras = extras;
    }

    /** A whole world with nothing harvestable, for one whose zones could not be read. */
    static Zone closed(String world) {
        return new Zone(world, world, true, 0, 0, 0, 0, 0, 0, 1000L, Map.of(), world, false, "", "");
    }

    /** Text for a zone that leaves it out of config.yml: {@code %id%} and {@code %name%} templates. */
    public record Defaults(String displayName, String discoveryTitle, String discoverySubtitle) {
    }

    /**
     * Read one zone, or null (with a reason logged) if it can't produce a usable one.
     * {@code explosionDefault} is the top-level {@code explosions:} setting, for a zone without its own.
     */
    public static Zone load(String id, ConfigurationSection sec, Defaults defaults, Explosions explosionDefault,
                            Logger logger) {
        String world = sec.getString("world", "");
        if (world.isBlank()) {
            logger.warning("Zone '" + id + "' has no world, skipping it.");
            return null;
        }
        // No corners means the whole world: fine for crops, but logs and stone need corners or
        // players could harvest the map itself.
        ConfigurationSection min = sec.getConfigurationSection("min");
        ConfigurationSection max = sec.getConfigurationSection("max");
        boolean wholeWorld = min == null && max == null;
        if (!wholeWorld && (min == null || max == null)) {
            logger.warning("Zone '" + id + "' has only one corner. Give it both, or neither for the"
                    + " whole world. Skipping it.");
            return null;
        }
        ConfigurationSection blocks = sec.getConfigurationSection("blocks");
        if (blocks == null || blocks.getKeys(false).isEmpty()) {
            logger.warning("Zone '" + id + "' lists no blocks, so nothing in it could be harvested"
                    + ", skipping it.");
            return null;
        }

        long zoneMillis = millis(sec, 45_000L, id, logger);
        Material zonePlaceholder = placeholder(sec.getString("placeholder"), null, id, logger);

        boolean placeholderApi = Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI");
        List<Requirement> forZone = Requirement.load(sec, "Zone '" + id + "': ", placeholderApi, logger);

        Map<Material, Rule> rules = new LinkedHashMap<>();
        for (String key : blocks.getKeys(false)) {
            Material material = material(key);
            if (material == null || !material.isBlock()) {
                logger.warning("Zone '" + id + "': '" + key + "' isn't a block, ignoring it.");
                continue;
            }
            ConfigurationSection rule = blocks.getConfigurationSection(key);
            List<ZoneDrop> drops = new ArrayList<>();
            boolean replaceDrops = false;
            if (rule != null && rule.isList("drops")) {
                List<?> written = rule.getList("drops", List.of());
                boolean vanilla = false;
                boolean air = false;
                for (Object raw : written) {
                    if (raw instanceof String line && line.strip().equalsIgnoreCase(ZoneDrop.VANILLA)) {
                        vanilla = true;
                        continue;
                    }
                    if (raw instanceof String line && line.strip().matches("(?i)(minecraft:)?air(:.*)?")) {
                        air = true;                 // an older way to write []
                        continue;
                    }
                    ZoneDrop drop = ZoneDrop.load(raw, "Zone '" + id + "' " + key + ": ", logger);
                    if (drop != null) {
                        drops.add(drop);
                    }
                }
                // [] means no drops; a list with only mistakes in it keeps the vanilla ones
                replaceDrops = !vanilla && (written.isEmpty() || air || !drops.isEmpty());
            }
            boolean mature = rule == null
                    ? isCrop(material)
                    : rule.getBoolean("require-mature", isCrop(material));
            boolean leaves = rule != null && rule.getBoolean("require-leaves", false);
            long ruleMillis = rule != null ? millis(rule, zoneMillis, id, logger) : zoneMillis;
            boolean fell = rule != null && rule.getBoolean("fell", false);
            Material placeholder = rule != null && rule.contains("placeholder")
                    ? placeholder(rule.getString("placeholder"), null, id, logger)
                    : zonePlaceholder;
            Brush brush = null;
            if (rule != null && rule.contains("brush")) {
                if (material.createBlockData() instanceof Brushable) {
                    brush = Brush.load(rule.getConfigurationSection("brush"), id, key, logger);
                } else {
                    logger.warning("Zone '" + id + "': '" + key + "' can't be brushed, ignoring its"
                            + " brush section.");
                }
            }
            List<Requirement> requirements = new ArrayList<>(forZone);
            if (rule != null) {
                requirements.addAll(Requirement.load(rule, "Zone '" + id + "' " + key + ": ", placeholderApi, logger));
            }
            rules.put(material, new Rule(List.copyOf(drops), replaceDrops, mature, leaves, ruleMillis, fell, placeholder,
                    brush, List.copyOf(requirements)));
        }
        if (rules.isEmpty()) {
            logger.warning("Zone '" + id + "' had no usable blocks, skipping it.");
            return null;
        }

        String display = sec.getString("display-name", defaults.displayName().replace("%id%", id));
        ConfigurationSection disc = sec.getConfigurationSection("discovery");
        boolean announce = disc == null || disc.getBoolean("enabled", true);
        String defaultTitle = defaults.discoveryTitle().replace("%id%", id).replace("%name%", display);
        String defaultSubtitle = defaults.discoverySubtitle().replace("%id%", id).replace("%name%", display);
        String title = disc != null ? disc.getString("title", defaultTitle) : defaultTitle;
        String subtitle = disc != null ? disc.getString("subtitle", defaultSubtitle) : defaultSubtitle;
        Explosions explosions = Explosions.parse(sec.getString("explosions"), explosionDefault);
        if (explosions == null) {
            logger.warning("Zone '" + id + "': explosions '" + sec.getString("explosions") + "' isn't protect or"
                    + " harvest, using " + explosionDefault.name().toLowerCase(Locale.ROOT) + ".");
            explosions = explosionDefault;
        }
        // unset falls back to messages.yml; "" silences the refusal for this zone
        String denyMessage = sec.isString("deny-message") ? sec.getString("deny-message") : null;
        Extras extras = new Extras(OreMix.load(sec.getConfigurationSection("mixes"), id, rules.keySet(), logger),
                ReturnEffect.load(sec.getConfigurationSection("return-effect"), id, logger));
        if (wholeWorld) {
            return new Zone(id, world, true, 0, 0, 0, 0, 0, 0,
                    zoneMillis, rules, display, announce, title, subtitle, explosions, denyMessage, extras);
        }
        return new Zone(id, world, false,
                Math.min(min.getInt("x"), max.getInt("x")), Math.min(min.getInt("y"), max.getInt("y")),
                Math.min(min.getInt("z"), max.getInt("z")), Math.max(min.getInt("x"), max.getInt("x")),
                Math.max(min.getInt("y"), max.getInt("y")), Math.max(min.getInt("z"), max.getInt("z")),
                zoneMillis, rules, display, announce, title, subtitle, explosions, denyMessage, extras);
    }

    // "none" or "air" means no placeholder; unset falls back
    private static Material placeholder(String key, Material fallback, String zone, Logger logger) {
        if (key == null || key.isBlank()) {
            return fallback;
        }
        if (key.equalsIgnoreCase("none") || key.equalsIgnoreCase("air")) {
            return null;
        }
        Material material = material(key);
        if (material == null || !material.isBlock() || material.isAir()) {
            logger.warning("Zone '" + zone + "': placeholder '" + key + "' isn't a block, leaving harvested"
                    + " blocks empty instead.");
            return fallback;
        }
        return material;
    }

    // any number is accepted, so 1.5 means a second and a half
    private static long millis(ConfigurationSection sec, long fallback, String zone, Logger logger) {
        if (!sec.isSet("regen-seconds")) {
            return fallback;
        }
        Object raw = sec.get("regen-seconds");
        if (!(raw instanceof Number number)) {
            logger.warning("Zone '" + zone + "': regen-seconds '" + raw + "' isn't a number, using "
                    + (fallback / 1000.0) + "s.");
            return fallback;
        }
        return Math.max(1000L, Math.round(number.doubleValue() * 1000));
    }

    /**
     * Whether this block's age means ripeness. Stacked plants (sugar cane, cactus) are not crops:
     * their age counts toward the next block, so a ripe cane is usually at age 0.
     */
    public static boolean isCrop(Material material) {
        return Tag.CROPS.isTagged(material) || material == Material.NETHER_WART
                || material == Material.COCOA || material == Material.SWEET_BERRY_BUSH;
    }

    // accepts minecraft:potatoes or POTATOES; an uppercased namespaced key matches nothing
    public static Material material(String key) {
        String name = key.contains(":") ? key.substring(key.indexOf(':') + 1) : key;
        Material direct = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        return direct != null ? direct : Material.matchMaterial(key.toLowerCase(Locale.ROOT));
    }

    public boolean contains(Block block) {
        return contains(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    public boolean contains(String worldName, int x, int y, int z) {
        if (!worldName.equalsIgnoreCase(world)) {
            return false;
        }
        return wholeWorld || containsXyz(x, y, z);
    }

    // the corners only; the caller has matched the world
    boolean containsXyz(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(Location location) {
        if (location.getWorld() == null || !location.getWorld().getName().equalsIgnoreCase(world)) {
            return false;
        }
        if (wholeWorld) {
            return true;
        }
        return location.getBlockX() >= minX && location.getBlockX() <= maxX
                && location.getBlockY() >= minY && location.getBlockY() <= maxY
                && location.getBlockZ() >= minZ && location.getBlockZ() <= maxZ;
    }

    // a whole-world zone overlaps islands, claims and minion fields, so it never revives their cancels
    public boolean revivesCancelledBreaks(boolean overrideProtection) {
        return overrideProtection && !wholeWorld;
    }

    /** What this block comes back as: itself, unless it is in a mix. {@code roll} is uniform in [0, 1). */
    Material returning(Material harvested, double roll) {
        OreMix mix = extras.mixes().get(harvested);
        return mix == null ? harvested : mix.pick(roll);
    }

    /** The effect for a returning block, or null. */
    ReturnEffect returnEffect() {
        return extras.effect();
    }

    /** The rule for this block, or null when it isn't harvestable here. */
    public Rule rule(Material material) {
        return rules.get(material);
    }

    public String id() { return id; }
    public String world() { return world; }
    public int minX() { return minX; }
    public int minY() { return minY; }
    public int maxY() { return maxY; }
    /** The listed blocks, in config order. */
    public java.util.Set<Material> blocks() { return java.util.Collections.unmodifiableSet(rules.keySet()); }
    public int minZ() { return minZ; }
    public int maxX() { return maxX; }
    public int maxZ() { return maxZ; }
    public Explosions explosions() { return explosions; }
    /** This zone's own refusal text for unlisted blocks, or null to use messages.yml. */
    public String denyMessage() { return denyMessage; }
    public boolean wholeWorld() { return wholeWorld; }
    public long regenMillis() { return regenMillis; }
    public int blockCount() { return rules.size(); }
    public String displayName() { return displayName; }
    public boolean announce() { return announce; }
    public String discoveryTitle() { return discoveryTitle; }
    public String discoverySubtitle() { return discoverySubtitle; }
}
