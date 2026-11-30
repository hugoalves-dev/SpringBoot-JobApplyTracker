package com.jobtracker.service.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.StatusMigrationState;
import com.jobtracker.entity.enums.WaitingOn;

/** Result of interpreting a legacy status value; {@code rule} names the rule that produced it for audit logs. */
public record StatusMapping(
        ApplicationStage stage,
        ApplicationOutcome outcome,
        WaitingOn waitingOn,
        StatusMigrationState state,
        String rule
) {
    static StatusMapping mapped(ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn, String rule) {
        return new StatusMapping(stage, outcome, waitingOn, StatusMigrationState.MAPPED, rule);
    }

    static StatusMapping needsReview(String rule) {
        return new StatusMapping(null, null, null, StatusMigrationState.NEEDS_REVIEW, rule);
    }

    boolean isOpenStage() {
        return state == StatusMigrationState.MAPPED && outcome == null && stage != ApplicationStage.DRAFT;
    }
}
