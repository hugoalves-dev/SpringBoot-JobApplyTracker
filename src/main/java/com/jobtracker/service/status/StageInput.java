package com.jobtracker.service.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;

/** What a write said about the funnel position: an explicit stage, a legacy status, both, or neither. */
public record StageInput(boolean stageProvided, ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn,
                         boolean legacyProvided, String legacyStatus) {

    public static StageInput none() {
        return new StageInput(false, null, null, null, false, null);
    }

    public static StageInput stage(ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn) {
        return new StageInput(true, stage, outcome, waitingOn, false, null);
    }

    public static StageInput legacy(String legacyStatus) {
        return new StageInput(false, null, null, null, true, legacyStatus);
    }

    public static StageInput both(ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn, String legacyStatus) {
        return new StageInput(true, stage, outcome, waitingOn, true, legacyStatus);
    }
}
