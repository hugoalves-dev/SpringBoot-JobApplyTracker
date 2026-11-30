package com.jobtracker.unit.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.StatusMigrationState;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.service.status.LegacyStatusMapper;
import com.jobtracker.service.status.StatusMapping;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;

import static com.jobtracker.entity.enums.StatusMigrationState.MAPPED;
import static com.jobtracker.entity.enums.StatusMigrationState.NEEDS_REVIEW;
import static org.assertj.core.api.Assertions.assertThat;

class LegacyStatusMapperTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 9);

    private static StatusMapping map(String status, String previous) {
        return LegacyStatusMapper.map(status, previous, false, DATE);
    }

    private static void assertMapped(StatusMapping m, ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn) {
        assertThat(m.state()).isEqualTo(MAPPED);
        assertThat(m.stage()).isEqualTo(stage);
        assertThat(m.outcome()).isEqualTo(outcome);
        assertThat(m.waitingOn()).isEqualTo(waitingOn);
        assertThat(m.rule()).isNotBlank();
    }

    private static void assertNeedsReview(StatusMapping m) {
        assertThat(m.state()).isEqualTo(NEEDS_REVIEW);
        assertThat(m.stage()).isNull();
        assertThat(m.outcome()).isNull();
        assertThat(m.waitingOn()).isNull();
        assertThat(m.rule()).isNotBlank();
    }

    @Test
    void draftWithoutDateMapsToDraft() {
        assertMapped(LegacyStatusMapper.map(null, null, true, null), ApplicationStage.DRAFT, null, null);
    }

    @Test
    void nullStatusThatIsNotAConsistentDraftNeedsReview() {
        assertNeedsReview(LegacyStatusMapper.map(null, null, true, DATE));
        assertNeedsReview(LegacyStatusMapper.map(null, null, false, null));
    }

    @Test
    void rhWithDateIsApplied() {
        assertMapped(map("RH", null), ApplicationStage.APPLIED, null, null);
    }

    @Test
    void rhWithoutDateNeedsReview() {
        assertNeedsReview(LegacyStatusMapper.map("RH", null, false, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Pending HR Response", "RH (Negociação)", "RH_NEGOCIACAO", "Tarde demais",
            "TARDE_DEMAIS", "Approved", "Something Else"})
    void ambiguousValuesNeedReview(String status) {
        assertNeedsReview(map(status, null));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Pending Hiring Manager Response|HIRING_MANAGER|COMPANY",
            "FIZ_A_HIRING_MANAGER_AGUARDANDO_ATUALIZACAO|HIRING_MANAGER|COMPANY",
            "Fiz a Hiring Manager - Aguardando Atualização|HIRING_MANAGER|COMPANY",
            "FIZ_A_RH_AGUARDANDO_ATUALIZACAO|RECRUITER_SCREEN|COMPANY",
            "Fiz a RH - Aguardando Atualização|RECRUITER_SCREEN|COMPANY",
            "Technical Test|ASSESSMENT|",
            "TESTE_TECNICO|ASSESSMENT|",
            "Teste Técnico|ASSESSMENT|",
            "Pending Technical Test Response|ASSESSMENT|COMPANY",
            "FIZ_TESTE_TECNICO_AGUARDANDO_ATUALIZACAO|ASSESSMENT|COMPANY",
            "Fiz teste Técnico - aguardando atualização|ASSESSMENT|COMPANY",
            "ENTREVISTA_MARCADA|INTERVIEW|",
            "Entrevista marcada|INTERVIEW|",
            "Offer Negotiation|OFFER|"
    })
    void deterministicStages(String status, ApplicationStage stage, WaitingOn waitingOn) {
        assertMapped(map(status, null), stage, null, waitingOn);
    }

    @ParameterizedTest
    @ValueSource(strings = {" rejected ", "REJECTED", "rh", "  RH"})
    void lookupIgnoresCaseAndSurroundingWhitespace(String status) {
        assertThat(map(status, null).state()).isEqualTo(MAPPED);
    }

    @Test
    void rejectedWithoutDateOrPreviousIsAnExpiredDraft() {
        assertMapped(LegacyStatusMapper.map("Rejected", null, false, null), ApplicationStage.DRAFT, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Rejected", "REJEITADO", "Rejeitado"})
    void rejectedKeepsLastKnownStage(String status) {
        assertMapped(map(status, "Technical Test"), ApplicationStage.ASSESSMENT, ApplicationOutcome.REJECTED, null);
    }

    @Test
    void rejectedWithUnknownPreviousFallsBackToApplied() {
        assertMapped(map("Rejected", null), ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null);
        assertMapped(map("Rejected", "Pending HR Response"), ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null);
    }

    @Test
    void ghostingOverARejectionRestoresTheRejection() {
        assertMapped(map("Ghosting", "Rejected"), ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null);
        assertMapped(map("GHOSTING", "REJEITADO"), ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null);
    }

    @Test
    void ghostingOverAnOpenStageKeepsTheStageAndWaitsOnTheCompany() {
        assertMapped(map("Ghosting", "Technical Test"), ApplicationStage.ASSESSMENT, null, WaitingOn.COMPANY);
        assertMapped(map("Ghosting", "RH"), ApplicationStage.APPLIED, null, WaitingOn.COMPANY);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {"NULL", "Ghosting", "Approved", "Pending HR Response", "garbage"})
    void ghostingWithoutAMappablePreviousNeedsReview(String previous) {
        assertNeedsReview(map("Ghosting", previous));
    }

    @Test
    void applyCopiesTheMappingAndTheExactLegacyValue() {
        JobApplication app = new JobApplication();
        app.setStatus("Pending Technical Test Response");
        app.setApplicationDate(DATE);

        LegacyStatusMapper.apply(app);

        assertThat(app.getStage()).isEqualTo(ApplicationStage.ASSESSMENT);
        assertThat(app.getWaitingOn()).isEqualTo(WaitingOn.COMPANY);
        assertThat(app.getOutcome()).isNull();
        assertThat(app.getLegacyStatus()).isEqualTo("Pending Technical Test Response");
        assertThat(app.getStatusMigration()).isEqualTo(StatusMigrationState.MAPPED);
    }

    @Test
    void applyClearsStaleFieldsWhenTheNewValueNeedsReview() {
        JobApplication app = new JobApplication();
        app.setStage(ApplicationStage.OFFER);
        app.setOutcome(ApplicationOutcome.REJECTED);
        app.setWaitingOn(WaitingOn.COMPANY);
        app.setStatus("Approved");
        app.setApplicationDate(DATE);

        LegacyStatusMapper.apply(app);

        assertThat(app.getStage()).isNull();
        assertThat(app.getOutcome()).isNull();
        assertThat(app.getWaitingOn()).isNull();
        assertThat(app.getStatusMigration()).isEqualTo(NEEDS_REVIEW);
    }
}
