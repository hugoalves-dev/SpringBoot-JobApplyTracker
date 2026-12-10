package com.jobtracker.unit.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.service.status.GhostingPolicy;
import com.jobtracker.service.status.StageState;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class GhostingPolicyTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final LocalDateTime NOW_LOCAL = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
    private final GhostingPolicy policy = new GhostingPolicy(Clock.fixed(NOW, ZoneOffset.UTC), 30);

    private static JobApplication stale(StageState state, int daysSinceUpdate) {
        JobApplication app = new JobApplication();
        app.setApplicationDate(LocalDate.of(2026, 9, 1));
        app.applyStage(state);
        app.setUpdatedAt(NOW_LOCAL.minusDays(daysSinceUpdate));
        return app;
    }

    private static StageState open(WaitingOn waitingOn) {
        return new StageState(ApplicationStage.ASSESSMENT, null, waitingOn);
    }

    @Test
    void openApplicationWaitingOnTheCompanyForMoreThan30DaysIsGhosting() {
        assertThat(policy.isGhosting(stale(open(WaitingOn.COMPANY), 31))).isTrue();
    }

    @Test
    void missingWaitingOnCountsAsWaitingOnTheCompany() {
        assertThat(policy.isGhosting(stale(open(null), 31))).isTrue();
    }

    @Test
    void exactlyThirtyDaysIsNotGhostingYet() {
        JobApplication app = stale(open(WaitingOn.COMPANY), 0);
        app.setUpdatedAt(NOW_LOCAL.minusDays(30));
        assertThat(policy.isGhosting(app)).isFalse();
    }

    @Test
    void oneSecondPastThirtyDaysIsGhosting() {
        JobApplication app = stale(open(WaitingOn.COMPANY), 0);
        app.setUpdatedAt(NOW_LOCAL.minusDays(30).minusSeconds(1));
        assertThat(policy.isGhosting(app)).isTrue();
    }

    @Test
    void twentyNineDaysIsNotGhostingYet() {
        assertThat(policy.isGhosting(stale(open(WaitingOn.COMPANY), 29))).isFalse();
    }

    @Test
    void waitingOnTheCandidateIsNeverGhosting() {
        assertThat(policy.isGhosting(stale(open(WaitingOn.CANDIDATE), 90))).isFalse();
    }

    @Test
    void closedApplicationIsNeverGhosting() {
        assertThat(policy.isGhosting(stale(new StageState(ApplicationStage.ASSESSMENT, ApplicationOutcome.REJECTED, null), 90))).isFalse();
    }

    @Test
    void draftIsNeverGhosting() {
        assertThat(policy.isGhosting(stale(new StageState(ApplicationStage.DRAFT, null, null), 90))).isFalse();
    }

    @Test
    void archivedApplicationIsNeverGhosting() {
        JobApplication app = stale(open(WaitingOn.COMPANY), 90);
        app.setArchived(true);
        assertThat(policy.isGhosting(app)).isFalse();
    }

    @Test
    void unconvertedApplicationIsNeverGhosting() {
        JobApplication app = new JobApplication();
        app.setLegacyStatus("garbage");
        app.setUpdatedAt(NOW_LOCAL.minusDays(90));
        assertThat(policy.isGhosting(app)).isFalse();
    }

    @Test
    void cutoffIsThirtyDaysBeforeNow() {
        assertThat(policy.cutoff()).isEqualTo(NOW_LOCAL.minusDays(30));
    }
}
