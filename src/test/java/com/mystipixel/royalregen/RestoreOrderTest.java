package com.mystipixel.royalregen;

import com.mystipixel.royalregen.RegenService.Spot;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RestoreOrderTest {

    private static Spot at(int y) {
        return new Spot("world", 0, y, 0);
    }

    @Test
    void aCaneTopWaitsWhileTheBaseBelowItIsStillPending() {
        // top broken at 0 s (due now), base and middle broken at 60 s (due later)
        Map<Spot, Material> due = Map.of(at(66), Material.SUGAR_CANE);
        Set<Spot> pending = Set.of(at(64), at(65), at(66));
        assertEquals(List.of(), RegenService.restoreOrder(due, pending));
    }

    @Test
    void aWholeColumnComesBackBottomUpInOnePassWhateverTheInsertionOrder() {
        Map<Spot, Material> due = new LinkedHashMap<>();
        due.put(at(66), Material.SUGAR_CANE);           // recorded first: broken first
        due.put(at(64), Material.SUGAR_CANE);
        due.put(at(65), Material.SUGAR_CANE);
        assertEquals(List.of(at(64), at(65), at(66)), RegenService.restoreOrder(due, due.keySet()));
    }

    @Test
    void cactusAndBambooWaitTheSameWay() {
        for (Material type : List.of(Material.CACTUS, Material.BAMBOO, Material.KELP_PLANT)) {
            Map<Spot, Material> due = Map.of(at(71), type);
            assertEquals(List.of(), RegenService.restoreOrder(due, Set.of(at(70), at(71))), type.name());
        }
    }

    @Test
    void aBlockThatDoesNotStandOnAnythingDoesNotWait() {
        // ore above a pending ore block is a mine, not a plant
        Map<Spot, Material> due = Map.of(at(11), Material.IRON_ORE);
        assertEquals(List.of(at(11)), RegenService.restoreOrder(due, Set.of(at(10), at(11))));
    }

    @Test
    void aPlantOnUnpendingGroundComesBackOnItsOwnTimer() {
        Map<Spot, Material> due = Map.of(at(65), Material.SUGAR_CANE);
        assertEquals(List.of(at(65)), RegenService.restoreOrder(due, Set.of(at(65))));
    }

    @Test
    void anotherColumnDoesNotHoldItBack() {
        Spot beside = new Spot("world", 1, 64, 0);
        Spot otherWorld = new Spot("other", 0, 64, 0);
        Map<Spot, Material> due = Map.of(at(65), Material.SUGAR_CANE);
        assertEquals(List.of(at(65)), RegenService.restoreOrder(due, Set.of(at(65), beside, otherWorld)));
    }
}
