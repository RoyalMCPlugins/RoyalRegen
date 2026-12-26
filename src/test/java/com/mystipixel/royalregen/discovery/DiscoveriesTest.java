package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.Skyblock;
import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.profile.testing.PretendSkyblock;
import com.mystipixel.royalcommon.storage.Database;
import com.mystipixel.royalcommon.storage.MainQueue;
import com.mystipixel.royalregen.discovery.Discoveries.Status;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Per player without RoyalSkyblock, per profile with it, in the local file. */
class DiscoveriesTest {

    @TempDir
    Path server;
    // RoyalSkyblock's traces are kept beside the plugins' folders
    Path folder;

    final UUID ann = UUID.randomUUID();
    final UUID bob = UUID.randomUUID();
    final List<LogRecord> logs = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private final List<Server> servers = new ArrayList<>();
    private long clock;

    @BeforeEach
    void prepare() throws IOException {
        folder = Files.createDirectory(server.resolve("RoyalRegen"));
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                synchronized (logs) {
                    logs.add(record);
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    @AfterEach
    void stopServers() {
        List.copyOf(servers).forEach(Server::stop);
    }

    /** What the config of a server says. */
    YamlConfiguration config() {
        return new YamlConfiguration();
    }

    /** One start of a server, with its main thread run by {@link #settle}. */
    final class Server {
        final PretendSkyblock skyblock;
        final MainQueue main = new MainQueue(task -> { }, logger);
        final Database database;
        final DiscoveryStorage storage;
        final Discoveries discoveries;
        final List<UUID> changed = new ArrayList<>();
        final List<UUID> ready = new ArrayList<>();

        Server(PretendSkyblock skyblock, YamlConfiguration config) throws Exception {
            this(skyblock, config, folder);
        }

        Server(PretendSkyblock skyblock, YamlConfiguration config, Path dir) throws Exception {
            this.skyblock = skyblock;
            DiscoveryStorage.Opened opened = DiscoveryStorage.open(config, dir.toFile(), logger);
            database = opened.database();
            storage = new DiscoveryStorage(opened, dir.toFile(), ProfileScope.builder(dir.toFile(), logger).skyblock(skyblock),
                    main, new Discoveries.Listener() {
                        @Override
                        public void changedProfile(UUID player) {
                            changed.add(player);
                        }

                        @Override
                        public void ready(UUID player) {
                            ready.add(player);
                        }
                    }, () -> clock, logger);
            discoveries = storage.discoveries();
            servers.add(this);
            settle();
            skyblock.serverStarted();
            settle();
        }

        void settle() throws Exception {
            for (int i = 0; i < 6; i++) {
                skyblock.settle();
                storage.db().submit("settle", () -> null).get(20, TimeUnit.SECONDS);
                main.drain();
            }
        }

        void join(UUID player, UUID profile) throws Exception {
            if (profile == null) {
                skyblock.joinWithoutProfile(player);
            } else {
                skyblock.join(player, profile);
            }
            // taking over old data can need a few turns
            for (int i = 0; i < 100 && discoveries.status(player) == Status.LOADING; i++) {
                settle();
                Thread.sleep(20);
            }
            assertEquals(Status.READY, discoveries.status(player));
        }

        void quit(UUID player) {
            discoveries.quit(player);
            skyblock.quit(player);
        }

        List<Boolean> find(UUID player, String zone) throws Exception {
            List<Boolean> first = new ArrayList<>();
            discoveries.find(player, zone, first::add);
            settle();
            return first;
        }

        int rows() throws SQLException {
            return storage.table().all().size();
        }

        void stop() {
            if (servers.remove(this)) {
                storage.close();
            }
        }
    }

    private static PretendSkyblock absent() {
        return new PretendSkyblock(Skyblock.State.ABSENT);
    }

    private void write(String text) throws IOException {
        Files.writeString(folder.resolve("discovered.yml"), text);
    }

    private long severe() {
        synchronized (logs) {
            return logs.stream().filter(log -> log.getLevel() == Level.SEVERE).count();
        }
    }

    // --- without RoyalSkyblock ---

    @Test
    void withoutRoyalSkyblockDiscoveriesArePerPlayerAndSurviveARestart() throws Exception {
        Server server = new Server(absent(), config());
        server.join(ann, null);
        server.join(bob, null);
        assertEquals(List.of(true), server.find(ann, "farm"));
        assertEquals(List.of(false), server.find(ann, "farm"));
        assertEquals(List.of(true), server.find(bob, "farm"));
        assertEquals(List.of(true), server.find(ann, "Farm"));      // another zone
        server.stop();

        server = new Server(absent(), config());
        assertEquals(Status.LOADING, server.discoveries.status(ann));
        server.join(ann, null);
        assertEquals(Set.of("farm", "Farm"), server.discoveries.found(ann));
        assertEquals(0, severe());
    }

    @Test
    void theOldFileIsTakenOverOnce() throws Exception {
        write(ann + ":\n- farm\n- mine\nnot-a-player:\n- farm\n");
        Server server = new Server(absent(), config());
        server.join(ann, null);
        assertEquals(Set.of("farm", "mine"), server.discoveries.found(ann));
        assertFalse(Files.exists(folder.resolve("discovered.yml")));
        assertTrue(Files.exists(folder.resolve("discovered.yml.imported")));
        server.stop();
        // killed between the import and the rename
        write(ann + ":\n- farm\n");
        assertEquals(2, new Server(absent(), config()).rows());
    }

    @Test
    void aDamagedOldFileIsKeptAsideAndReported() throws Exception {
        for (String damaged : List.of(ann + ":\n- farm\n- \"mi", "")) {
            write(damaged);
            Server server = new Server(absent(), config());
            assertEquals(0, server.rows());
            assertEquals(1, severe());
            try (Stream<Path> files = Files.list(folder)) {
                Path copy = files.filter(p -> p.getFileName().toString().startsWith("discovered.yml.corrupt-"))
                        .findFirst().orElseThrow();
                assertEquals(damaged, Files.readString(copy));
                Files.delete(copy);
            }
            assertFalse(Files.exists(folder.resolve("discovered.yml")));
            server.stop();
            logs.clear();
        }
    }

    @Test
    void anEmptyMapFromTheOldVersionIsNoDamage() throws Exception {
        write("{}\n");
        new Server(absent(), config());
        assertEquals(0, severe());
    }

    @Test
    void leavingBeforeADiscoveryIsStoredTakesItBack() throws Exception {
        Server server = new Server(absent(), config());
        server.join(ann, null);
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(ann, "farm", first::add);
        server.quit(ann);
        server.settle();
        assertEquals(List.of(), first);
        assertEquals(0, server.rows());
        server.discoveries.status(ann);
        server.join(ann, null);
        assertEquals(List.of(true), server.find(ann, "farm"));
        server.discoveries.find(ann, "mine", first::add);
        server.stop();                                      // the same when the server stops
        assertEquals(List.of(), first);
        assertEquals(1, new Server(absent(), config()).rows());
    }

    @Test
    void aDatabaseThatFailsIsAskedAgainAfterAWhile() throws Exception {
        Server server = new Server(absent(), config());
        server.join(ann, null);
        sql(server, "ALTER TABLE rr_discovered RENAME TO away");
        assertEquals(List.of(false), server.find(ann, "farm"));
        assertEquals(Set.of(), server.discoveries.found(ann));
        server.skyblock.joinWithoutProfile(bob);
        assertEquals(Status.LOADING, server.discoveries.status(bob));
        server.settle();
        assertEquals(List.of(ann, bob), server.ready);      // whoever waits is told either way
        assertEquals(Status.CLOSED, server.discoveries.status(bob));
        sql(server, "ALTER TABLE away RENAME TO rr_discovered");
        assertEquals(Status.CLOSED, server.discoveries.status(bob));
        clock += 10_000;
        assertEquals(Status.LOADING, server.discoveries.status(bob));
        server.settle();
        assertEquals(Status.READY, server.discoveries.status(bob));
        assertEquals(List.of(true), server.find(ann, "farm"));
    }

    @Test
    void aDatabaseThatHangsDoesNotHoldAnArrivalForEver() throws Exception {
        Server server = new Server(absent(), config());
        server.join(ann, null);
        CountDownLatch hangs = new CountDownLatch(1);
        server.storage.db().submit("hang", () -> hangs.await(20, TimeUnit.SECONDS));
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(ann, "farm", first::add);
        clock += 4_999;
        server.discoveries.tick();
        assertEquals(List.of(), first);
        clock += 1;
        server.discoveries.tick();
        assertEquals(List.of(false), first);
        server.discoveries.find(ann, "farm", first::add);       // walks in again
        hangs.countDown();
        server.settle();
        assertEquals(List.of(false, true), first);
        assertEquals(1, server.rows());
    }

    @Test
    void rejoiningWhileADiscoveryIsStoredKeepsMemoryAndDatabaseTheSame() throws Exception {
        Server server = new Server(absent(), config());
        server.join(ann, null);
        CountDownLatch hangs = new CountDownLatch(1);
        server.storage.db().submit("hang", () -> hangs.await(20, TimeUnit.SECONDS));
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(ann, "farm", first::add);
        server.quit(ann);
        server.skyblock.joinWithoutProfile(ann);
        server.discoveries.status(ann);
        hangs.countDown();
        server.settle();
        assertEquals(List.of(), first);
        assertEquals(Set.of(), server.discoveries.found(ann));
        assertEquals(0, server.rows());
        // stored, but the player rejoins before the main thread hears of it
        server.discoveries.find(ann, "farm", first::add);
        server.storage.db().submit("stored", () -> null).get(20, TimeUnit.SECONDS);
        server.quit(ann);
        server.skyblock.joinWithoutProfile(ann);
        server.discoveries.status(ann);
        server.settle();
        assertEquals(List.of(true), first);
        assertEquals(Set.of("farm"), server.discoveries.found(ann));
        assertEquals(1, server.rows());
    }

    @Test
    void aMoveOnTheSameProfileBeforeTheAnswerStillGivesOne() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        UUID apple = server.skyblock.create(ann, "normal");
        server.join(ann, apple);
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(ann, "farm", first::add);
        server.storage.db().submit("stored", () -> null).get(20, TimeUnit.SECONDS);
        server.storage.scope().moveOldData(ann);
        server.settle();
        assertEquals(List.of(false), first);
        assertEquals(List.of(true), server.find(ann, "farm"));
        assertEquals(1, server.rows());
    }

    @Test
    void aTakeBackThatFailsIsTriedAgain() throws Exception {
        Server server = new Server(absent(), config());
        server.join(ann, null);
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(ann, "farm", first::add);
        server.storage.db().submit("stored", () -> null).get(20, TimeUnit.SECONDS);
        sql(server, "ALTER TABLE rr_discovered RENAME TO away");
        server.quit(ann);
        server.settle();
        sql(server, "ALTER TABLE away RENAME TO rr_discovered");
        assertEquals(1, server.rows());
        server.join(ann, null);
        assertEquals(0, server.rows());
        assertEquals(List.of(), first);
        assertEquals(List.of(true), server.find(ann, "farm"));
    }

    @Test
    void aKickBeforeTheAnswerTakesTheDiscoveryBackWhereItWentTo() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        UUID coop = server.skyblock.create(ann, "normal");
        server.skyblock.addMember(coop, bob);
        UUID own = server.skyblock.create(bob, "normal");
        server.join(bob, coop);
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(bob, "farm", first::add);
        server.storage.db().submit("stored", () -> null).get(20, TimeUnit.SECONDS);
        server.skyblock.kick(coop, bob, own);
        server.settle();
        assertFalse(first.contains(true));
        assertEquals(0, server.rows());
    }

    private static void sql(Server server, String sql) throws Exception {
        try (Connection connection = server.database.dataSource().getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    // --- with it ---

    @Test
    void everyProfileDiscoversForItself() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        UUID apple = server.skyblock.create(ann, "normal");
        UUID lime = server.skyblock.create(ann, "normal");
        server.join(ann, apple);
        assertEquals(List.of(true), server.find(ann, "farm"));
        server.changed.clear();
        server.ready.clear();
        assertTrue(server.skyblock.switchTo(ann, lime));
        server.settle();
        assertEquals(List.of(ann), server.changed);
        assertEquals(List.of(ann), server.ready);
        assertEquals(Set.of(), server.discoveries.found(ann));
        assertEquals(List.of(true), server.find(ann, "farm"));
        server.skyblock.switchTo(ann, apple);
        server.settle();
        assertEquals(Set.of("farm"), server.discoveries.found(ann));
        assertEquals(List.of(false), server.find(ann, "farm"));
        server.skyblock.switchTo(ann, lime);
        server.settle();
        server.skyblock.delete(apple);
        server.settle();
        assertEquals(1, server.rows());
    }

    @Test
    void aSwitchBeforeADiscoveryIsStoredTakesItBack() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        UUID apple = server.skyblock.create(ann, "normal");
        UUID lime = server.skyblock.create(ann, "normal");
        server.join(ann, apple);
        List<Boolean> first = new ArrayList<>();
        server.discoveries.find(ann, "farm", first::add);
        server.skyblock.forceSwitch(ann, lime);
        server.settle();
        assertFalse(first.contains(true));
        assertEquals(0, server.rows());
    }

    @Test
    void nothingIsRememberedWithoutAProfile() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        server.skyblock.startJoining(ann);
        assertEquals(Status.LOADING, server.discoveries.status(ann));
        assertEquals(List.of(false), server.find(ann, "farm"));
        server.join(ann, server.skyblock.create(ann, "normal"));
        assertEquals(Set.of(), server.discoveries.found(ann));
        server.skyblock.stop();
        assertEquals(Status.CLOSED, server.discoveries.status(ann));
        assertEquals(List.of(false), server.find(ann, "farm"));
        assertEquals(0, server.rows());
    }

    @Test
    void whatWasDiscoveredBeforeRoyalSkyblockIsCopiedToTheFirstProfile() throws Exception {
        write(ann + ":\n- farm\n");
        new Server(absent(), config()).stop();
        PretendSkyblock skyblock = new PretendSkyblock();
        UUID apple = skyblock.create(ann, "normal");
        UUID lime = skyblock.create(ann, "normal");
        Server server = new Server(skyblock, config());
        server.join(ann, apple);
        assertEquals(Set.of("farm"), server.discoveries.found(ann));
        skyblock.switchTo(ann, lime);
        server.settle();
        assertEquals(Set.of(), server.discoveries.found(ann));
        assertEquals(List.of(), server.storage.scope().oldData(10).get(20, TimeUnit.SECONDS));
        server.stop();

        // gone without a word: closed until staff say it is for good, then as before RoyalSkyblock
        server = new Server(absent(), config());
        server.skyblock.joinWithoutProfile(ann);
        assertEquals(Status.CLOSED, server.discoveries.status(ann));
        assertTrue(server.storage.scope().confirmRemoval("test"));
        server.stop();
        server = new Server(absent(), config());
        server.join(ann, null);
        assertEquals(Set.of("farm"), server.discoveries.found(ann));
    }

    @Test
    void handBackAddsWhatAProfileDiscovered() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        UUID apple = server.skyblock.create(ann, "normal");
        server.join(ann, apple);
        server.find(ann, "farm");
        server.quit(ann);
        server.stop();
        server = new Server(absent(), config());
        server.storage.scope().confirmRemoval("test");
        server.stop();
        server = new Server(absent(), config());
        server.join(ann, null);
        server.find(ann, "mine");
        assertEquals(List.of(apple), server.storage.table().profilesOf(ann));
        var outcome = server.storage.scope().handBack(ann, apple);
        server.settle();
        assertEquals(ProfileScope.Outcome.MOVED, outcome.get(20, TimeUnit.SECONDS));
        assertEquals(Set.of("farm", "mine"), server.discoveries.found(ann));
        assertEquals(List.of(), server.changed);            // nothing is announced again
        assertEquals(2, server.rows());
    }

    @Test
    void leavingACoopTakesDiscoveriesAlongButClaimingGivesNone() throws Exception {
        Server server = new Server(new PretendSkyblock(), config());
        UUID coop = server.skyblock.create(ann, "normal");
        server.skyblock.addMember(coop, bob);
        UUID own = server.skyblock.create(bob, "normal");
        server.join(ann, coop);
        server.join(bob, coop);
        assertEquals(List.of(true), server.find(ann, "farm"));
        assertEquals(List.of(true), server.find(bob, "mine"));
        assertEquals(Set.of("farm"), server.discoveries.found(ann));    // each member for themselves
        server.skyblock.kick(coop, bob, own);
        server.settle();
        assertEquals(Set.of("mine"), server.discoveries.found(bob));

        server.skyblock.addMember(coop, bob);
        server.skyblock.switchTo(bob, coop);
        server.settle();
        server.find(bob, "cave");
        server.skyblock.switchTo(bob, own);
        server.settle();
        server.skyblock.removeMember(coop, bob, true);
        server.skyblock.claim(coop, bob, ann);
        server.settle();
        assertEquals(Set.of("farm"), server.discoveries.found(ann));
        assertEquals(2, server.rows());
    }

    @Test
    void onlyLocalAndMysqlAreStorageTypes() {
        YamlConfiguration config = new YamlConfiguration();
        assertFalse(DiscoveryStorage.mysql(null));
        assertFalse(DiscoveryStorage.mysql(config));
        config.set("type", " MariaDB ");
        assertTrue(DiscoveryStorage.mysql(config));
        config.set("type", "mongo");
        assertThrows(IllegalArgumentException.class, () -> DiscoveryStorage.mysql(config));
    }
}
