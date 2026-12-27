package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.storage.Database;
import com.mystipixel.royalcommon.storage.DatabaseSettings;
import com.mystipixel.royalcommon.storage.DbExecutor;
import com.mystipixel.royalcommon.storage.MainQueue;
import com.mystipixel.royalcommon.storage.ServerId;
import com.mystipixel.royalregen.util.DataFiles;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/** The database discoveries are kept in, a file in the plugin's folder or a MySQL server, and what works on it. */
final class DiscoveryStorage {

    static final String LOCAL_FILE = "discovered.db";
    private static final List<String> LEFTOVERS = List.of("-wal", "-shm");
    private static final String TABLE_PREFIX = "royalregen";
    // longer than a MySQL connection waits for a locked row
    private static final Duration STOP_WAIT = Duration.ofSeconds(15);

    private final Database database;
    private final MainQueue main;
    private final DbExecutor db;
    private final DiscoveryTable table;
    private final Discoveries discoveries;
    private final ProfileScope scope;

    /** Whether the config asks for MySQL. Throws, with a message for the console, for anything but that or local. */
    static boolean mysql(ConfigurationSection storage) {
        String type = storage == null ? "local" : storage.getString("type", "local").strip().toLowerCase(Locale.ROOT);
        return switch (type) {
            case "local", "sqlite" -> false;
            case "mysql", "mariadb" -> true;
            default -> throw new IllegalArgumentException("storage.type in config.yml is '" + type
                    + "', which is neither local nor mysql");
        };
    }

    /** An open database that has what was kept elsewhere before. {@code local} is what a local file still has to add. */
    record Opened(Database database, List<DiscoveryTable.Found> local) {
    }

    /** Connects and takes over what was kept elsewhere. Can take long, so on a running server not on the main thread. */
    static Opened open(ConfigurationSection storage, File folder, Logger logger) throws SQLException, IOException {
        boolean mysql = mysql(storage);
        Database database = mysql ? Database.open(DatabaseSettings.from(storage).poolName("RoyalRegen")
                .mysqlDatabase("royalregen").mysqlPoolSize(2).build(), folder, logger) : openLocal(folder, logger);
        boolean done = false;
        try {
            DiscoveryTable table = new DiscoveryTable(database.tx());
            table.create();
            OldDiscoveries.importInto(table, folder, logger);
            List<DiscoveryTable.Found> local = mysql && new File(folder, LOCAL_FILE).isFile()
                    ? readLocal(folder, logger) : null;
            if (local != null) {
                table.addAll(local.stream().filter(DiscoveryStorage::hasNoProfile).toList());
            }
            done = true;
            return new Opened(database, local);
        } finally {
            if (!done) {
                database.close();
            }
        }
    }

    private static Database openLocal(File folder, Logger logger) throws SQLException {
        YamlConfiguration sqlite = new YamlConfiguration();
        sqlite.set("type", "sqlite");
        return Database.open(DatabaseSettings.from(sqlite).poolName("RoyalRegen").sqliteFile(LOCAL_FILE).build(), folder,
                logger);
    }

    /** Starts telling profiles apart. Main thread. Closes the database when that fails. */
    DiscoveryStorage(Opened opened, File folder, ProfileScope.Builder profiles, MainQueue main,
                     Discoveries.Listener listener, LongSupplier clock, Logger logger) throws SQLException, IOException {
        this.database = opened.database();
        this.main = main;
        this.db = new DbExecutor("RoyalRegen", main, logger);
        this.table = new DiscoveryTable(database.tx());
        this.discoveries = new Discoveries(table, db, listener, clock);
        boolean started = false;
        try {
            this.scope = profiles.perPlayerWord(DiscoveryTable.NO_PROFILE)
                    .rows(table, database, db, TABLE_PREFIX, ServerId.resolve(null, folder.toPath()))
                    .listener(discoveries).build();
            discoveries.use(scope);
            scope.start();
            if (opened.local() != null) {
                // after start() has asked whether old data moves by itself: rows of profiles stop that
                db.submit("take over " + LOCAL_FILE, () -> {
                    table.addAll(opened.local().stream().filter(found -> !hasNoProfile(found)).toList());
                    OldDiscoveries.putAside(new File(folder, LOCAL_FILE));
                    deleteLeftovers(folder);
                    logger.info("Took over " + opened.local().size() + " discovered zone(s) from " + LOCAL_FILE + ".");
                    return null;
                });
            }
            started = true;
        } finally {
            if (!started) {
                db.shutdown(Duration.ofSeconds(1));
                database.close();
            }
        }
    }

    private static void deleteLeftovers(File folder) throws IOException {
        for (String rest : LEFTOVERS) {
            Files.deleteIfExists(folder.toPath().resolve(LOCAL_FILE + rest));
        }
    }

    private static boolean hasNoProfile(DiscoveryTable.Found found) {
        return found.profile().equals(DiscoveryTable.NO_PROFILE);
    }

    // null when the file is damaged; it is put aside then
    private static List<DiscoveryTable.Found> readLocal(File folder, Logger logger) throws SQLException, IOException {
        try (Database local = openLocal(folder, logger)) {
            DiscoveryTable table = new DiscoveryTable(local.tx());
            table.create();
            return table.all();
        } catch (SQLException e) {
            if (!damaged(e)) {
                throw e;
            }
        }
        File file = new File(folder, LOCAL_FILE);
        File copy = DataFiles.keepCorruptCopy(file);
        Files.delete(file.toPath());
        for (String rest : LEFTOVERS) {
            Path leftover = folder.toPath().resolve(LOCAL_FILE + rest);
            if (Files.exists(leftover)) {
                Files.move(leftover, copy.toPath().resolveSibling(copy.getName() + rest));
            }
        }
        logger.severe(LOCAL_FILE + " is damaged, so no discoveries were taken over from it. The damaged file was kept as "
                + copy.getName() + ".");
        return null;
    }

    private static boolean damaged(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // SQLITE_CORRUPT and SQLITE_NOTADB
            if (cause instanceof SQLException sql && (sql.getErrorCode() == 11 || sql.getErrorCode() == 26)) {
                return true;
            }
        }
        return false;
    }

    Discoveries discoveries() {
        return discoveries;
    }

    DiscoveryTable table() {
        return table;
    }

    ProfileScope scope() {
        return scope;
    }

    DbExecutor db() {
        return db;
    }

    void close() {
        discoveries.close();
        scope.stop();
        main.finish(db, STOP_WAIT);
        database.close();
    }
}
