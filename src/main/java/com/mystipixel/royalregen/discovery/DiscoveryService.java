package com.mystipixel.royalregen.discovery;

import com.mystipixel.royalcommon.profile.ProfileScope;
import com.mystipixel.royalcommon.storage.Database;
import com.mystipixel.royalcommon.storage.MainQueue;
import com.mystipixel.royalregen.RoyalRegenPlugin;
import com.mystipixel.royalregen.Zone;
import com.mystipixel.royalregen.api.ZoneEnterEvent;
import com.mystipixel.royalregen.util.Text;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Announces a zone when a player walks into it, and remembers which ones they've found. The first
 * visit gets the discovery title; later visits get a shorter one.
 *
 * <p>Zones regenerate and stay protected whatever happens here: without its database this only stops remembering.
 */
public final class DiscoveryService implements Discoveries.Listener {

    // how long an arrival waits for the player's discoveries before it is announced as an ordinary visit
    private static final long HOLD_MILLIS = 5000;
    private static final long REOPEN_TICKS = 60 * 20L;

    private record Arrival(Zone zone, long at) {
    }

    private final RoyalRegenPlugin plugin;
    private final Map<UUID, String> currentZone = new HashMap<>();
    // players in a zone whose discoveries are still being read
    private final Map<UUID, Arrival> held = new HashMap<>();
    // null until the database is open; read by placeholders on any thread
    private volatile DiscoveryStorage storage;
    private boolean started;
    private boolean stopped;

    public DiscoveryService(RoyalRegenPlugin plugin) {
        this.plugin = plugin;
    }

    /** Opens the storage config.yml names. Only the first call counts: changing it takes a restart. */
    public void start() {
        if (started) {
            return;
        }
        started = true;
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::announceHeld, 20L, 20L);
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("storage");
        try {
            boolean mysql = DiscoveryStorage.mysql(config);
            use(DiscoveryStorage.open(config, plugin.getDataFolder(), plugin.getLogger()), mysql);
        } catch (IllegalArgumentException typo) {
            plugin.getLogger().severe(typo.getMessage() + ". Zones work, but nobody discovers one. Fix it and restart.");
        } catch (SQLException | IOException | RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Discovered zones could not be opened. Zones work, but nobody discovers"
                    + " one until this is fixed; it is tried again every minute.", e);
            openLater(config);
        }
    }

    // connecting can take seconds, so not on the main thread once the server runs
    private void openLater(ConfigurationSection config) {
        plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            Database database;
            try {
                database = DiscoveryStorage.open(config, plugin.getDataFolder(), plugin.getLogger());
            } catch (SQLException | RuntimeException stillClosed) {
                if (plugin.isEnabled()) {
                    openLater(config);
                }
                return;
            }
            synchronized (this) {
                if (stopped) {
                    database.close();
                    return;
                }
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    try {
                        use(database, DiscoveryStorage.mysql(config));
                    } catch (SQLException | IOException | RuntimeException e) {
                        plugin.getLogger().log(Level.SEVERE, "Discovered zones could not be opened", e);
                        openLater(config);
                    }
                });
            }
        }, REOPEN_TICKS);
    }

    private void use(Database database, boolean mysql) throws SQLException, IOException {
        storage = new DiscoveryStorage(database, mysql, plugin.getDataFolder(), ProfileScope.builder(plugin),
                MainQueue.bukkit(plugin), this, System::currentTimeMillis, plugin.getLogger());
        plugin.getServer().getOnlinePlayers().forEach(player -> storage.discoveries().status(player.getUniqueId()));
    }

    /** Called as a player changes block, joins or teleports. Cheap when the zone hasn't changed. */
    public void update(Player player, Location at) {
        Zone zone = plugin.zoneAt(at);
        String now = zone == null ? null : zone.id();
        String before = currentZone.get(player.getUniqueId());
        if (Objects.equals(now, before)) {
            return;
        }
        held.remove(player.getUniqueId());
        if (now == null) {
            currentZone.remove(player.getUniqueId());
            return;
        }
        currentZone.put(player.getUniqueId(), now);
        if (zone.announce()) {
            announce(player, zone);
        } else {
            new ZoneEnterEvent(player, now, false).callEvent();
        }
    }

    /** Called as a player joins, so their discoveries are known before they walk anywhere. */
    public void join(Player player) {
        if (storage != null) {
            storage.discoveries().status(player.getUniqueId());
        }
        update(player, player.getLocation());
    }

    private void announce(Player player, Zone zone) {
        UUID id = player.getUniqueId();
        Discoveries discoveries = storage == null ? null : storage.discoveries();
        switch (discoveries == null ? Discoveries.Status.CLOSED : discoveries.status(id)) {
            case LOADING -> held.put(id, new Arrival(zone, System.currentTimeMillis()));
            case CLOSED -> show(player, zone, false);
            case READY -> {
                if (discoveries.found(id).contains(zone.id())) {
                    show(player, zone, false);
                } else {
                    discoveries.find(id, zone.id(), first -> show(player, zone, first));
                }
            }
        }
    }

    private static void show(Player player, Zone zone, boolean first) {
        String heading = first ? zone.discoveryTitle() : zone.displayName();
        String sub = first ? zone.discoverySubtitle() : "";
        player.showTitle(Title.title(
                Text.chat(heading),
                Text.chat(sub),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(first ? 2500 : 1200),
                        Duration.ofMillis(500))));
        new ZoneEnterEvent(player, zone.id(), first).callEvent();
    }

    // other plugins wait for the event, so an arrival isn't held for ever
    private void announceHeld() {
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Arrival> entry : Map.copyOf(held).entrySet()) {
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (now - entry.getValue().at() >= HOLD_MILLIS && held.remove(entry.getKey()) != null && player != null) {
                show(player, entry.getValue().zone(), false);
            }
        }
    }

    @Override
    public void changedProfile(UUID player) {
        currentZone.remove(player);     // the zone they are in may be new to this profile
        held.remove(player);
    }

    @Override
    public void ready(UUID id) {
        Player player = plugin.getServer().getPlayer(id);
        if (player == null) {
            return;
        }
        Arrival arrival = held.remove(id);
        if (arrival != null) {
            announce(player, arrival.zone());
        } else {
            update(player, player.getLocation());
        }
    }

    /** How many of the zones that can be discovered today this player has found on the profile they are on. */
    public int discoveredCount(UUID player) {
        DiscoveryStorage open = storage;
        if (open == null) {
            return 0;
        }
        Set<String> found = open.discoveries().found(player);
        return (int) plugin.zones().stream().filter(z -> z.announce() && found.contains(z.id())).count();
    }

    /** How many loaded zones can be discovered. */
    public int discoverable() {
        return (int) plugin.zones().stream().filter(Zone::announce).count();
    }

    public void forget(Player player) {
        currentZone.remove(player.getUniqueId());       // discoveries are kept
        held.remove(player.getUniqueId());
        if (storage != null) {
            storage.discoveries().quit(player.getUniqueId());
        }
    }

    /** For the staff commands about profiles; null while the database is not open. */
    DiscoveryStorage storage() {
        return storage;
    }

    /** Writes what is left and closes the database. Called on shutdown. */
    public void close() {
        synchronized (this) {
            stopped = true;
        }
        if (storage != null) {
            storage.close();
        }
    }
}
