package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.Skyblock;
import com.mystipixel.royalcommon.profile.testing.PretendSkyblock;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The same on MySQL, when ROYALREGEN_TEST_MYSQL_PORT has one on this machine (user root, no password). */
class MySqlDiscoveriesTest extends DiscoveriesTest {

    private static final String PORT = System.getenv("ROYALREGEN_TEST_MYSQL_PORT");
    private static final String NAME = "royalregen_test";

    @BeforeEach
    void emptyDatabase() throws Exception {
        Assumptions.assumeTrue(PORT != null, "no MySQL to test on");
        try (Connection connection = DriverManager.getConnection("jdbc:mysql://localhost:" + PORT
                + "/?useSSL=false&allowPublicKeyRetrieval=true", "root", "");
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("DROP DATABASE IF EXISTS " + NAME);
            statement.executeUpdate("CREATE DATABASE " + NAME);
        }
    }

    @Override
    YamlConfiguration config() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("type", "mysql");
        config.set("mysql.host", "localhost");
        config.set("mysql.port", Integer.parseInt(PORT));
        config.set("mysql.database", NAME);
        config.set("mysql.username", "root");
        config.set("mysql.password", "");
        config.set("mysql.properties", "useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true");
        return config;
    }

    // on a shared database the helper waits five minutes for word of a server that has no profiles
    @Override
    @Test
    void whatWasDiscoveredBeforeRoyalSkyblockIsCopiedToTheFirstProfile() throws Exception {
        Files.writeString(folder.resolve("discovered.yml"), ann + ":\n- farm\n");
        Server server = new Server(new PretendSkyblock(), config());
        server.skyblock.join(ann, server.skyblock.create(ann, "normal"));
        server.settle();
        assertEquals(Discoveries.Status.LOADING, server.discoveries.status(ann));
        assertEquals(1, server.rows());
    }

    @Test
    void theLocalFileIsTakenOver() throws Exception {
        Server local = new Server(new PretendSkyblock(), new YamlConfiguration());
        UUID apple = local.skyblock.create(ann, "normal");
        local.join(ann, apple);
        local.find(ann, "farm");
        local.stop();
        Files.writeString(folder.resolve("discovered.yml"), bob + ":\n- mine\n");

        Server shared = new Server(local.skyblock, config());
        assertFalse(Files.exists(folder.resolve("discovered.db")));
        assertTrue(Files.exists(folder.resolve("discovered.db.imported")));
        assertEquals(2, shared.rows());
        shared.join(ann, apple);
        assertEquals(Set.of("farm"), shared.discoveries.found(ann));
    }

    @Test
    void aDamagedLocalFileIsPutAside() throws Exception {
        Files.writeString(folder.resolve("discovered.db"), "no database, just text that is long enough. ".repeat(50));
        Server shared = new Server(new PretendSkyblock(Skyblock.State.ABSENT), config());
        shared.join(ann, null);
        assertFalse(Files.exists(folder.resolve("discovered.db")));
        try (var files = Files.list(folder)) {
            assertTrue(files.anyMatch(file -> file.getFileName().toString().startsWith("discovered.db.corrupt-")));
        }
    }

    @Test
    void onlyOneServerHasTheFirstVisit() throws Exception {
        Path other = Files.createDirectories(server.resolve("two/RoyalRegen"));
        Server one = new Server(new PretendSkyblock(Skyblock.State.ABSENT), config());
        Server two = new Server(new PretendSkyblock(Skyblock.State.ABSENT), config(), other);
        one.join(ann, null);
        two.join(ann, null);
        assertEquals(List.of(true), one.find(ann, "farm"));
        assertEquals(List.of(false), two.find(ann, "farm"));
        assertEquals(1, two.rows());
    }
}
