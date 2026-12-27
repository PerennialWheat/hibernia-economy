package io.paradaux.treasury.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import io.paradaux.treasury.api.BalanceDisplayApi;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TreasuryPlaceholdersTest {
    @Test
    void formatsTheSharedSnapshotAndHandlesUnknownAndColdRequests() {
        BalanceDisplayApi api = mock(BalanceDisplayApi.class);
        UUID uuid = UUID.randomUUID();
        var expansion = new TreasuryPlaceholders(api);
        assertThat(expansion.onRequest(uuid, "unknown")).isNull();
        assertThat(expansion.onRequest(null, "balance")).isEmpty();
        verifyNoInteractions(api);
        assertThat(expansion.onRequest(uuid, "balance")).isEmpty();
        when(api.getCachedBalance(uuid)).thenReturn(new BigDecimal("1234567.895"));
        assertThat(expansion.onRequest(uuid, "balance")).isEqualTo("1234567.90");
        assertThat(expansion.onRequest(uuid, "balance_commas")).isEqualTo("1,234,567.90");
        when(api.getCachedBalance(uuid)).thenReturn(BigDecimal.ZERO);
        assertThat(expansion.onRequest(uuid, "balance")).isEqualTo("0.00");
    }
}
