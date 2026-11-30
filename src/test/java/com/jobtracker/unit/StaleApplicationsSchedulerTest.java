package com.jobtracker.unit;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.tasks.StaleApplicationsScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaleApplicationsSchedulerTest {

    @Mock
    private ApplicationRepository applicationRepository;

    @Test
    @SuppressWarnings("unchecked")
    void excludesEveryTerminalAliasFromTheGhostingSweep() {
        when(applicationRepository.findStaleActiveApplications(anyCollection(), any())).thenReturn(List.of());

        new StaleApplicationsScheduler(applicationRepository).updateStaleApplications();

        ArgumentCaptor<Collection<String>> excluded = ArgumentCaptor.forClass(Collection.class);
        ArgumentCaptor<LocalDateTime> before = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(applicationRepository).findStaleActiveApplications(excluded.capture(), before.capture());
        assertThat(excluded.getValue()).contains("Ghosting", "GHOSTING", "Rejected", "REJEITADO", "Rejeitado",
                "Approved", "Tarde demais", "TARDE_DEMAIS");
        assertThat(before.getValue()).isBefore(LocalDateTime.now().minusDays(27));
        verify(applicationRepository, never()).saveAll(any());
    }

    @Test
    void staleOpenApplicationBecomesGhostingAndKeepsItsStage() {
        JobApplication app = new JobApplication();
        app.setStatus("Technical Test");
        app.setApplicationDate(LocalDate.of(2026, 9, 1));
        when(applicationRepository.findStaleActiveApplications(anyCollection(), any())).thenReturn(List.of(app));

        new StaleApplicationsScheduler(applicationRepository).updateStaleApplications();

        assertThat(app.getStatus()).isEqualTo("Ghosting");
        assertThat(app.getPreviousStatus()).isEqualTo("Technical Test");
        assertThat(app.getStage()).isEqualTo(ApplicationStage.ASSESSMENT);
        assertThat(app.getWaitingOn()).isEqualTo(WaitingOn.COMPANY);
        assertThat(app.getOutcome()).isNull();
        verify(applicationRepository).saveAll(List.of(app));
    }

    @Test
    void neverRejectsDrafts() {
        when(applicationRepository.findStaleActiveApplications(anyCollection(), any())).thenReturn(List.of());

        new StaleApplicationsScheduler(applicationRepository).updateStaleApplications();

        verify(applicationRepository, never()).save(any());
        verify(applicationRepository, never()).saveAll(any());
    }
}
