package com.mystipixel.royalregen.command;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Draws the edges of a box in particles that only one player sees. */
final class ZoneOutlines implements Listener {

    /** Inclusive block corners, min first. */
    record Box(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        static Box of(Location a, Location b) {
            return new Box(a.getWorld().getName(), Math.min(a.getBlockX(), b.getBlockX()),
                    Math.min(a.getBlockY(), b.getBlockY()), Math.min(a.getBlockZ(), b.getBlockZ()),
                    Math.max(a.getBlockX(), b.getBlockX()), Math.max(a.getBlockY(), b.getBlockY()),
                    Math.max(a.getBlockZ(), b.getBlockZ()));
        }
    }

    private record Shown(Box box, long until) {
    }

    private static final long SHOW_MILLIS = 30_000;
    private static final int RANGE = 48;
    private static final Particle.DustOptions DUST = new Particle.DustOptions(Color.fromRGB(0xFFC83D), 1.2f);

    private final Plugin plugin;
    private final Map<UUID, Shown> shown = new HashMap<>();
    private BukkitTask task;

    ZoneOutlines(Plugin plugin) {
        this.plugin = plugin;
    }

    void show(Player player, Box box) {
        shown.put(player.getUniqueId(), new Shown(box, System.currentTimeMillis() + SHOW_MILLIS));
        if (task == null) {
            task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::draw, 1L, 10L);
        }
    }

    boolean hide(Player player) {
        return shown.remove(player.getUniqueId()) != null;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        hide(event.getPlayer());
    }

    private void draw() {
        long now = System.currentTimeMillis();
        shown.values().removeIf(s -> now > s.until());
        if (shown.isEmpty()) {
            task.cancel();
            task = null;
            return;
        }
        shown.forEach((id, s) -> {
            Player player = plugin.getServer().getPlayer(id);
            if (player == null || !player.getWorld().getName().equals(s.box().world())) {
                return;
            }
            Location at = player.getLocation();
            for (double[] p : edgePoints(s.box(), at.getX(), at.getY(), at.getZ(), RANGE)) {
                player.spawnParticle(Particle.DUST, p[0], p[1], p[2], 1, 0, 0, 0, 0, DUST);
            }
        });
    }

    /**
     * One point per block along the twelve edges, no further than {@code range} from the viewer on any axis,
     * so the size of the zone doesn't matter.
     */
    static List<double[]> edgePoints(Box box, double px, double py, double pz, int range) {
        double[] lo = {box.minX(), box.minY(), box.minZ()};
        double[] hi = {box.maxX() + 1.0, box.maxY() + 1.0, box.maxZ() + 1.0};
        double[] eye = {px, py, pz};
        List<double[]> points = new ArrayList<>();
        for (int axis = 0; axis < 3; axis++) {
            int b = (axis + 1) % 3;
            int c = (axis + 2) % 3;
            double from = Math.max(lo[axis], Math.ceil(eye[axis] - range));
            double to = Math.min(hi[axis], Math.floor(eye[axis] + range));
            for (double vb : new double[]{lo[b], hi[b]}) {
                for (double vc : new double[]{lo[c], hi[c]}) {
                    if (Math.abs(vb - eye[b]) > range || Math.abs(vc - eye[c]) > range) {
                        continue;
                    }
                    for (double v = from; v <= to; v++) {
                        double[] point = new double[3];
                        point[axis] = v;
                        point[b] = vb;
                        point[c] = vc;
                        points.add(point);
                    }
                }
            }
        }
        return points;
    }
}
