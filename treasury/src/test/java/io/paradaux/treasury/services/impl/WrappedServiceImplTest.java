package io.paradaux.treasury.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.paradaux.treasury.api.FeatureFlagApi;
import io.paradaux.treasury.mappers.WrappedMapper;
import io.paradaux.treasury.mappers.WrappedRow;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** The parts of the service that need no database; the SQL is covered by {@code WrappedServiceIT}. */
@ExtendWith(MockitoExtension.class)
class WrappedServiceImplTest {

    private static final String GOOD = "{\"v\":1,\"screens\":[{\"title\":\"T\",\"lines\":[[{\"t\":\"x\"}]]}]}";

    @Mock
    WrappedMapper mapper;

    @Mock
    FeatureFlagApi flags;

    private final UUID uuid = UUID.randomUUID();
    private WrappedServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new WrappedServiceImpl(mapper, flags);
    }

    @Test
    void flagOffTouchesNoMapperMethod() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(false);

        assertThat(service.open(uuid)).isEmpty();
        assertThat(service.pendingReminder(uuid)).isEmpty();

        verifyNoInteractions(mapper);
    }

    @Test
    void unusableRecapIsAbsentAndIsNotMarkedOpened() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(mapper.findCurrent(uuid, 14)).thenReturn(new WrappedRow(2026, "{\"v\":2}", false, true));

        assertThat(service.open(uuid)).isEmpty();
        assertThat(service.pendingReminder(uuid)).isEmpty();

        verify(mapper, never()).markOpened(any(), anyInt());
    }

    @Test
    void unusableRecapIsLoggedOnceForEachPlayerAndNeverItsText() {
        UUID other = UUID.randomUUID();
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(mapper.findCurrent(uuid, 14))
                .thenReturn(new WrappedRow(2026, "{\"v\":2,\"note\":\"stored text\"}", false, true));
        when(mapper.findCurrent(other, 14)).thenReturn(new WrappedRow(2026, "not json, stored text", false, true));

        // A login asks once and the command asks again; only the first of them is worth a line.
        String logged = loggedDuring(() -> {
            service.pendingReminder(uuid);
            service.open(uuid);
            service.pendingReminder(uuid);
            service.open(other);
        });

        assertThat(logged).containsOnlyOnce(uuid.toString()).containsOnlyOnce(other.toString());
        assertThat(logged).contains("edition 2026").doesNotContain("stored text");
    }

    @Test
    void usableRecapIsNotLoggedAsUnusable() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(mapper.findCurrent(uuid, 14)).thenReturn(new WrappedRow(2026, GOOD, false, true));

        String logged = loggedDuring(() -> {
            service.pendingReminder(uuid);
            service.open(uuid);
        });

        assertThat(logged).doesNotContain(uuid.toString());
    }

    /** Capture this service only, independent of the console stream selected by NeoForge. */
    private static String loggedDuring(Runnable work) {
        var logger = (org.apache.logging.log4j.core.Logger)
                org.apache.logging.log4j.LogManager.getLogger(WrappedServiceImpl.class);
        var captured = new ByteArrayOutputStream();
        var appender = org.apache.logging.log4j.core.appender.OutputStreamAppender.newBuilder()
                .setName("wrapped-log-test")
                .setTarget(captured)
                .build();
        appender.start();
        logger.addAppender(appender);
        try {
            work.run();
        } finally {
            logger.removeAppender(appender);
            appender.stop();
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void openMarksTheEditionJustRead() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(mapper.findCurrent(uuid, 14)).thenReturn(new WrappedRow(2026, GOOD, false, false));

        var edition = service.open(uuid).orElseThrow();

        assertThat(edition.edition()).isEqualTo(2026);
        assertThat(edition.recap().screens()).hasSize(1);
        verify(mapper).markOpened(uuid, 2026);
    }

    @Test
    void noRowIsAbsent() {
        when(flags.isEnabled("treasury.wrapped")).thenReturn(true);
        when(mapper.findCurrent(uuid, 14)).thenReturn(null);

        assertThat(service.open(uuid)).isEmpty();
        assertThat(service.pendingReminder(uuid)).isEmpty();
        verify(mapper, never()).markOpened(any(), anyInt());
    }
}
