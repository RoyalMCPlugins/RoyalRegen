package com.mystipixel.royalregen.hook;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the names the lookup uses against the published API of both eco versions. */
class ExternalItemsTest {

    @Test
    void usesTheNewNamesOnNewEco() throws Exception {
        ExternalItems.Lookup lookup = ExternalItems.Lookup.find(server("wiki.ecohub."));
        assertNotNull(lookup.instance());
        check(lookup, "wiki.ecohub.");
    }

    @Test
    void usesTheOldNamesOnOldEco() throws Exception {
        ExternalItems.Lookup lookup = ExternalItems.Lookup.find(server("com.willfp."));
        assertNull(lookup.instance());
        check(lookup, "com.willfp.");
    }

    @Test
    void findsNothingWithoutEco() {
        assertThrows(ClassNotFoundException.class, () -> ExternalItems.Lookup.find(server("none.")));
    }

    private static void check(ExternalItems.Lookup lookup, String version) {
        assertTrue(lookup.lookup().getDeclaringClass().getName().startsWith(version));
        assertTrue(lookup.getItem().getDeclaringClass().isAssignableFrom(lookup.lookup().getReturnType()));
        assertEquals(ItemStack.class, lookup.getItem().getReturnType());
    }

    // sees one version's classes at most, although both are on the test class path
    private static ClassLoader server(String visible) {
        URL[] path = Stream.of(System.getProperty("java.class.path").split(File.pathSeparator)).map(entry -> {
            try {
                return new File(entry).toURI().toURL();
            } catch (MalformedURLException impossible) {
                throw new IllegalStateException(impossible);
            }
        }).toArray(URL[]::new);
        List<String> versions = List.of("wiki.ecohub.", "com.willfp.");
        return new URLClassLoader(path, ExternalItemsTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (versions.stream().noneMatch(name::startsWith)) {
                    return super.loadClass(name, resolve);
                }
                if (!name.startsWith(visible)) {
                    throw new ClassNotFoundException(name);
                }
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    return loaded != null ? loaded : findClass(name);
                }
            }
        };
    }
}
