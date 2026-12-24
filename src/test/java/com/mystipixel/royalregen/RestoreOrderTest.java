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
        assertEquals(List.of(), RegenService.restoreOrder(due, pending::contains));
    }

    @Test
    void aWholeColumnComesBackBottomUpInOnePassWhateverTheInsertionOrder() {
        Map<Spot, Material> due = new LinkedHashMap<>();
        due.put(at(66), Material.SUGAR_CANE);           // recorded first: broken first
        due.put(at(64), Material.SUGAR_CANE);
        due.put(at(65), Material.SUGAR_CANE);
        assertEquals(List.of(at(64), at(65), at(66)), RegenService.restoreOrder(due, due::containsKey));
    }

    @Test
    void otherPlantsRailsAndRedstoneWaitTheSameWay() {
        for (Material type : List.of(Material.CACTUS, Material.BAMBOO, Material.KELP,
                Material.KELP_PLANT, Material.TWISTING_VINES, Material.TWISTING_VINES_PLANT, Material.RAIL,
                Material.REDSTONE_WIRE)) {
            Map<Spot, Material> due = Map.of(at(71), type);
            assertEquals(List.of(), RegenService.restoreOrder(due, Set.of(at(70), at(71))::contains), type.name());
        }
    }

    @Test
    void aBlockThatDoesNotStandOnAnythingDoesNotWait() {
        // ore above a pending ore block is a mine, not a plant
        Map<Spot, Material> due = Map.of(at(11), Material.IRON_ORE);
        assertEquals(List.of(at(11)), RegenService.restoreOrder(due, Set.of(at(10), at(11))::contains));
    }

    @Test
    void aPlantOnUnpendingGroundComesBackOnItsOwnTimer() {
        Map<Spot, Material> due = Map.of(at(65), Material.SUGAR_CANE);
        assertEquals(List.of(at(65)), RegenService.restoreOrder(due, Set.of(at(65))::contains));
    }

    @Test
    void anotherColumnDoesNotHoldItBack() {
        Spot beside = new Spot("world", 1, 64, 0);
        Spot otherWorld = new Spot("other", 0, 64, 0);
        Map<Spot, Material> due = Map.of(at(65), Material.SUGAR_CANE);
        assertEquals(List.of(at(65)), RegenService.restoreOrder(due, Set.of(at(65), beside, otherWorld)::contains));
    }

    @Test
    void groundThatIsDueComesBackFirstAndThePlantFollows() {
        Map<Spot, Material> due = new LinkedHashMap<>();
        due.put(at(64), Material.SUGAR_CANE);
        due.put(at(63), Material.SAND);
        assertEquals(List.of(at(63), at(64)), RegenService.restoreOrder(due, due::containsKey));
    }

    @Test
    void aPieceThatIsStillGrowingBackHoldsBackEverythingAboveIt() {
        Map<Spot, Material> due = new LinkedHashMap<>();
        due.put(at(64), Material.SUGAR_CANE);
        due.put(at(66), Material.SUGAR_CANE);
        Set<Spot> pending = Set.of(at(64), at(65), at(66));      // 65 is not due yet
        assertEquals(List.of(at(64)), RegenService.restoreOrder(due, pending::contains));
    }

    @Test
    void twoColumnsDueTogetherBothComeBackWhole() {
        Spot b0 = new Spot("world", 5, 64, 5);
        Spot b1 = new Spot("world", 5, 65, 5);
        Map<Spot, Material> due = new LinkedHashMap<>();
        due.put(at(65), Material.CACTUS);
        due.put(b1, Material.CACTUS);
        due.put(at(64), Material.CACTUS);
        due.put(b0, Material.CACTUS);
        List<Spot> order = RegenService.restoreOrder(due, due::containsKey);
        assertEquals(4, order.size());
        assertEquals(true, order.indexOf(at(64)) < order.indexOf(at(65)));
        assertEquals(true, order.indexOf(b0) < order.indexOf(b1));
    }

    @Test
    void aHangingVineWaitsForThePieceAboveIt() {
        // bottom segment cut first (due now), the segment it hangs from cut later (still pending)
        Map<Spot, Material> due = Map.of(at(60), Material.WEEPING_VINES);
        assertEquals(List.of(), RegenService.restoreOrder(due, Set.of(at(60), at(61))::contains));
    }

    @Test
    void aHangingColumnComesBackTopDownInOnePass() {
        Map<Spot, Material> due = new LinkedHashMap<>();
        due.put(at(58), Material.CAVE_VINES);
        due.put(at(60), Material.CAVE_VINES_PLANT);
        due.put(at(59), Material.CAVE_VINES_PLANT);
        due.put(at(61), Material.STONE);                // the ceiling it hangs from
        assertEquals(List.of(at(61), at(60), at(59), at(58)), RegenService.restoreOrder(due, due::containsKey));
    }

    @Test
    void aHangingPlantDoesNotWaitOnTheBlockBelowIt() {
        Map<Spot, Material> due = Map.of(at(60), Material.WEEPING_VINES);
        assertEquals(List.of(at(60)), RegenService.restoreOrder(due, Set.of(at(59), at(60))::contains));
    }

    @Test
    void anAdminsEditDropsTheRestOfThePlantThatStoodOnIt() {
        Map<Spot, Material> pending = new LinkedHashMap<>();
        pending.put(at(64), Material.SUGAR_CANE);
        pending.put(at(65), Material.SUGAR_CANE);
        pending.put(at(66), Material.SUGAR_CANE);
        pending.put(at(67), Material.STONE);
        assertEquals(true, RegenService.forget(pending, at(64), type -> type, type -> null));
        assertEquals(Set.of(at(67)), pending.keySet());
    }

    @Test
    void anAdminsEditDropsTheVineBelowButNotWhatStandsOnIt() {
        Map<Spot, Material> pending = new LinkedHashMap<>();
        pending.put(at(63), Material.WEEPING_VINES);
        pending.put(at(64), Material.WEEPING_VINES_PLANT);
        pending.put(at(66), Material.STONE);
        // the ceiling itself was not pending, the admin just built there
        assertEquals(true, RegenService.forget(pending, at(65), type -> type, type -> null));
        assertEquals(Set.of(at(66)), pending.keySet());
        assertEquals(false, RegenService.forget(pending, at(65), type -> type, type -> null));
    }
}
