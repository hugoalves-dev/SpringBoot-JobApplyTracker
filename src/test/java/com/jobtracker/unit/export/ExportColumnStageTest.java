package com.jobtracker.unit.export;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.service.export.ExportColumn;
import com.jobtracker.service.status.StageState;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ExportColumnStageTest {

    @Test
    void statusColumnShowsTheOutcomeOfAClosedApplication() {
        JobApplication app = app(new StageState(ApplicationStage.ASSESSMENT, ApplicationOutcome.REJECTED, null));
        assertThat(ExportColumn.STATUS.valueOf(app)).isEqualTo("REJECTED");
        assertThat(ExportColumn.STAGE.valueOf(app)).isEqualTo("ASSESSMENT");
        assertThat(ExportColumn.OUTCOME.valueOf(app)).isEqualTo("REJECTED");
    }

    @Test
    void statusColumnShowsTheStageOfAnOpenApplication() {
        JobApplication app = app(new StageState(ApplicationStage.INTERVIEW, null, WaitingOn.COMPANY));
        assertThat(ExportColumn.STATUS.valueOf(app)).isEqualTo("INTERVIEW");
        assertThat(ExportColumn.OUTCOME.valueOf(app)).isEmpty();
        assertThat(ExportColumn.WAITING_ON.valueOf(app)).isEqualTo("COMPANY");
    }

    @Test
    void statusColumnShowsTheLegacyValueOfAnUnconvertedApplication() {
        JobApplication app = new JobApplication();
        app.setStatus("garbage");
        app.setLegacyStatus("garbage");
        assertThat(ExportColumn.STATUS.valueOf(app)).isEqualTo("garbage");
        assertThat(ExportColumn.STAGE.valueOf(app)).isEmpty();
    }

    private static JobApplication app(StageState state) {
        JobApplication app = new JobApplication();
        app.setApplicationDate(LocalDate.of(2026, 10, 1));
        app.applyStage(state);
        return app;
    }
}
