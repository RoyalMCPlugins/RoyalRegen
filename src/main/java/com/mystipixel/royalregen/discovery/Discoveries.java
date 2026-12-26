package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileAnswer;
import com.mystipixel.royalcommon.profile.ProfileKey;
import com.mystipixel.royalcommon.profile.ProfileListener;
import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.storage.DbExecutor;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The zones online players have discovered: per profile where RoyalSkyblock runs, per player everywhere else.
 * Main thread, apart from {@link #found}.
 */
final class Discoveries implements ProfileListener {

    enum Status {
        READY,
        /** Known in a moment; {@link Listener#ready} follows. */
        LOADING,
        /** Not known, and nothing is remembered: RoyalSkyblock is missing or off, or the database doesn't answer. */
        CLOSED
    }

    interface Listener {
        /** The player is on another profile than before. */
        void changedProfile(UUID player);

        void ready(UUID player);
    }

    private static final long RETRY_MILLIS = 10_000;

    private static final class Loaded {
        final Set<String> zones = ConcurrentHashMap.newKeySet();
        volatile boolean ready;
        long failedAt = -1;
    }

    private final DiscoveryTable table;
    private final DbExecutor db;
    private final Listener listener;
    private final LongSupplier clock;
    private ProfileScope scope;
    private final Map<ProfileKey, Loaded> memory = new ConcurrentHashMap<>();
    private final Map<UUID, ProfileKey> last = new HashMap<>();

    Discoveries(DiscoveryTable table, DbExecutor db, Listener listener, LongSupplier clock) {
        this.table = table;
        this.db = db;
        this.listener = listener;
        this.clock = clock;
    }

    /** Set before {@link ProfileScope#start}, which already reports players who are online. */
    void use(ProfileScope profiles) {
        this.scope = profiles;
    }

    /** Starts reading when nobody has yet. */
    Status status(UUID player) {
        ProfileAnswer now = scope.now(player);
        if (!now.ready()) {
            return now.reason().passing() ? Status.LOADING : Status.CLOSED;
        }
        Loaded loaded = memory.get(now.key());
        if (loaded == null || loaded.failedAt >= 0 && clock.getAsLong() - loaded.failedAt >= RETRY_MILLIS) {
            read(now.key());
            return Status.LOADING;
        }
        return loaded.ready ? Status.READY : loaded.failedAt >= 0 ? Status.CLOSED : Status.LOADING;
    }

    /** The zones of the profile the player is on, empty while they aren't known. Any thread. */
    Set<String> found(UUID player) {
        ProfileKey key = scope.now(player).key();
        Loaded loaded = key == null ? null : memory.get(key);
        return loaded == null || !loaded.ready ? Set.of() : loaded.zones;
    }

    /**
     * Remembers a zone that {@link #found} doesn't have, while {@link Status#READY}. {@code first} hears whether this
     * was the first time, also counting other servers on the database. When the player has left or changed profile before
     * that is known, it is taken back and {@code first} hears nothing, so whoever rewards a discovery can do it later.
     */
    void find(UUID player, String zone, Consumer<Boolean> first) {
        ProfileKey key = scope.now(player).key();
        Loaded loaded = key == null ? null : memory.get(key);
        if (loaded == null || !loaded.ready || !loaded.zones.add(zone)) {
            first.accept(false);
            return;
        }
        db.submit("discovery of " + key, () -> table.add(key, zone, System.currentTimeMillis()))
                .whenCompleteAsync((added, failure) -> {
                    if (memory.get(key) == loaded && scope.isCurrent(key)) {
                        if (failure != null) {
                            loaded.zones.remove(zone);
                        }
                        first.accept(failure == null && added);
                    } else if (failure == null && added) {
                        db.submit("undo discovery of " + key, () -> {
                            table.remove(key, zone);
                            return null;
                        });
                    }
                }, db.mainThread());
    }

    private void read(ProfileKey key) {
        Loaded loaded = new Loaded();
        memory.put(key, loaded);
        last.put(key.player(), key);
        db.submit("discoveries of " + key, () -> table.load(key)).whenCompleteAsync((zones, failure) -> {
            if (memory.get(key) != loaded) {
                return;
            }
            if (failure != null) {
                loaded.failedAt = clock.getAsLong();
            } else {
                loaded.zones.addAll(zones);
                loaded.ready = true;
            }
            if (scope.isCurrent(key)) {
                listener.ready(key.player());
            }
        }, db.mainThread());
    }

    /** The player left the server. */
    void quit(UUID player) {
        drop(player);
        last.remove(player);
    }

    private void drop(UUID player) {
        memory.keySet().removeIf(key -> key.player().equals(player));
    }

    /** Before the plugin stops: a discovery that isn't stored yet counts as not made. */
    void close() {
        memory.clear();
    }

    @Override
    public void loaded(ProfileKey key, boolean join) {
        drop(key.player());
        if (!key.equals(last.get(key.player()))) {
            listener.changedProfile(key.player());
        }
        read(key);
    }

    @Override
    public void forget(ProfileKey key) {
        memory.remove(key);
    }
}
