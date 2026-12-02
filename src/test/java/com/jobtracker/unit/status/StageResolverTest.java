package com.jobtracker.unit.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.exception.BadRequestException;
import com.jobtracker.service.status.StageInput;
import com.jobtracker.service.status.StageResolver;
import com.jobtracker.service.status.StageState;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.jobtracker.entity.enums.ApplicationOutcome.HIRED;
import static com.jobtracker.entity.enums.ApplicationOutcome.REJECTED;
import static com.jobtracker.entity.enums.ApplicationOutcome.ROLE_CANCELLED;
import static com.jobtracker.entity.enums.ApplicationStage.APPLIED;
import static com.jobtracker.entity.enums.ApplicationStage.ASSESSMENT;
import static com.jobtracker.entity.enums.ApplicationStage.DRAFT;
import static com.jobtracker.entity.enums.ApplicationStage.OFFER;
import static com.jobtracker.entity.enums.WaitingOn.CANDIDATE;
import static com.jobtracker.entity.enums.WaitingOn.COMPANY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StageResolverTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 20);

    private static JobApplication converted(StageState state) {
        JobApplication app = new JobApplication();
        app.setApplicationDate(DATE);
        app.applyStage(state);
        return app;
    }

    private static JobApplication unconverted(String legacy) {
        JobApplication app = new JobApplication();
        app.setApplicationDate(DATE);
        app.setStatus(legacy);
        app.setLegacyStatus(legacy);
        return app;
    }

    @Test
    void explicitStageWinsOverLegacyStatus() {
        StageState s = StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.both(ASSESSMENT, null, CANDIDATE, "Rejected"), DATE);
        assertThat(s).isEqualTo(new StageState(ASSESSMENT, null, CANDIDATE));
    }

    @Test
    void convertibleLegacyStatusIsUsed() {
        StageState s = StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.legacy("Pending Technical Test Response"), DATE);
        assertThat(s).isEqualTo(new StageState(ASSESSMENT, null, COMPANY));
    }

    @Test
    void legacyRejectionKeepsTheCurrentStage() {
        StageState s = StageResolver.resolve(converted(new StageState(ASSESSMENT, null, COMPANY)),
                StageInput.legacy("Rejected"), DATE);
        assertThat(s).isEqualTo(new StageState(ASSESSMENT, REJECTED, null));
    }

    @Test
    void legacyGhostingKeepsTheCurrentStageAndWaitsOnTheCompany() {
        StageState s = StageResolver.resolve(converted(new StageState(ASSESSMENT, null, CANDIDATE)),
                StageInput.legacy("Ghosting"), DATE);
        assertThat(s).isEqualTo(new StageState(ASSESSMENT, null, COMPANY));
    }

    @Test
    void unconvertibleLegacyStatusIsRejected() {
        assertThatThrownBy(() -> StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.legacy("garbage"), DATE))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cannot be converted");
    }

    @Test
    void nothingProvidedKeepsTheCurrentStage() {
        StageState current = new StageState(OFFER, null, COMPANY);
        assertThat(StageResolver.resolve(converted(current), StageInput.none(), DATE)).isEqualTo(current);
    }

    @Test
    void nothingProvidedOnAnUnconvertedRecordIsRejected() {
        assertThatThrownBy(() -> StageResolver.resolve(unconverted("garbage"), StageInput.none(), DATE))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("legacy status");
    }

    @Test
    void toSendLaterAndBlankLegacyStatusAreDrafts() {
        JobApplication app = converted(new StageState(APPLIED, null, null));
        assertThat(StageResolver.resolve(app, StageInput.legacy("TO_SEND_LATER"), DATE).stage()).isEqualTo(DRAFT);
        assertThat(StageResolver.resolve(app, StageInput.legacy(null), DATE).stage()).isEqualTo(DRAFT);
        assertThat(StageResolver.resolve(app, StageInput.legacy(" "), DATE).stage()).isEqualTo(DRAFT);
    }

    @Test
    void hiredRequiresOffer() {
        assertThatThrownBy(() -> StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.stage(ASSESSMENT, HIRED, null), DATE))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void draftCanOnlyBeWithdrawn() {
        assertThatThrownBy(() -> StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.stage(DRAFT, ROLE_CANCELLED, null), DATE))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void openStageWithoutApplicationDateIsRejected() {
        assertThatThrownBy(() -> StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.none(), null))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("applicationDate");
    }

    @Test
    void waitingOnIsDroppedWhenAnOutcomeIsSet() {
        StageState s = StageResolver.resolve(converted(new StageState(APPLIED, null, null)),
                StageInput.stage(ASSESSMENT, REJECTED, COMPANY), DATE);
        assertThat(s.waitingOn()).isNull();
    }

    @Test
    void unchangedLegacyEchoKeepsAClosedConvertedRecord() {
        for (StageState closed : new StageState[]{
                new StageState(OFFER, HIRED, null),
                new StageState(APPLIED, REJECTED, null),
                new StageState(APPLIED, com.jobtracker.entity.enums.ApplicationOutcome.WITHDREW, null)}) {
            JobApplication app = converted(closed);
            app.setStatus("Ghosting");
            assertThat(StageResolver.resolve(app, StageInput.legacy(" ghosting "), DATE)).isEqualTo(closed);
        }
    }

    @Test
    void ghostingShortcutNeverReopensAClosedRecord() {
        JobApplication app = converted(new StageState(ASSESSMENT, REJECTED, null));
        app.setStatus("Rejected");
        StageState s = StageResolver.resolve(app, StageInput.legacy("Ghosting"), DATE);
        assertThat(s.outcome()).isEqualTo(REJECTED);
    }
}
