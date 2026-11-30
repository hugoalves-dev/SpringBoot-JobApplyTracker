package com.jobtracker.unit.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.StatusMigrationState;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.service.status.LegacyStatusBackfill;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LegacyStatusBackfillTest {

    @Mock
    private ApplicationRepository applicationRepository;

    private static JobApplication app(String status, String previous) {
        JobApplication app = new JobApplication();
        app.setId(UUID.randomUUID());
        app.setStatus(status);
        app.setPreviousStatus(previous);
        app.setApplicationDate(LocalDate.of(2026, 10, 1));
        return app;
    }

    @Test
    void migratesEveryUnmappedRowInBatchesWithoutTouchingLegacyFields() {
        JobApplication rejected = app("Ghosting", "Rejected");
        JobApplication ambiguous = app("Pending HR Response", null);
        JobApplication assessment = app("Technical Test", null);
        when(applicationRepository.findTop500ByStatusMigrationIsNullOrderByIdAsc())
                .thenReturn(List.of(rejected, ambiguous), List.of(assessment), List.of());
        when(applicationRepository.applyStatusMapping(any(), any(), any(), any(), any(), any())).thenReturn(1);

        int migrated = new LegacyStatusBackfill(applicationRepository).run();

        assertThat(migrated).isEqualTo(3);
        verify(applicationRepository).applyStatusMapping(rejected.getId(), ApplicationStage.APPLIED,
                ApplicationOutcome.REJECTED, null, "Ghosting", StatusMigrationState.MAPPED);
        verify(applicationRepository).applyStatusMapping(ambiguous.getId(), null, null, null,
                "Pending HR Response", StatusMigrationState.NEEDS_REVIEW);
        verify(applicationRepository).applyStatusMapping(assessment.getId(), ApplicationStage.ASSESSMENT, null, null,
                "Technical Test", StatusMigrationState.MAPPED);
        verify(applicationRepository, never()).save(any());
        verify(applicationRepository, never()).saveAll(any());
        assertThat(rejected.getStatus()).isEqualTo("Ghosting");
        assertThat(rejected.getPreviousStatus()).isEqualTo("Rejected");
    }

    @Test
    void secondRunWritesNothing() {
        when(applicationRepository.findTop500ByStatusMigrationIsNullOrderByIdAsc()).thenReturn(List.of());

        int migrated = new LegacyStatusBackfill(applicationRepository).run();

        assertThat(migrated).isZero();
        verify(applicationRepository, times(1)).findTop500ByStatusMigrationIsNullOrderByIdAsc();
        verify(applicationRepository, never()).applyStatusMapping(any(), any(), any(), any(), any(), any());
    }

    @Test
    void stopsWhenABatchMakesNoProgress() {
        JobApplication stuck = app("RH", null);
        when(applicationRepository.findTop500ByStatusMigrationIsNullOrderByIdAsc()).thenReturn(List.of(stuck));
        when(applicationRepository.applyStatusMapping(any(), any(), any(), any(), any(), any())).thenReturn(0);

        int migrated = new LegacyStatusBackfill(applicationRepository).run();

        assertThat(migrated).isZero();
        verify(applicationRepository, times(1)).findTop500ByStatusMigrationIsNullOrderByIdAsc();
    }
}
