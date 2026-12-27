package io.paradaux.treasury.find;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class FindResultsMenuTest {
    @Test
    void allPageSizesStayOrderedAndLeaveNavigationFree() {
        for (int count = 1; count <= 45; count++) {
            int previous = -1;
            for (int index = 0; index < count; index++) {
                int slot = FindResultsMenu.resultSlot(index, count);
                assertTrue(slot > previous && slot < 45);
                previous = slot;
            }
        }
        assertEquals(22, FindResultsMenu.resultSlot(0, 1));
        assertEquals(44, FindResultsMenu.resultSlot(44, 45));
    }

    @Test
    void fallbackOnlyMatchesExactStockCompassActions() {
        assertTrue(FindPresentation.stockCompass("compass transit 8 -60 2", true, 8, -60, 2));
        assertTrue(FindPresentation.stockCompass("compass 8 -60 2", false, 8, -60, 2));
        assertFalse(FindPresentation.stockCompass("compass 8 -60 2", true, 8, -60, 2));
        assertFalse(FindPresentation.stockCompass("waypoint 8 -60 2", true, 8, -60, 2));
        assertFalse(FindPresentation.stockCompass("", false, 8, -60, 2));
    }
}
