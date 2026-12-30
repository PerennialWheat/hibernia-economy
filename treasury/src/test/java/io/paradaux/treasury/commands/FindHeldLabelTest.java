package io.paradaux.treasury.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.paradaux.treasury.elements.ElementsItemMapper.Identity;
import org.junit.jupiter.api.Test;

class FindHeldLabelTest {
    @Test
    void moddedTitleOmitsTheComponentHashEvenWhenTheNameIsBlank() {
        String key = "ae2:fluix_crystal#b2fbe6bd8b";
        assertEquals("Fluix Crystal", FindCommand.heldLabel(
                new Identity("ae2:fluix_crystal", key, "Fluix Crystal", true, null)));
        assertEquals("ae2:fluix_crystal", FindCommand.heldLabel(
                new Identity("ae2:fluix_crystal", key, " ", true, null)));
    }

    @Test
    void vanillaMaterialCodesKeepTheirExistingTitles() {
        assertEquals("IRON_INGOT", FindCommand.heldLabel(
                new Identity("IRON_INGOT", "IRON_INGOT", "Iron Ingot", false, null)));
    }
}
