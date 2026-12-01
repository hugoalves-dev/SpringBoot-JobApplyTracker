package com.jobtracker.unit.status;

import com.jobtracker.dto.application.ApplicationResponse;
import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.mapper.ApplicationMapper;
import com.jobtracker.service.status.GhostingPolicy;
import com.jobtracker.service.status.StageState;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationMapperStageTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private final ApplicationMapper mapper = new ApplicationMapper(new GhostingPolicy(Clock.fixed(NOW, ZoneOffset.UTC), 30));

    @Test
    void exposesStageAndCalculatedGhosting() {
        JobApplication app = new JobApplication();
        app.setApplicationDate(LocalDate.of(2026, 9, 1));
        app.applyStage(new StageState(ApplicationStage.ASSESSMENT, null, WaitingOn.COMPANY));
        app.setUpdatedAt(LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusDays(40));

        ApplicationResponse response = mapper.toResponse(app);

        assertThat(response.stage()).isEqualTo("ASSESSMENT");
        assertThat(response.waitingOn()).isEqualTo("COMPANY");
        assertThat(response.ghosting()).isTrue();
        assertThat(response.legacyStatus()).isNull();
    }

    @Test
    void exposesTheLegacyStatusOnlyWhileUnconverted() {
        JobApplication app = new JobApplication();
        app.setStatus("garbage");
        app.setLegacyStatus("garbage");

        ApplicationResponse response = mapper.toResponse(app);

        assertThat(response.stage()).isNull();
        assertThat(response.legacyStatus()).isEqualTo("garbage");
        assertThat(response.ghosting()).isFalse();
    }
}
