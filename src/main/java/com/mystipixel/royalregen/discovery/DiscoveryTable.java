package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileKey;
import com.mystipixel.royalcommon.profile.ProfileRows;
import com.mystipixel.royalcommon.storage.Dialect;
import com.mystipixel.royalcommon.storage.Tx;
import com.mystipixel.royalcommon.storage.TxRunner;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Which zones were discovered, one row each. Rows are only ever added or taken away one by one, so servers that share
 * the database can't undo each other.
 */
final class DiscoveryTable implements ProfileRows {

    /** What stands in place of a profile on a server without RoyalSkyblock. */
    static final String NO_PROFILE = "default";

    private static final String TABLE = "rr_discovered";
    private static final String WHOSE = " WHERE profile_key = ? AND player_uuid = ?";
    private static final String BY_PLAYER = " (player_uuid, zone_id, profile_key)";
    private static final int BATCH = 500;

    record Found(String profile, String player, String zone, long at) {
    }

    private final TxRunner tx;

    DiscoveryTable(TxRunner tx) {
        this.tx = tx;
    }

    void create() throws SQLException {
        // zone ids are case-sensitive in config.yml, MySQL's usual text comparison is not
        String exact = tx.dialect() == Dialect.MYSQL ? " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin" : "";
        try (Connection connection = tx.dataSource().getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + TABLE + " (profile_key VARCHAR(64) NOT NULL,"
                    + " player_uuid VARCHAR(36) NOT NULL, zone_id VARCHAR(128) NOT NULL, found_at BIGINT NOT NULL,"
                    + " PRIMARY KEY (profile_key, player_uuid, zone_id)"
                    + (tx.dialect() == Dialect.MYSQL ? ", KEY " + BY_PLAYER + ")" : ")") + exact);
            if (tx.dialect() != Dialect.MYSQL) {
                statement.executeUpdate("CREATE INDEX IF NOT EXISTS " + TABLE + "_by_player ON " + TABLE + BY_PLAYER);
            }
        }
    }

    Set<String> load(ProfileKey key) throws SQLException {
        try (Connection connection = tx.dataSource().getConnection();
             PreparedStatement select = whose(connection, "SELECT zone_id FROM " + TABLE + WHOSE, key);
             ResultSet rows = select.executeQuery()) {
            Set<String> zones = new HashSet<>();
            while (rows.next()) {
                zones.add(rows.getString(1));
            }
            return zones;
        }
    }

    /** Whether it wasn't there yet, on any server. */
    boolean add(ProfileKey key, String zone, long at) throws SQLException {
        return tx.inTransaction(work -> {
            try (PreparedStatement insert = insert(work)) {
                fill(insert, new Found(key.scope(), key.player().toString(), zone, at));
                return insert.executeUpdate();
            }
        }) > 0;
    }

    /** Takes back what {@link #add} added at that time, and nothing that was there before. */
    void remove(ProfileKey key, String zone, long at) throws SQLException {
        tx.inTransaction(work -> {
            try (PreparedStatement delete = whose(work.connection(), "DELETE FROM " + TABLE + WHOSE
                    + " AND zone_id = ? AND found_at = ?", key)) {
                delete.setString(3, zone);
                delete.setLong(4, at);
                return delete.executeUpdate();
            }
        });
    }

    /** Adds what isn't there yet, all or nothing. */
    void addAll(Collection<Found> found) throws SQLException {
        tx.inTransaction(work -> {
            try (PreparedStatement insert = insert(work)) {
                int waiting = 0;
                for (Found one : found) {
                    fill(insert, one);
                    insert.addBatch();
                    if (++waiting == BATCH) {
                        insert.executeBatch();
                        waiting = 0;
                    }
                }
                if (waiting > 0) {
                    insert.executeBatch();
                }
            }
            return null;
        });
    }

    private static PreparedStatement insert(Tx work) throws SQLException {
        return work.connection().prepareStatement(work.dialect().insertIgnore() + " INTO " + TABLE
                + " (profile_key, player_uuid, zone_id, found_at) VALUES (?, ?, ?, ?)");
    }

    private static void fill(PreparedStatement insert, Found one) throws SQLException {
        insert.setString(1, one.profile());
        insert.setString(2, one.player());
        insert.setString(3, one.zone());
        insert.setLong(4, one.at());
    }

    List<Found> all() throws SQLException {
        try (Connection connection = tx.dataSource().getConnection(); Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT profile_key, player_uuid, zone_id, found_at FROM " + TABLE)) {
            List<Found> all = new ArrayList<>();
            while (rows.next()) {
                all.add(new Found(rows.getString(1), rows.getString(2), rows.getString(3), rows.getLong(4)));
            }
            return all;
        }
    }

    /** The profiles this player discovered zones on. */
    List<UUID> profilesOf(UUID player) throws SQLException {
        try (Connection connection = tx.dataSource().getConnection();
             PreparedStatement select = connection.prepareStatement("SELECT DISTINCT profile_key FROM " + TABLE
                     + " WHERE player_uuid = ? AND profile_key <> ?")) {
            select.setString(1, player.toString());
            select.setString(2, NO_PROFILE);
            return ids(select);
        }
    }

    private static PreparedStatement whose(Connection connection, String sql, ProfileKey key) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        statement.setString(1, key.scope());
        statement.setString(2, key.player().toString());
        return statement;
    }

    private static List<UUID> ids(PreparedStatement select) throws SQLException {
        try (ResultSet rows = select.executeQuery()) {
            List<UUID> ids = new ArrayList<>();
            while (rows.next()) {
                ids.add(UUID.fromString(rows.getString(1)));
            }
            return ids;
        }
    }

    // --- what ProfileScope moves when RoyalSkyblock is added or a coop changes ---

    @Override
    public List<String> tables() {
        return List.of(TABLE);
    }

    @Override
    public boolean recordsOnly() {
        return true;
    }

    // worth nothing, so a copy does no harm, and it is still right if RoyalSkyblock goes away again
    @Override
    public boolean keepsOldRows() {
        return true;
    }

    @Override
    public boolean anyProfileRows(Connection connection) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT 1 FROM " + TABLE
                + " WHERE profile_key <> ? LIMIT 1")) {
            select.setString(1, NO_PROFILE);
            try (ResultSet rows = select.executeQuery()) {
                return rows.next();
            }
        }
    }

    @Override
    public boolean hasRows(Connection connection, ProfileKey key) throws SQLException {
        try (PreparedStatement select = whose(connection, "SELECT 1 FROM " + TABLE + WHOSE + " LIMIT 1", key);
             ResultSet rows = select.executeQuery()) {
            return rows.next();
        }
    }

    // the old rows stay after they were copied, so only those that no profile has count
    @Override
    public List<UUID> playersWithOldRows(Connection connection, int limit) throws SQLException {
        try (PreparedStatement select = connection.prepareStatement("SELECT DISTINCT old.player_uuid FROM " + TABLE
                + " old WHERE old.profile_key = ? AND NOT EXISTS (SELECT 1 FROM " + TABLE + " new WHERE"
                + " new.player_uuid = old.player_uuid AND new.zone_id = old.zone_id AND new.profile_key <> ?) LIMIT ?")) {
            select.setString(1, NO_PROFILE);
            select.setString(2, NO_PROFILE);
            select.setInt(3, limit);
            return ids(select);
        }
    }

    @Override
    public void move(Tx work, ProfileKey from, ProfileKey to, Why why) throws SQLException {
        // what somebody else discovered is not the claimer's
        if (why != Why.COOP_CLAIM) {
            try (PreparedStatement copy = work.connection().prepareStatement(work.dialect().insertIgnore() + " INTO "
                    + TABLE + " (profile_key, player_uuid, zone_id, found_at) SELECT ?, ?, zone_id, found_at FROM "
                    + TABLE + WHOSE)) {
                copy.setString(1, to.scope());
                copy.setString(2, to.player().toString());
                copy.setString(3, from.scope());
                copy.setString(4, from.player().toString());
                copy.executeUpdate();
            }
        }
        if (why != Why.OLD_DATA || !NO_PROFILE.equals(from.scope())) {
            delete(work, from);
        }
    }

    @Override
    public void delete(Tx work, ProfileKey key) throws SQLException {
        try (PreparedStatement delete = whose(work.connection(), "DELETE FROM " + TABLE + WHOSE, key)) {
            delete.executeUpdate();
        }
    }
}
