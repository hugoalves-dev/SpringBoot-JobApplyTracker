package com.jobtracker.unit.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.service.status.StatusFilterTranslator;
import com.jobtracker.service.status.StatusFilterTranslator.Kind;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StatusFilterTranslatorTest {

    @Test
    void toSendLaterMeansDrafts() {
        assertThat(StatusFilterTranslator.translate("TO_SEND_LATER").kind()).isEqualTo(Kind.DRAFT);
    }

    @Test
    void ghostingMeansTheCalculatedIndicator() {
        assertThat(StatusFilterTranslator.translate("Ghosting").kind()).isEqualTo(Kind.GHOSTING);
    }

    @Test
    void closingStatusFiltersByOutcomeOnly() {
        StatusFilterTranslator.Target target = StatusFilterTranslator.translate("Rejected");
        assertThat(target.kind()).isEqualTo(Kind.OUTCOME);
        assertThat(target.outcome()).isEqualTo(ApplicationOutcome.REJECTED);
    }

    @Test
    void openStatusFiltersByStage() {
        StatusFilterTranslator.Target target = StatusFilterTranslator.translate("Pending HR Response");
        assertThat(target.kind()).isEqualTo(Kind.STAGE);
        assertThat(target.stage()).isEqualTo(ApplicationStage.RECRUITER_SCREEN);
    }

    @Test
    void stageAndOutcomeKeysAreAcceptedDirectly() {
        assertThat(StatusFilterTranslator.translate("assessment").stage()).isEqualTo(ApplicationStage.ASSESSMENT);
        assertThat(StatusFilterTranslator.translate("ROLE_CANCELLED").outcome()).isEqualTo(ApplicationOutcome.ROLE_CANCELLED);
    }

    @Test
    void unconvertibleValueMatchesTheLegacyColumn() {
        StatusFilterTranslator.Target target = StatusFilterTranslator.translate("garbage");
        assertThat(target.kind()).isEqualTo(Kind.LEGACY);
        assertThat(target.legacy()).isEqualTo("garbage");
    }
}
