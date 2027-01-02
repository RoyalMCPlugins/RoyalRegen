package com.mystipixel.royalregen.hook;

import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * Items of other plugins by id, through eco's item lookup ({@code ecoitems:ruby}). Reflective: eco is optional,
 * and its classes were renamed in 2027.01.
 */
public final class ExternalItems {

    private static boolean warned;

    private ExternalItems() {
    }

    /** A new stack of one, or null when no plugin knows the id. */
    public static ItemStack create(String id, Logger logger) {
        Plugin eco = Bukkit.getPluginManager().getPlugin("eco");
        if (eco == null || !eco.isEnabled()) {
            return null;
        }
        try {
            ItemStack item = Lookup.find(eco.getClass().getClassLoader()).item(id);
            return item == null || item.getType().isAir() ? null : item.asOne();
        } catch (InvocationTargetException refused) {
            return null;
        } catch (ReflectiveOperationException | LinkageError changed) {
            if (!warned) {
                warned = true;
                logger.warning("Items of other plugins cannot be looked up with eco "
                        + eco.getPluginMeta().getVersion() + " (" + changed + "), so drops like ecoitems:<id> give"
                        + " nothing. Everything else works. Please report this.");
            }
            return null;
        }
    }

    /** {@code Items.lookup(id).getItem()}; the instance field is null where lookup is static. */
    record Lookup(Field instance, Method lookup, Method getItem) {

        static Lookup find(ClassLoader eco) throws ReflectiveOperationException {
            Class<?> items;
            try {
                items = Class.forName("wiki.ecohub.game.item.Items", false, eco);
            } catch (ClassNotFoundException before2027) {
                items = Class.forName("com.willfp.eco.core.items.Items", false, eco);
                return new Lookup(null, items.getMethod("lookup", String.class),
                        Class.forName("com.willfp.eco.core.items.TestableItem", false, eco).getMethod("getItem"));
            }
            return new Lookup(items.getField("INSTANCE"), items.getMethod("lookup", String.class),
                    Class.forName("wiki.ecohub.game.item.lookup.TestableItem", false, eco).getMethod("getItem"));
        }

        ItemStack item(String id) throws ReflectiveOperationException {
            return (ItemStack) getItem.invoke(lookup.invoke(instance == null ? null : instance.get(null), id));
        }
    }
}
