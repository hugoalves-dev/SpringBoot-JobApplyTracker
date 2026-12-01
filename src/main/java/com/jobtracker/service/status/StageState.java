package com.jobtracker.service.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.exception.BadRequestException;

public record StageState(ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn) {

    public boolean isOpen() {
        return stage != null && stage != ApplicationStage.DRAFT && outcome == null;
    }

    /** Waiting only makes sense while the application is open. */
    public StageState normalized() {
        return isOpen() ? this : new StageState(stage, outcome, null);
    }

    public void validate() {
        if (stage == null) {
            throw new BadRequestException("stage is required");
        }
        if (stage == ApplicationStage.DRAFT && outcome != null && outcome != ApplicationOutcome.WITHDREW) {
            throw new BadRequestException("A draft can only be closed as WITHDREW");
        }
        if (outcome == ApplicationOutcome.HIRED && stage != ApplicationStage.OFFER) {
            throw new BadRequestException("HIRED requires stage OFFER");
        }
    }
}
