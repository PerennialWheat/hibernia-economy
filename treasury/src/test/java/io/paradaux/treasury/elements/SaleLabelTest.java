package io.paradaux.treasury.elements;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class SaleLabelTest {
    @Test
    void memoUsesSettledAccountAndPreservesAdminAnonymity() {
        UUID owner = UUID.randomUUID();
        assertThat(ElementsSaleHandler.ownerLabel(false, false, owner, "Firm")).isEqualTo("Firm");
        assertThat(ElementsSaleHandler.ownerLabel(false, false, owner, null)).isEqualTo(owner.toString());
        assertThat(ElementsSaleHandler.ownerLabel(true, false, null, "Hidden")).isEqualTo("Admin Shop");
        assertThat(ElementsSaleHandler.ownerLabel(true, true, null, "City")).isEqualTo("City");
        assertThat(ElementsSaleHandler.ownerLabel(true, true, null, " ")).isEqualTo("Admin Shop");
    }
}
