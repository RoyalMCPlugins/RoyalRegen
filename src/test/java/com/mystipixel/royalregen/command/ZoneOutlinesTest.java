package com.mystipixel.royalregen.command;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZoneOutlinesTest {

    @Test
    void theOutlineRunsAroundTheOutsideOfBothCornerBlocks() {
        ZoneOutlines.Box box = new ZoneOutlines.Box("w", 0, 0, 0, 2, 0, 0);
        List<double[]> points = ZoneOutlines.edgePoints(box, 1, 0, 0, 48);
        assertEquals(4 * 4 + 4 * 2 + 4 * 2, points.size());
        assertEquals(3.0, points.stream().mapToDouble(p -> p[0]).max().orElseThrow());
        assertEquals(1.0, points.stream().mapToDouble(p -> p[1]).max().orElseThrow());
    }

    @Test
    void aHugeZoneOnlyDrawsWhatIsNear() {
        ZoneOutlines.Box box = new ZoneOutlines.Box("w", -100000, -64, -100000, 0, 320, 0);
        List<double[]> points = ZoneOutlines.edgePoints(box, 0, 64, 0, 48);
        assertTrue(points.size() < 12 * 97, "drew " + points.size());
        assertTrue(points.stream().allMatch(p -> Math.abs(p[0]) <= 48 && Math.abs(p[2]) <= 48));
        assertTrue(ZoneOutlines.edgePoints(box, 500, 64, 500, 48).isEmpty());
    }
}
