package com.jobtracker.unit.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.service.status.ApplicationPhase;
import com.jobtracker.service.status.StageState;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationPhaseTest {

    @Test
    void phaseIgnoresTheFrozenStatusColumn() {
        JobApplication app = new JobApplication();
        app.setApplicationDate(LocalDate.of(2026, 10, 1));
        app.setStatus("Ghosting");
        app.applyStage(new StageState(ApplicationStage.RECRUITER_SCREEN, null, null));
        assertThat(ApplicationPhase.label(app)).isEqualTo("Triagem com RH");

        app.applyStage(new StageState(ApplicationStage.OFFER, ApplicationOutcome.HIRED, null));
        assertThat(ApplicationPhase.label(app)).isEqualTo("Contratado");
    }

    @Test
    void unconvertedRecordShowsItsLegacyValue() {
        JobApplication app = new JobApplication();
        app.setStatus("garbage");
        app.setLegacyStatus("garbage");
        assertThat(ApplicationPhase.label(app)).isEqualTo("garbage");
    }
}
