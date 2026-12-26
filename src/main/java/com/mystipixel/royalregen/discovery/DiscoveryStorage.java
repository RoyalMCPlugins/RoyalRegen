package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.storage.Database;
import com.mystipixel.royalcommon.storage.DatabaseSettings;
import com.mystipixel.royalcommon.storage.DbExecutor;
import com.mystipixel.royalcommon.storage.MainQueue;
import com.mystipixel.royalcommon.storage.ServerId;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/** The database discoveries are kept in, a file in the plugin's folder or a MySQL server, and what works on it. */
final class DiscoveryStorage {

    static final String LOCAL_FILE = "discovered.db";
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

    /** Connects; may take as long as the connection timeout. */
    static Database open(ConfigurationSection storage, File folder, Logger logger) throws SQLException {
        return mysql(storage) ? Database.open(DatabaseSettings.from(storage).poolName("RoyalRegen")
                .mysqlDatabase("royalregen").mysqlPoolSize(2).build(), folder, logger) : openLocal(folder, logger);
    }

    private static Database openLocal(File folder, Logger logger) throws SQLException {
        YamlConfiguration sqlite = new YamlConfiguration();
        sqlite.set("type", "sqlite");
        return Database.open(DatabaseSettings.from(sqlite).poolName("RoyalRegen").sqliteFile(LOCAL_FILE).build(), folder,
                logger);
    }

    /**
     * Makes the table, takes over what was kept elsewhere before, and starts telling profiles apart. Closes the
     * database when that fails.
     */
    DiscoveryStorage(Database database, boolean mysql, File folder, ProfileScope.Builder profiles, MainQueue main,
                     Discoveries.Listener listener, LongSupplier clock, Logger logger) throws SQLException, IOException {
        this.database = database;
        this.main = main;
        this.db = new DbExecutor("RoyalRegen", main, logger);
        this.table = new DiscoveryTable(database.tx());
        this.discoveries = new Discoveries(table, db, listener, clock);
        boolean started = false;
        try {
            table.create();
            OldDiscoveries.importInto(table, folder, logger);
            File local = new File(folder, LOCAL_FILE);
            List<DiscoveryTable.Found> before = mysql && local.isFile() ? readLocal(folder, logger) : null;
            if (before != null) {
                table.addAll(before.stream().filter(DiscoveryStorage::hasNoProfile).toList());
            }
            this.scope = profiles.perPlayerWord(DiscoveryTable.NO_PROFILE)
                    .rows(table, database, db, TABLE_PREFIX, ServerId.resolve(null, folder.toPath()))
                    .listener(discoveries).build();
            discoveries.use(scope);
            scope.start();
            if (before != null) {
                // after start() has asked for it to be decided whether old data moves by itself: rows of profiles stop that
                db.submit("take over " + LOCAL_FILE, () -> {
                    table.addAll(before.stream().filter(found -> !hasNoProfile(found)).toList());
                    OldDiscoveries.putAside(local);
                    for (String rest : List.of("-wal", "-shm")) {
                        Files.deleteIfExists(folder.toPath().resolve(LOCAL_FILE + rest));
                    }
                    logger.info("Took over " + before.size() + " discovered zone(s) from " + LOCAL_FILE + ".");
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

    private static boolean hasNoProfile(DiscoveryTable.Found found) {
        return found.profile().equals(DiscoveryTable.NO_PROFILE);
    }

    private static List<DiscoveryTable.Found> readLocal(File folder, Logger logger) throws SQLException {
        try (Database local = openLocal(folder, logger)) {
            DiscoveryTable table = new DiscoveryTable(local.tx());
            table.create();
            return table.all();
        }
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
