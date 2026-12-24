package com.mystipixel.royalregen.hook;

import com.mystipixel.royalregen.RoyalRegenPlugin;
import com.mystipixel.royalregen.Zone;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/** {@code %royalregen_...%}. Only loaded when PlaceholderAPI is installed. */
public final class RegenPlaceholders extends PlaceholderExpansion {

    private final RoyalRegenPlugin plugin;

    public RegenPlaceholders(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "royalregen";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Mystipixel";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        return switch (params.toLowerCase(Locale.ROOT)) {
            case "zones_total" -> String.valueOf(plugin.discovery().discoverable());
            case "discovered" -> player == null ? "0"
                    : String.valueOf(plugin.discovery().discoveredCount(player.getUniqueId()));
            case "zone" -> {
                Zone zone = zoneOf(player);
                yield zone == null ? "" : zone.id();
            }
            case "zone_name" -> {
                Zone zone = zoneOf(player);
                yield zone == null ? "" : zone.displayName();
            }
            default -> null;
        };
    }

    private Zone zoneOf(Player player) {
        return player == null ? null : plugin.zoneAt(player.getLocation());
    }
}
