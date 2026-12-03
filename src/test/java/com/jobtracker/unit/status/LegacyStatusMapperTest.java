package com.jobtracker.unit.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.service.status.LegacyStatusMapper;
import com.jobtracker.service.status.StageState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.Optional;

import static com.jobtracker.entity.enums.ApplicationOutcome.HIRED;
import static com.jobtracker.entity.enums.ApplicationOutcome.REJECTED;
import static com.jobtracker.entity.enums.ApplicationOutcome.WITHDREW;
import static com.jobtracker.entity.enums.ApplicationStage.APPLIED;
import static com.jobtracker.entity.enums.ApplicationStage.ASSESSMENT;
import static com.jobtracker.entity.enums.ApplicationStage.DRAFT;
import static com.jobtracker.entity.enums.ApplicationStage.OFFER;
import static com.jobtracker.entity.enums.ApplicationStage.RECRUITER_SCREEN;
import static com.jobtracker.entity.enums.WaitingOn.COMPANY;
import static org.assertj.core.api.Assertions.assertThat;

class LegacyStatusMapperTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 9);

    private static Optional<StageState> map(String status, String previous) {
        return LegacyStatusMapper.map(status, previous, false, DATE);
    }

    private static void assertState(Optional<StageState> actual, ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn) {
        assertThat(actual).contains(new StageState(stage, outcome, waitingOn));
    }

    @Test
    void draftWithoutDate() {
        assertState(LegacyStatusMapper.map(null, null, true, null), DRAFT, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TO_SEND_LATER", "  "})
    void toSendLaterPseudoStatusIsADraft(String status) {
        assertState(LegacyStatusMapper.map(status, null, true, null), DRAFT, null, null);
    }

    @Test
    void inconsistentDraftIsNotConverted() {
        assertThat(LegacyStatusMapper.map(null, null, true, DATE)).isEmpty();
    }

    @Test
    void rhWithDateIsApplied() {
        assertState(map("RH", null), APPLIED, null, null);
    }

    @Test
    void rhWithoutDateIsNotConverted() {
        assertThat(LegacyStatusMapper.map("RH", null, false, null)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "Pending HR Response|RECRUITER_SCREEN|-|COMPANY",
            "FIZ_A_RH_AGUARDANDO_ATUALIZACAO|RECRUITER_SCREEN|-|COMPANY",
            "Pending Hiring Manager Response|HIRING_MANAGER|-|COMPANY",
            "FIZ_A_HIRING_MANAGER_AGUARDANDO_ATUALIZACAO|HIRING_MANAGER|-|COMPANY",
            "Technical Test|ASSESSMENT|-|-",
            "TESTE_TECNICO|ASSESSMENT|-|-",
            "Pending Technical Test Response|ASSESSMENT|-|COMPANY",
            "FIZ_TESTE_TECNICO_AGUARDANDO_ATUALIZACAO|ASSESSMENT|-|COMPANY",
            "ENTREVISTA_MARCADA|INTERVIEW|-|-",
            "Offer Negotiation|OFFER|-|-",
            "RH (Negociação)|OFFER|-|-",
            "RH_NEGOCIACAO|OFFER|-|-",
            "Approved|OFFER|HIRED|-",
            "Tarde demais|APPLIED|WITHDREW|-",
            "TARDE_DEMAIS|APPLIED|WITHDREW|-",
            "Rejected|APPLIED|REJECTED|-",
            " rejected |APPLIED|REJECTED|-",
            "REJEITADO|APPLIED|REJECTED|-"
    })
    void conversionTable(String status, ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn) {
        assertState(map(status, null), stage, outcome, waitingOn);
    }

    @Test
    void tardeDemaisWithoutDateIsAWithdrawnDraft() {
        assertState(LegacyStatusMapper.map("Tarde demais", null, false, null), DRAFT, WITHDREW, null);
    }

    @Test
    void rejectedWithoutDateOrPreviousIsAnExpiredDraft() {
        assertState(LegacyStatusMapper.map("Rejected", null, false, null), DRAFT, null, null);
    }

    @Test
    void rejectedKeepsTheStageOfTheOpenPreviousStatus() {
        assertState(map("Rejected", "Technical Test"), ASSESSMENT, REJECTED, null);
        assertState(map("Rejected", "Pending HR Response"), RECRUITER_SCREEN, REJECTED, null);
    }

    @Test
    void ghostingOverAClosingStatusAppliesTheClosingStatus() {
        assertState(map("Ghosting", "Rejected"), APPLIED, REJECTED, null);
        assertState(map("Ghosting", "Approved"), OFFER, HIRED, null);
        assertState(map("Ghosting", "Tarde demais"), APPLIED, WITHDREW, null);
    }

    @Test
    void ghostingOverAnOpenStageWaitsOnTheCompany() {
        assertState(map("Ghosting", "Technical Test"), ASSESSMENT, null, COMPANY);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {"NULL", "Ghosting", "garbage"})
    void ghostingWithoutAMappablePreviousFallsBackToApplied(String previous) {
        assertState(map("Ghosting", previous), APPLIED, null, COMPANY);
    }

    @Test
    void ghostingOverAClosingStatusWithoutDateStillAppliesTheClosingRule() {
        // Production rows: drafts the old nightly job moved to Rejected/Tarde demais and then to Ghosting.
        assertState(LegacyStatusMapper.map("Ghosting", "TARDE_DEMAIS", false, null), DRAFT, WITHDREW, null);
        assertState(LegacyStatusMapper.map("Ghosting", "Rejected", false, null), DRAFT, null, null);
    }

    @Test
    void ghostingOverGhostingWithoutDateIsNotConverted() {
        assertThat(LegacyStatusMapper.map("Ghosting", "GHOSTING", false, null)).isEmpty();
    }

    @Test
    void ghostingWithoutDateIsNotConverted() {
        assertThat(LegacyStatusMapper.map("Ghosting", null, false, null)).isEmpty();
    }

    @Test
    void unknownValueIsNotConverted() {
        assertThat(map("garbage", null)).isEmpty();
    }

    @Test
    void applyStageOnDraftClearsTheDateAndFlagsToSendLater() {
        JobApplication app = new JobApplication();
        app.setApplicationDate(DATE);

        app.applyStage(new StageState(DRAFT, null, null));

        assertThat(app.getStage()).isEqualTo(DRAFT);
        assertThat(app.getApplicationDate()).isNull();
        assertThat(app.isToSendLater()).isTrue();
    }

    @Test
    void normalizedDropsWaitingOnWhenClosedOrDraft() {
        assertThat(new StageState(ASSESSMENT, REJECTED, COMPANY).normalized().waitingOn()).isNull();
        assertThat(new StageState(DRAFT, null, COMPANY).normalized().waitingOn()).isNull();
        assertThat(new StageState(ASSESSMENT, null, COMPANY).normalized().waitingOn()).isEqualTo(COMPANY);
    }
}
