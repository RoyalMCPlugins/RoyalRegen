package com.mystipixel.royalregen.hook;

import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;

/** Items of other plugins by id, through eco's item lookup ({@code ecoitems:ruby}). Reflective: eco is optional. */
public final class ExternalItems {

    private ExternalItems() {
    }

    /** A new stack of one, or null when no plugin knows the id. */
    public static ItemStack create(String id) {
        Plugin eco = Bukkit.getPluginManager().getPlugin("eco");
        if (eco == null || !eco.isEnabled()) {
            return null;
        }
        try {
            Class<?> items = Class.forName("com.willfp.eco.core.items.Items", true, eco.getClass().getClassLoader());
            Object found = items.getMethod("lookup", String.class).invoke(null, id);
            Method getItem = Class.forName("com.willfp.eco.core.items.TestableItem", true,
                    items.getClassLoader()).getMethod("getItem");
            ItemStack item = (ItemStack) getItem.invoke(found);
            return item == null || item.getType().isAir() ? null : item.asOne();
        } catch (ReflectiveOperationException | LinkageError changed) {
            return null;
        }
    }
}
