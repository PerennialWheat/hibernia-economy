package io.paradaux.treasury.commands;

import io.paradaux.treasury.services.MembershipService;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class FineAccessTest {
    @ParameterizedTest
    @CsvSource({"false,false,false", "false,true,true", "true,false,true", "true,true,true"})
    void requiresSpendAccessToThisDepartmentOrAdmin(boolean admin, boolean spend, boolean allowed) {
        var membership = mock(MembershipService.class);
        UUID actor = UUID.randomUUID();
        if (!admin) when(membership.canSpend(42, actor)).thenReturn(spend);
        assertThat(FineCommand.canFineFrom(admin, membership, 42, actor)).isEqualTo(allowed);
        if (admin) verifyNoInteractions(membership);
        else verify(membership).canSpend(42, actor);
    }
}
