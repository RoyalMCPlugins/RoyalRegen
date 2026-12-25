package com.mystipixel.royalregen;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One entry of a block's {@code drops:} list, rolled on its own.
 *
 * @param item     the vanilla item, or null
 * @param external an item of another plugin, such as {@code ecoitems:ruby}, or null
 * @param chance   percent, 0-100
 * @param fortune  whether the Fortune enchantment multiplies the amount, as it does for ores
 * @param commands console commands, run once each on a hit
 */
public record ZoneDrop(Material item, String external, Range amount, double chance, boolean fortune,
                       List<String> commands, Range xp) {

    /** The list entry that stands for the block's normal drops. */
    static final String VANILLA = "vanilla";

    /** Inclusive on both ends. */
    public record Range(int min, int max) {

        static final Range NONE = new Range(0, 0);
        static final Range ONE = new Range(1, 1);
        private static final Pattern TEXT = Pattern.compile("(\\d{1,6})(?:\\s*-\\s*(\\d{1,6}))?");

        /** {@code 3} or {@code 1-3}, or null when it is neither. */
        static Range parse(Object raw) {
            Matcher m = TEXT.matcher(String.valueOf(raw).strip());
            if (!m.matches()) {
                return null;
            }
            int a = Integer.parseInt(m.group(1));
            int b = m.group(2) == null ? a : Integer.parseInt(m.group(2));
            return new Range(Math.min(a, b), Math.max(a, b));
        }

        /** {@code roll} is uniform in [0, 1). */
        int pick(double roll) {
            return min + (int) (roll * (max - min + 1));
        }
    }

    /**
     * The amount multiplier ores use: level 3 gives x1 to x4, with x1 twice as likely as any other.
     * {@code roll} is uniform in [0, 1).
     */
    static int fortuneMultiplier(int level, double roll) {
        return level <= 0 ? 1 : Math.max(1, (int) (roll * (level + 2)));
    }

    /** The list as written, or null for an entry that can't be used (a reason is logged). */
    static ZoneDrop load(Object raw, String where, Logger logger) {
        return raw instanceof Map<?, ?> row ? fromRow(row, where, logger)
                : raw == null ? null : fromLine(raw.toString(), where, logger);
    }

    // ITEM, ITEM:2, minecraft:item:1-3 or ecoitems:ruby:2
    private static ZoneDrop fromLine(String line, String where, Logger logger) {
        if (line.isBlank()) {
            return null;
        }
        String[] parts = line.strip().replaceFirst("(?i)^minecraft:", "").split(":");
        boolean external = parts.length > 1 && vanillaItem(parts[0]) == null && !parts[1].isBlank()
                && Range.parse(parts[1]) == null;
        String name = external ? parts[0].strip() + ":" + parts[1].strip() : parts[0].strip();
        int at = external ? 2 : 1;
        Range amount = Range.ONE;
        if (parts.length > at) {
            amount = Range.parse(parts[at]);
            if (amount == null || amount.max() == 0) {
                logger.warning(where + "bad amount in '" + line + "', using 1.");
                amount = Range.ONE;
            }
        }
        return item(name, amount, 100, false, List.of(), Range.NONE, where, logger);
    }

    private static ZoneDrop fromRow(Map<?, ?> row, String where, Logger logger) {
        List<String> commands = new ArrayList<>();
        Object rawCommands = row.get("commands");
        for (Object line : rawCommands instanceof List<?> list ? list
                : rawCommands == null ? List.of() : List.of(rawCommands)) {
            if (line != null && !line.toString().isBlank()) {
                commands.add(line.toString().strip());
            }
        }
        if (!row.containsKey("item") && !row.containsKey("xp") && commands.isEmpty()) {
            // "wheat: 1" is a section to YAML, not a line
            logger.warning(where + "drop " + row + " has no item, xp or commands, ignoring it. A plain drop is"
                    + " ITEM:amount with no space after the colon.");
            return null;
        }
        double chance = 100;
        if (row.containsKey("chance")) {
            if (!(row.get("chance") instanceof Number number)) {
                logger.warning(where + "drop chance '" + row.get("chance") + "' isn't a number, ignoring that"
                        + " drop.");
                return null;
            }
            chance = Math.max(0, Math.min(100, number.doubleValue()));
            if (chance != number.doubleValue()) {
                logger.warning(where + "drop chance " + number + " is outside 0-100, using " + chance + ".");
            }
        }
        Range amount = range(row, "amount", Range.ONE, where, logger);
        Range xp = range(row, "xp", Range.NONE, where, logger);
        boolean fortune = Boolean.TRUE.equals(row.get("fortune"));
        if (!row.containsKey("item")) {
            return new ZoneDrop(null, null, amount, chance, fortune, List.copyOf(commands), xp);
        }
        return item(String.valueOf(row.get("item")).strip(), amount, chance, fortune, List.copyOf(commands), xp,
                where, logger);
    }

    private static Range range(Map<?, ?> row, String key, Range fallback, String where, Logger logger) {
        if (!row.containsKey(key)) {
            return fallback;
        }
        Range range = Range.parse(row.get(key));
        if (range == null) {
            logger.warning(where + "drop " + key + " '" + row.get(key) + "' isn't a number or a range such as"
                    + " 1-3, using " + fallback.min() + ".");
            return fallback;
        }
        return range;
    }

    private static ZoneDrop item(String name, Range amount, double chance, boolean fortune, List<String> commands,
                                 Range xp, String where, Logger logger) {
        String plain = name.replaceFirst("(?i)^minecraft:", "");
        if (plain.contains(":")) {
            return new ZoneDrop(null, plain.toLowerCase(Locale.ROOT), amount, chance, fortune, commands, xp);
        }
        Material material = vanillaItem(plain);
        if (material == null) {
            logger.warning(where + "drop '" + name + "' isn't an item, ignoring it.");
            return null;
        }
        return new ZoneDrop(material, null, amount, chance, fortune, commands, xp);
    }

    private static Material vanillaItem(String name) {
        Material material = Material.matchMaterial(name.strip().toUpperCase(Locale.ROOT));
        return material == null || !material.isItem() || material.isAir() ? null : material;
    }
}
