package com.jobtracker.service.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import com.jobtracker.exception.BadRequestException;

import java.time.LocalDate;
import java.util.Locale;

/**
 * Decides the stage of a content write (design §6): an explicit stage wins, then a convertible legacy status, then
 * the current stage. A record still in the legacy format cannot be saved without choosing a stage.
 */
public final class StageResolver {

    private StageResolver() {}

    public static StageState resolve(JobApplication current, StageInput input, LocalDate effectiveApplicationDate) {
        StageState resolved;
        if (input.stageProvided()) {
            resolved = new StageState(input.stage(), input.outcome(), input.waitingOn());
        } else if (input.legacyProvided()) {
            resolved = fromLegacy(current, input.legacyStatus(), effectiveApplicationDate);
        } else if (current.getStage() != null) {
            resolved = new StageState(current.getStage(), current.getOutcome(), current.getWaitingOn());
        } else {
            throw new BadRequestException("This application still uses a legacy status ('"
                    + (current.getLegacyStatus() != null ? current.getLegacyStatus() : current.getStatus()) + "'); provide a stage");
        }
        resolved.validate();
        if (resolved.stage() != ApplicationStage.DRAFT && effectiveApplicationDate == null) {
            throw new BadRequestException("applicationDate is required unless stage is DRAFT");
        }
        return resolved.normalized();
    }

    public static boolean isDraftKeyword(String legacyStatus) {
        return legacyStatus == null || legacyStatus.isBlank() || "TO_SEND_LATER".equalsIgnoreCase(legacyStatus.trim());
    }

    private static StageState fromLegacy(JobApplication current, String legacy, LocalDate date) {
        if (isDraftKeyword(legacy)) {
            return new StageState(ApplicationStage.DRAFT, null, null);
        }
        if (current.getStage() != null && current.getStatus() != null
                && current.getStatus().trim().equalsIgnoreCase(legacy.trim())) {
            // A client echoing the stored legacy text back is not asking for a change.
            return new StageState(current.getStage(), current.getOutcome(), current.getWaitingOn());
        }
        StageState mapped = LegacyStatusMapper.map(legacy, current.getStatus(), false, date)
                .orElseThrow(() -> new BadRequestException("Status '" + legacy + "' cannot be converted; provide a stage"));
        ApplicationStage currentStage = current.getStage();
        boolean currentOpenStage = currentStage != null && currentStage != ApplicationStage.DRAFT
                && current.getOutcome() == null;
        if (isGhosting(legacy) && currentOpenStage) {
            return new StageState(currentStage, null, WaitingOn.COMPANY);
        }
        if (currentOpenStage && (mapped.outcome() == ApplicationOutcome.REJECTED || mapped.outcome() == ApplicationOutcome.WITHDREW)) {
            return new StageState(currentStage, mapped.outcome(), null);
        }
        return mapped;
    }

    private static boolean isGhosting(String legacy) {
        return "ghosting".equals(legacy.trim().toLowerCase(Locale.ROOT));
    }
}
