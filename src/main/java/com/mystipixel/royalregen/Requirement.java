package com.mystipixel.royalregen;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Something a player needs before they can harvest: every part that is set has to hold.
 *
 * @param tools      ids any of which will do ({@code minecraft:iron_pickaxe}, {@code ecoitems:drill}), or
 *                   null for no tool requirement
 * @param permission or null
 * @param condition  a placeholder comparison, or null
 * @param unusable   the entry had a mistake in it. Nobody meets it, so a typo can't open the good ore.
 * @param message    what a refused player is told, null for the default, empty for nothing
 */
public record Requirement(Set<String> tools, String permission, Condition condition, boolean unusable,
                          String message) {

    /** {@code left} and {@code right} may hold placeholders. */
    public record Condition(String left, String operator, String right) {

        private static final Pattern TEXT = Pattern.compile("(.+?)\\s*(>=|<=|==|!=|=|>|<)\\s*(.+)");
        private static final Pattern NUMBER = Pattern.compile("-?[\\d,]*\\.?\\d+");

        static Condition parse(String text) {
            Matcher m = TEXT.matcher(text.strip());
            return m.matches() ? new Condition(m.group(1), m.group(2), m.group(3)) : null;
        }

        boolean holds(UnaryOperator<String> placeholders) {
            String a = placeholders.apply(left).strip();
            String b = placeholders.apply(right).strip();
            if (operator.equals("!=")) {
                return !same(a, b);
            }
            if (operator.equals("=") || operator.equals("==")) {
                return same(a, b);
            }
            Double x = number(a);
            Double y = number(b);
            if (x == null || y == null) {
                return false;                   // a placeholder nothing filled in
            }
            return switch (operator) {
                case ">=" -> x >= y;
                case "<=" -> x <= y;
                case ">" -> x > y;
                default -> x < y;
            };
        }

        private static boolean same(String a, String b) {
            Double x = number(a);
            Double y = number(b);
            return x != null && y != null ? x.equals(y) : a.equalsIgnoreCase(b);
        }

        // 1,250 is how some plugins show a number
        private static Double number(String text) {
            return NUMBER.matcher(text).matches() ? Double.valueOf(text.replace(",", "")) : null;
        }
    }

    /** Read a {@code require:} setting: one entry, or a list of them. */
    static List<Requirement> load(ConfigurationSection sec, String where, boolean placeholderApi, Logger logger) {
        List<Map<?, ?>> rows = new ArrayList<>();
        if (sec.isConfigurationSection("require")) {
            rows.add(sec.getConfigurationSection("require").getValues(false));
        } else if (sec.isList("require")) {
            rows.addAll(sec.getMapList("require"));
            if (rows.size() < sec.getList("require", List.of()).size()) {
                logger.warning(where + "require has an entry that isn't tool:, permission: or condition:. Nobody"
                        + " can harvest it until that is fixed.");
                rows.add(Map.of("tool", List.of()));
            }
        } else if (sec.isSet("require")) {
            logger.warning(where + "require needs tool:, permission: or condition: under it. Nobody can harvest"
                    + " it until that is fixed.");
            return List.of(new Requirement(null, null, null, true, null));
        }
        List<Requirement> out = new ArrayList<>();
        for (Map<?, ?> row : rows) {
            out.add(fromRow(row, where, placeholderApi, logger));
        }
        return List.copyOf(out);
    }

    private static Requirement fromRow(Map<?, ?> row, String where, boolean placeholderApi, Logger logger) {
        String problem = null;
        for (Object key : row.keySet()) {
            if (!Set.of("tool", "permission", "condition", "message").contains(String.valueOf(key))) {
                problem = "'" + key + "' isn't tool, permission, condition or message";
            }
        }
        Set<String> tools = null;
        if (row.containsKey("tool")) {
            tools = new HashSet<>();
            Object raw = row.get("tool");
            for (Object name : raw instanceof List<?> list ? list : raw == null ? List.of() : List.of(raw)) {
                Set<String> ids = tool(String.valueOf(name).strip().toLowerCase(Locale.ROOT));
                if (ids.isEmpty()) {
                    logger.warning(where + "require tool '" + name + "' isn't a tool type, an item or an"
                            + " ecoitems: id, ignoring it.");
                }
                tools.addAll(ids);
            }
            if (tools.isEmpty()) {
                problem = "it names no usable tool";
            }
        }
        String permission = row.get("permission") == null ? null : row.get("permission").toString().strip();
        if (row.containsKey("permission") && (permission == null || permission.isEmpty())) {
            problem = "its permission is empty";
        }
        Condition condition = null;
        if (row.containsKey("condition")) {
            condition = Condition.parse(String.valueOf(row.get("condition")));
            if (condition == null) {
                problem = "'" + row.get("condition") + "' isn't a comparison such as \"%level% >= 10\"";
            } else if (!placeholderApi) {
                problem = "a condition needs PlaceholderAPI installed";
            }
        }
        if (problem == null && tools == null && permission == null && condition == null) {
            problem = "it has no tool, permission or condition";
        }
        if (problem != null) {
            logger.warning(where + "require: " + problem + ". Nobody can harvest it until that is fixed.");
        }
        Object message = row.get("message");
        return new Requirement(tools == null ? null : Set.copyOf(tools), permission, condition, problem != null,
                message == null ? null : message.toString());
    }

    // pickaxe, #minecraft:pickaxes, minecraft:iron_pickaxe or ecoitems:drill
    private static Set<String> tool(String name) {
        if (name.startsWith("#")) {
            return tagged(name.substring(1));
        }
        if (name.contains(":") && !name.startsWith("minecraft:")) {
            return name.startsWith("ecoitems:") ? Set.of(name) : Set.of();
        }
        Material material = Zone.material(name);
        if (material != null && material.isItem() && !material.isAir()) {
            return Set.of(material.getKey().toString());
        }
        return tagged("minecraft:" + name + "s");
    }

    private static Set<String> tagged(String key) {
        NamespacedKey at = NamespacedKey.fromString(key);
        Tag<Material> tag = at == null ? null : Bukkit.getTag(Tag.REGISTRY_ITEMS, at, Material.class);
        Set<String> ids = new HashSet<>();
        if (tag != null) {
            tag.getValues().forEach(material -> ids.add(material.getKey().toString()));
        }
        return ids;
    }

    /**
     * @param toolId  the held item's id, as {@link Brush#toolId}
     * @param itemKey the held item's vanilla key, so an EcoItem pickaxe still is a pickaxe
     */
    boolean met(String toolId, String itemKey, Predicate<String> hasPermission, UnaryOperator<String> placeholders) {
        return !unusable
                && (tools == null || tools.contains(toolId) || tools.contains(itemKey))
                && (permission == null || hasPermission.test(permission))
                && (condition == null || condition.holds(placeholders));
    }
}
