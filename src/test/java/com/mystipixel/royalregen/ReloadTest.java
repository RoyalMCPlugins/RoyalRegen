package com.mystipixel.royalregen;

import com.mystipixel.royalcommon.config.ConfigFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReloadTest {

    @TempDir
    Path dir;

    private ConfigFile config() {
        return ConfigFile.of(dir.toFile(), "config.yml", name -> getClass().getResourceAsStream("/" + name),
                Logger.getLogger("test")).noDefaultsUnder("zones").build();
    }

    @Test
    void optionsDeletedFromAnExampleZoneStayDeleted() throws Exception {
        Files.writeString(dir.resolve("config.yml"), "zones:\n  example-mine:\n    world: hub\n");
        ConfigFile config = config();
        config.load();
        assertNull(config.yaml().getString("zones.example-mine.placeholder"));
        assertNull(config.yaml().getConfigurationSection("zones.example-mine.min"));
        assertFalse(config.yaml().isConfigurationSection("zones.example-farm"));
        assertEquals(250, config.yaml().getInt("felling.limit"));      // settings still have defaults
    }

    @Test
    void aBrokenFileKeepsTheZonesThatAreLoaded() throws Exception {
        Files.writeString(dir.resolve("config.yml"), "zones:\n  a:\n    world: hub\n");
        ConfigFile config = config();
        config.load();
        Files.writeString(dir.resolve("config.yml"), "zones:\n  a:\n\tworld: hub\n");
        ConfigFile.Reload reload = config.reload();
        assertFalse(reload.ok());
        assertTrue(reload.problem().contains("line 3"), reload.problem());
        assertEquals("hub", config.yaml().getString("zones.a.world"));
    }

    @Test
    void theWorldsABrokenFileNamesAreFound() throws Exception {
        Path broken = dir.resolve("broken.yml");
        Files.writeString(broken, "zones:\r\n  a:\r\n\tworld: hub # main\r\n    min: {x: 1\r\n  b:\r\n"
                + "    world: \"Sky World\"\r\n    # world: old\r\n");
        assertEquals(Set.of("Sky World", "hub"), RoyalRegenPlugin.worldsIn(broken.toFile()));
        // a flow section, a quoted key, and a byte that isn't UTF-8
        Files.write(broken, "zones:\n  a: {world: hub, name: \u00e9}\n  b:\n    \"world\": mine\n   x\n"
                .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
        assertEquals(Set.of("hub", "mine"), RoyalRegenPlugin.worldsIn(broken.toFile()));
        assertEquals(Set.of(), RoyalRegenPlugin.worldsIn(dir.resolve("missing.yml").toFile()));
    }
}
