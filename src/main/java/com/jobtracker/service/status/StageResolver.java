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
            throw new BadRequestException(missingDateMessage(current, input, resolved));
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
        if (mapped.stage() == ApplicationStage.DRAFT && mapped.outcome() == null) {
            // The backfill reads a date-less Rejected as an expired draft; a client asking for it is not that.
            throw new BadRequestException("Status '" + legacy + "' needs an applicationDate: a draft that was never "
                    + "sent cannot be rejected. Send applicationDate with it, or close the draft with stage DRAFT "
                    + "and outcome WITHDREW");
        }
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

    /**
     * A record converted without a date (e.g. legacy Approved or Technical Test) fails every edit until it gets one;
     * say that instead of pointing only at the field.
     */
    private static String missingDateMessage(JobApplication current, StageInput input, StageState resolved) {
        boolean keepsStoredStage = !input.stageProvided() && !input.legacyProvided()
                || current.getStage() == resolved.stage();
        if (keepsStoredStage && current.getStage() != null && current.getStage() != ApplicationStage.DRAFT
                && current.getApplicationDate() == null) {
            return "This application is at stage " + current.getStage() + " but has no applicationDate stored "
                    + "(it was converted from a legacy status without one), so every edit needs one. "
                    + "Send applicationDate in this request, or move it back to stage DRAFT";
        }
        return "applicationDate is required unless stage is DRAFT";
    }

    private static boolean isGhosting(String legacy) {
        return "ghosting".equals(legacy.trim().toLowerCase(Locale.ROOT));
    }
}
