package com.mystipixel.royalregen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds the zone at a block without walking every zone: cornered zones are filed under each chunk
 * they touch, so an explosion's few hundred blocks cost a map lookup each. Whole-world zones, and
 * zones too large to file chunk by chunk, are checked one by one. Where zones overlap, the one listed
 * first in config.yml wins, as it always has. Immutable; rebuilt on reload.
 */
final class ZoneIndex {

    // 128 x 128 chunks (2048 blocks a side); a bigger zone is checked directly instead
    static final long MAX_INDEXED_CHUNKS = 128L * 128L;

    // order is the zone's position in config.yml, so overlaps resolve as a linear scan would
    private record Entry(Zone zone, int order) {
    }

    private record WorldZones(Map<Long, Entry[]> byChunk, Entry[] unindexed) {
    }

    private static final Entry[] NONE = new Entry[0];

    private final Map<String, WorldZones> worlds;

    private ZoneIndex(Map<String, WorldZones> worlds) {
        this.worlds = worlds;
    }

    static ZoneIndex of(List<Zone> zones) {
        Map<String, Map<Long, List<Entry>>> chunks = new HashMap<>();
        Map<String, List<Entry>> unindexed = new HashMap<>();
        for (int i = 0; i < zones.size(); i++) {
            Zone zone = zones.get(i);
            Entry entry = new Entry(zone, i);
            String world = key(zone.world());
            if (zone.wholeWorld() || chunkCount(zone) > MAX_INDEXED_CHUNKS) {
                unindexed.computeIfAbsent(world, w -> new ArrayList<>()).add(entry);
                continue;
            }
            Map<Long, List<Entry>> byChunk = chunks.computeIfAbsent(world, w -> new HashMap<>());
            for (int cx = zone.minX() >> 4; cx <= zone.maxX() >> 4; cx++) {
                for (int cz = zone.minZ() >> 4; cz <= zone.maxZ() >> 4; cz++) {
                    byChunk.computeIfAbsent(chunkKey(cx, cz), k -> new ArrayList<>(1)).add(entry);
                }
            }
        }
        Map<String, WorldZones> worlds = new HashMap<>();
        for (String world : union(chunks.keySet(), unindexed.keySet())) {
            Map<Long, Entry[]> byChunk = new HashMap<>();
            chunks.getOrDefault(world, Map.of()).forEach((k, list) -> byChunk.put(k, list.toArray(NONE)));
            worlds.put(world, new WorldZones(byChunk, unindexed.getOrDefault(world, List.of()).toArray(NONE)));
        }
        return new ZoneIndex(worlds);
    }

    /** The first-listed zone containing this block, or null. */
    Zone at(String world, int x, int y, int z) {
        WorldZones zones = worlds.get(key(world));
        if (zones == null) {
            return null;
        }
        Entry best = first(zones.byChunk().getOrDefault(chunkKey(x >> 4, z >> 4), NONE), x, y, z);
        Entry other = first(zones.unindexed(), x, y, z);
        if (other != null && (best == null || other.order() < best.order())) {
            best = other;
        }
        return best == null ? null : best.zone();
    }

    // entries are in config order, so the first match is the earliest
    private static Entry first(Entry[] entries, int x, int y, int z) {
        for (Entry entry : entries) {
            if (entry.zone().wholeWorld() || entry.zone().containsXyz(x, y, z)) {
                return entry;
            }
        }
        return null;
    }

    static long chunkCount(Zone zone) {
        long width = (long) (zone.maxX() >> 4) - (zone.minX() >> 4) + 1;
        long depth = (long) (zone.maxZ() >> 4) - (zone.minZ() >> 4) + 1;
        return width * depth;
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) | (cz & 0xFFFFFFFFL);
    }

    // Zone.contains matches world names ignoring case
    private static String key(String world) {
        return world.toLowerCase(Locale.ROOT);
    }

    private static List<String> union(java.util.Set<String> a, java.util.Set<String> b) {
        java.util.Set<String> all = new java.util.HashSet<>(a);
        all.addAll(b);
        return new ArrayList<>(all);
    }
}
