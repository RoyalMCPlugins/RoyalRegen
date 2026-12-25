package com.mystipixel.royalregen;

import com.mystipixel.royalregen.Requirement.Condition;
import com.mystipixel.royalregen.ZoneDrop.Range;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoneRewardsTest {

    @Test
    void rangesAreReadEitherWayRoundAndRolledInclusively() {
        assertEquals(new Range(2, 2), Range.parse(2));
        assertEquals(new Range(1, 3), Range.parse("3 - 1"));
        assertNull(Range.parse("many"));
        assertNull(Range.parse(-1));
        assertEquals(1, new Range(1, 3).pick(0));
        assertEquals(3, new Range(1, 3).pick(Math.nextDown(1.0)));
        assertEquals(0, Range.NONE.pick(Math.nextDown(1.0)));
    }

    @Test
    void fortuneMultipliesAsOresDo() {
        assertEquals(1, ZoneDrop.fortuneMultiplier(0, Math.nextDown(1.0)));
        // fortune 3 rolls 0 to 4, and 0 and 1 both mean x1
        assertEquals(1, ZoneDrop.fortuneMultiplier(3, 0.39));
        assertEquals(2, ZoneDrop.fortuneMultiplier(3, 0.41));
        assertEquals(4, ZoneDrop.fortuneMultiplier(3, Math.nextDown(1.0)));
    }

    @Test
    void conditionsCompareNumbersAndText() {
        UnaryOperator<String> level = text -> text.replace("%level%", "1,250").replace("%rank%", "VIP");
        assertTrue(Condition.parse("%level% >= 10").holds(level));
        assertFalse(Condition.parse("%level%<10").holds(level));
        assertTrue(Condition.parse("%level% = 1250.0").holds(level));
        assertTrue(Condition.parse("%rank% == vip").holds(level));
        assertFalse(Condition.parse("%rank% != vip").holds(level));
        assertFalse(Condition.parse("%unknown% >= 10").holds(level));
        assertFalse(Condition.parse("%unknown% < 10").holds(level));
        assertNull(Condition.parse("%level%"));
    }

    @Test
    void everyPartOfARequirementHasToHold() {
        Requirement both = new Requirement(Set.of("ecoitems:drill", "minecraft:iron_pickaxe"), "mine.deep", null,
                false, null);
        assertTrue(both.met("ecoitems:drill", "minecraft:stick", p -> true, t -> t));
        assertTrue(both.met("ecoitems:other", "minecraft:iron_pickaxe", p -> true, t -> t));
        assertFalse(both.met("ecoitems:drill", "minecraft:stick", p -> false, t -> t));
        assertFalse(both.met("minecraft:stick", "minecraft:stick", p -> true, t -> t));
        assertFalse(new Requirement(null, null, null, true, null).met("a", "a", p -> true, t -> t));
    }

    @Test
    void aMixPicksByWeightWhateverTheTotal() {
        Map<Material, Double> weights = new LinkedHashMap<>();
        weights.put(Material.STONE, 30.0);
        weights.put(Material.COAL_ORE, 9.0);
        weights.put(Material.DIAMOND_ORE, 1.0);
        OreMix mix = new OreMix(weights);
        assertEquals(List.of(Material.STONE, Material.STONE, Material.COAL_ORE, Material.COAL_ORE,
                Material.DIAMOND_ORE, Material.DIAMOND_ORE), java.util.stream.DoubleStream
                .of(0, 0.749, 0.751, 0.974, 0.976, Math.nextDown(1.0)).mapToObj(mix::pick).toList());
    }
}
