package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileAnswer;
import com.mystipixel.royalcommon.profile.ProfileKey;
import com.mystipixel.royalcommon.profile.ProfileListener;
import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.storage.DbExecutor;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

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

    /** How long an arrival waits for the database before it counts as an ordinary visit. */
    static final long PATIENCE_MILLIS = 5000;
    private static final long RETRY_MILLIS = 10_000;

    private static final class Loaded {
        final Set<String> zones = ConcurrentHashMap.newKeySet();
        volatile boolean ready;
        long failedAt = -1;
    }

    // decided once: by the database thread when the row is in, or by the main thread when nobody waits for it any more
    private enum Step { WAITING, STORED, GIVEN_UP }

    private static final class Find {
        final ProfileKey key;
        final String zone;
        final long at;
        final Consumer<Boolean> first;
        final AtomicReference<Step> step = new AtomicReference<>(Step.WAITING);

        Find(ProfileKey key, String zone, long at, Consumer<Boolean> first) {
            this.key = key;
            this.zone = zone;
            this.at = at;
            this.first = first;
        }

        boolean giveUp() {
            return step.compareAndSet(Step.WAITING, Step.GIVEN_UP);
        }
    }

    private final DiscoveryTable table;
    private final DbExecutor db;
    private final Listener listener;
    private final LongSupplier clock;
    private ProfileScope scope;
    private final Map<ProfileKey, Loaded> memory = new ConcurrentHashMap<>();
    private final Map<UUID, ProfileKey> last = new HashMap<>();
    private final Set<Find> finds = new LinkedHashSet<>();
    // database thread only: rows that may still be there although nobody was told of the discovery
    private final Set<Find> owed = new LinkedHashSet<>();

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
     * was the first time, also counting other servers on the database. A discovery that isn't stored in time, or before
     * the player leaves or changes profile, is taken back, so that whoever rewards it can do so later.
     */
    void find(UUID player, String zone, Consumer<Boolean> first) {
        ProfileKey key = scope.now(player).key();
        Loaded loaded = key == null ? null : memory.get(key);
        if (loaded == null || !loaded.ready || !loaded.zones.add(zone)) {
            first.accept(false);
            return;
        }
        Find find = new Find(key, zone, clock.getAsLong(), first);
        finds.add(find);
        db.submit("discovery of " + key, () -> store(find))
                .whenCompleteAsync((added, failure) -> stored(find, failure == null && added, failure), db.mainThread());
    }

    // database thread, so what is taken back here is gone before anything asked for later is read or moved
    private boolean store(Find find) throws SQLException {
        if (find.step.get() == Step.GIVEN_UP) {
            return false;
        }
        takeBackOwed();
        boolean added;
        try {
            added = table.add(find.key, find.zone, find.at);
        } catch (SQLException | RuntimeException unknown) {
            owed.add(find);         // the connection can break after the row went in
            throw unknown;
        }
        if (!find.step.compareAndSet(Step.WAITING, Step.STORED) && added) {
            takeBack(find);
        }
        return added;
    }

    // a row that stayed would make the next visit an ordinary one, and its reward would never come
    private void takeBack(Find find) throws SQLException {
        owed.add(find);
        takeBackOwed();
    }

    private void takeBackOwed() throws SQLException {
        for (Find find : List.copyOf(owed)) {
            table.remove(scope.whereNow(find.key), find.zone, find.at);
            owed.remove(find);
        }
    }

    private void stored(Find find, boolean added, Throwable failure) {
        if (!finds.remove(find)) {
            return;
        }
        Loaded now = memory.get(find.key);
        if (now != null && scope.isCurrent(find.key)) {
            if (failure == null) {
                now.zones.add(find.zone);
            } else {
                now.zones.remove(find.zone);
            }
            find.first.accept(added);
            return;
        }
        if (now != null) {
            now.zones.remove(find.zone);
        }
        if (added) {
            db.submit("undo discovery of " + find.key, () -> {
                takeBack(find);
                return null;
            });
        }
        // a finished switch announces the zone again, a move of rows on the same profile does not
        if (find.key.equals(last.get(find.key.player()))) {
            find.first.accept(false);
        }
    }

    // one that is stored already stays: its answer is on the way
    private void giveUp(Predicate<Find> which, boolean tell) {
        for (Find find : List.copyOf(finds)) {
            if (which.test(find) && find.giveUp()) {
                finds.remove(find);
                Loaded loaded = memory.get(find.key);
                if (loaded != null) {
                    loaded.zones.remove(find.zone);
                }
                if (tell) {
                    find.first.accept(false);
                }
            }
        }
    }

    /** Called every second: an arrival doesn't wait for ever on a database that hangs. */
    void tick() {
        long now = clock.getAsLong();
        giveUp(find -> now - find.at >= PATIENCE_MILLIS, true);
    }

    private void read(ProfileKey key) {
        Loaded loaded = new Loaded();
        memory.put(key, loaded);
        last.put(key.player(), key);
        db.submit("discoveries of " + key, () -> {
            takeBackOwed();
            return table.load(key);
        }).whenCompleteAsync((zones, failure) -> {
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
        giveUp(find -> find.key.player().equals(player), false);
        drop(player);
        last.remove(player);
    }

    private void drop(UUID player) {
        memory.keySet().removeIf(key -> key.player().equals(player));
    }

    /** Before the plugin stops: a discovery that isn't stored yet counts as not made. */
    void close() {
        giveUp(find -> true, false);
        memory.clear();
    }

    @Override
    public void loaded(ProfileKey key, boolean join) {
        giveUp(find -> find.key.player().equals(key.player()) && !find.key.equals(key), false);
        drop(key.player());
        if (!key.equals(last.get(key.player()))) {
            listener.changedProfile(key.player());
        }
        read(key);
    }

    @Override
    public void forget(ProfileKey key) {
        // before the rows are moved, so that what is taken back doesn't move along
        giveUp(find -> find.key.equals(key), true);
        memory.remove(key);
    }
}
