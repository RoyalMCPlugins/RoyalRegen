package com.mystipixel.royalregen;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/** What players see and hear when a zone's block comes back. Either half may be null. */
public record ReturnEffect(Particle particle, int count, String sound, float volume, float pitch) {

    // a mine can bring back thousands of blocks in one go
    private static final int MOST_PARTICLES_AT_ONCE = 100;

    static ReturnEffect load(ConfigurationSection sec, String zone, Logger logger) {
        if (sec == null || !sec.getBoolean("enabled", true)) {
            return null;
        }
        String where = "Zone '" + zone + "' return-effect: ";
        Particle particle = null;
        String particleName = sec.getString("particle", "");
        if (!particleName.isBlank()) {
            NamespacedKey key = NamespacedKey.fromString(particleName.strip().toLowerCase(Locale.ROOT));
            particle = key == null ? null : Registry.PARTICLE_TYPE.get(key);
            if (particle == null || particle.getDataType() != Void.class) {
                logger.warning(where + "'" + particleName + "' " + (particle == null ? "isn't a particle"
                        : "needs more settings than a name") + ", showing none.");
                particle = null;
            }
        }
        String sound = null;
        String soundName = sec.getString("sound", "");
        if (!soundName.isBlank()) {
            NamespacedKey key = NamespacedKey.fromString(soundName.strip().toLowerCase(Locale.ROOT));
            // other namespaces come from a resource pack, which the server doesn't know
            if (key == null || key.getNamespace().equals(NamespacedKey.MINECRAFT)
                    && Registry.SOUND_EVENT.get(key) == null) {
                logger.warning(where + "'" + soundName + "' isn't a sound, playing none.");
            } else {
                sound = key.toString();
            }
        }
        if (particle == null && sound == null) {
            return null;
        }
        return new ReturnEffect(particle, Math.max(1, Math.min(100, sec.getInt("count", 6))), sound,
                (float) sec.getDouble("volume", 0.6), (float) sec.getDouble("pitch", 1.2));
    }

    /** Play for blocks that came back together: one sound per chunk, and a limited number of particle bursts. */
    void play(List<Block> blocks) {
        Set<List<Object>> heard = new HashSet<>();
        int shown = 0;
        for (Block block : blocks) {
            Location middle = block.getLocation().add(0.5, 0.5, 0.5);
            if (particle != null && shown++ < MOST_PARTICLES_AT_ONCE) {
                block.getWorld().spawnParticle(particle, middle, count, 0.4, 0.4, 0.4, 0);
            }
            if (sound != null && heard.add(List.of(block.getWorld().getUID(),
                    block.getX() >> 4, block.getZ() >> 4))) {
                block.getWorld().playSound(middle, sound, SoundCategory.BLOCKS, volume, pitch);
            }
        }
    }
}
