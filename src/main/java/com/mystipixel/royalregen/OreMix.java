package com.mystipixel.royalregen;

import org.bukkit.Material;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.configuration.ConfigurationSection;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Blocks that take each other's place: harvesting any of them brings back one picked by weight.
 *
 * @param weights block to weight; they don't have to add up to 100
 */
public record OreMix(Map<Material, Double> weights) {

    /** {@code roll} is uniform in [0, 1). */
    Material pick(double roll) {
        double left = roll * weights.values().stream().mapToDouble(Double::doubleValue).sum();
        Material last = null;
        for (Map.Entry<Material, Double> entry : weights.entrySet()) {
            last = entry.getKey();
            left -= entry.getValue();
            if (left < 0) {
                break;
            }
        }
        return last;
    }

    /** Read a zone's {@code mixes:}, by block. {@code listed} are the blocks harvestable there. */
    static Map<Material, OreMix> load(ConfigurationSection sec, String zone, Set<Material> listed, Logger logger) {
        Map<Material, OreMix> byBlock = new HashMap<>();
        if (sec == null) {
            return byBlock;
        }
        for (String name : sec.getKeys(false)) {
            String where = "Zone '" + zone + "' mix '" + name + "': ";
            ConfigurationSection entries = sec.getConfigurationSection(name);
            if (entries == null) {
                logger.warning(where + "it needs blocks with a weight each, such as minecraft:stone: 90. Skipping it.");
                continue;
            }
            Map<Material, Double> weights = new LinkedHashMap<>();
            for (String key : entries.getKeys(false)) {
                Material material = Zone.material(key);
                String problem = null;
                if (material == null || !material.isBlock()) {
                    problem = "isn't a block";
                } else if (!(entries.get(key) instanceof Number weight) || weight.doubleValue() <= 0) {
                    problem = "needs a weight above 0";
                } else if (!listed.contains(material)) {
                    // it would come back once and then be stuck there
                    problem = "isn't under this zone's blocks:, so players couldn't harvest it";
                } else if (byBlock.containsKey(material)) {
                    problem = "is already in another mix of this zone";
                } else if (!standsAlone(material)) {
                    problem = "isn't a plain solid block";
                }
                if (problem != null) {
                    logger.warning(where + "'" + key + "' " + problem + ", leaving it out.");
                    continue;
                }
                weights.put(material, entries.getDouble(key));
            }
            OreMix mix = new OreMix(weights);
            weights.keySet().forEach(material -> byBlock.put(material, mix));
        }
        return byBlock;
    }

    private static boolean standsAlone(Material material) {
        BlockData data = material.createBlockData();
        return material.isSolid() && !RegenListener.multiBlock(material) && !RegenService.STACKED.contains(material)
                && !(data instanceof Bisected) && !(data instanceof Bed) && !(data instanceof Ageable);
    }
}
