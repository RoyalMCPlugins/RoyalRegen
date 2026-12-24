package com.mystipixel.royalregen;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AttachedBlocksTest {

    private static BlockData rail(Rail.Shape shape) {
        return (BlockData) Proxy.newProxyInstance(Rail.class.getClassLoader(), new Class<?>[]{Rail.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getShape")) {
                        return shape;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void aRailStandsOnTheBlockBelowAndASlopeAlsoLeansOnTheOneItClimbs() {
        assertTrue(RegenListener.restsOn(rail(Rail.Shape.NORTH_SOUTH), BlockFace.UP));
        assertFalse(RegenListener.restsOn(rail(Rail.Shape.NORTH_SOUTH), BlockFace.SOUTH));
        // the rail is west of the block and climbs east, onto it
        assertTrue(RegenListener.restsOn(rail(Rail.Shape.ASCENDING_EAST), BlockFace.WEST));
        assertFalse(RegenListener.restsOn(rail(Rail.Shape.ASCENDING_EAST), BlockFace.EAST));
        assertFalse(RegenListener.restsOn(rail(Rail.Shape.ASCENDING_EAST), BlockFace.DOWN));
    }

    @Test
    void onlyRailsAndFlatRedstoneVanishWithoutAnEvent() {
        for (Material type : List.of(Material.RAIL, Material.POWERED_RAIL, Material.REDSTONE_WIRE,
                Material.REPEATER, Material.COMPARATOR)) {
            assertTrue(RegenListener.popsSilently(type), type.name());
        }
        for (Material type : List.of(Material.TORCH, Material.LANTERN, Material.OAK_WALL_SIGN, Material.STONE)) {
            assertFalse(RegenListener.popsSilently(type), type.name());
        }
    }

    @Test
    void aVinesBodyAndTipShareOneTip() {
        assertEquals(Material.KELP, RegenService.tipOf(Material.KELP_PLANT));
        assertEquals(Material.CAVE_VINES, RegenService.tipOf(Material.CAVE_VINES));
        assertNull(RegenService.tipOf(Material.SUGAR_CANE));
    }
}
