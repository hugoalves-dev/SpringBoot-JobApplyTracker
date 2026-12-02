package com.jobtracker.dto.application;

import io.swagger.v3.oas.annotations.media.Schema;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import java.time.LocalDate;

/**
 * Aggregates every filter the application list endpoint supports.
 *
 * <p>{@code search} is the global, free-text query matched against several text columns at once.
 * The remaining fields are the per-field "advanced" filters, each applied independently with an AND.
 */
@Schema(description = "Filter criteria for listing job applications")
public record ApplicationFilter(
        @Schema(description = "Global free-text search across vacancy name, recruiter, organization, note, platform and status")
        String search,
        @Schema(description = "Stage key, outcome key or legacy status name (converted to the stage model); TO_SEND_LATER means drafts, Ghosting the calculated indicator")
        String status,
        @Schema(description = "Vacancy name partial match")
        String vacancyName,
        @Schema(description = "Recruiter name partial match")
        String recruiterName,
        @Schema(description = "Organization partial match")
        String organization,
        @Schema(description = "Note partial match")
        String note,
        @Schema(description = "Platform partial match")
        String platform,
        @Schema(description = "Application date range start (inclusive, yyyy-MM-dd)")
        LocalDate applicationDateFrom,
        @Schema(description = "Application date range end (inclusive, yyyy-MM-dd)")
        LocalDate applicationDateTo,
        @Schema(description = "Next-step date range start (inclusive, yyyy-MM-dd)")
        LocalDate nextStepDateFrom,
        @Schema(description = "Next-step date range end (inclusive, yyyy-MM-dd)")
        LocalDate nextStepDateTo,
        @Schema(description = "Filter by interview scheduled flag")
        Boolean interviewScheduled,
        @Schema(description = "Filter by recruiter DM reminder flag")
        Boolean recruiterDmReminderEnabled,
        @Schema(description = "Filter by recruiter accepted connection flag")
        Boolean rhAcceptedConnection,
        @Schema(description = "Filter by to-send-later (draft) flag")
        Boolean toSendLater,
        @Schema(description = "Minimum interview count (inclusive)")
        Integer interviewCountMin,
        @Schema(description = "Maximum interview count (inclusive)")
        Integer interviewCountMax,
        @Schema(description = "Filter by archived flag (defaults to false)")
        Boolean archived,

        @Schema(description = "Funnel stage", example = "ASSESSMENT")
        ApplicationStage stage,

        @Schema(description = "Closing outcome", example = "REJECTED")
        ApplicationOutcome outcome,

        @Schema(description = "Only applications currently counted as ghosting", example = "true")
        Boolean ghosting
) {
    /** Shape without the stage filters. */
    public ApplicationFilter(String search, String status, String vacancyName, String recruiterName,
                             String organization, String note, String platform,
                             LocalDate applicationDateFrom, LocalDate applicationDateTo,
                             LocalDate nextStepDateFrom, LocalDate nextStepDateTo,
                             Boolean interviewScheduled, Boolean recruiterDmReminderEnabled,
                             Boolean rhAcceptedConnection, Boolean toSendLater,
                             Integer interviewCountMin, Integer interviewCountMax, Boolean archived) {
        this(search, status, vacancyName, recruiterName, organization, note, platform, applicationDateFrom,
                applicationDateTo, nextStepDateFrom, nextStepDateTo, interviewScheduled, recruiterDmReminderEnabled,
                rhAcceptedConnection, toSendLater, interviewCountMin, interviewCountMax, archived, null, null, null);
    }
}
