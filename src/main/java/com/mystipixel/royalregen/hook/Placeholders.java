package com.mystipixel.royalregen.hook;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.entity.Player;

/** Only touched when PlaceholderAPI is installed. */
public final class Placeholders {

    private Placeholders() {
    }

    public static String fill(Player player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }
}
