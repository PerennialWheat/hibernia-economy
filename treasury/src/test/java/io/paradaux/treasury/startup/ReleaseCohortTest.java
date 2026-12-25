package io.paradaux.treasury.startup;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ReleaseCohortTest {
    @Test
    void neoForgeRequiresTheThreeMatchedEconomyModsOnly() {
        var versions = java.util.Map.of("treasury", "v", "business", "v", "treasuryapi", "v");
        ReleaseCohort.verifyNeoForge("v", versions::get);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ReleaseCohort.verifyNeoForge("v", mod -> "business".equals(mod) ? null : "v"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> ReleaseCohort.verifyNeoForge("v", mod -> "treasuryapi".equals(mod) ? "old" : "v"));
    }

    @Test
    void acceptsOneCompleteRelease() {
        assertThatCode(() -> ReleaseCohort.verify("release-42", name -> "release-42"))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsMissingOrMixedPlugins() {
        for (String member : new String[] {"Treasury", "Business", "ChestShop", "TreasuryAPI"}) {
            assertThatThrownBy(() -> ReleaseCohort.verify("new", name -> name.equals(member) ? "old" : "new"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(member);
            assertThatThrownBy(() -> ReleaseCohort.verify("new", name -> name.equals(member) ? null : "new"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(member);
        }
    }

    @Test
    void namesEveryBadMemberWithItsReason() {
        assertThatThrownBy(() -> ReleaseCohort.verify("new", name -> switch (name) {
                    case "Business" -> null;
                    case "ChestShop" -> "old";
                    default -> "new";
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Business is not installed or failed to load")
                .hasMessageContaining("ChestShop is old, expected new")
                .hasMessageNotContaining("Treasury is")
                .hasMessageNotContaining("TreasuryAPI is");
    }
}
