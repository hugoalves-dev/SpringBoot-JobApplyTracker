package com.jobtracker.dto.application;

import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Schema(description = "Request payload for creating or updating a job application")
public record ApplicationRequest(
        @Schema(description = "Job title or vacancy name", example = "Backend Engineer")
        String vacancyName,

        @Schema(description = "Name of the recruiter (optional)", example = "Jane Smith")
        String recruiterName,

                @Schema(description = "Organization or company that posted the vacancy", example = "TechCorp")
                String organization,

        @Schema(description = "URL link to the vacancy posting", example = "https://example.com/jobs/123")
        @Pattern(regexp = "^(https?|ftp)://.*", message = "Vacancy link must be a valid URL")
        String vacancyLink,

        @Schema(description = "Date the application was submitted (yyyy-MM-dd)", example = "2024-06-01")
        @PastOrPresent(message = "Application date cannot be in the future")
        @JsonFormat(pattern = "yyyy-MM-dd")
        LocalDate applicationDate,

        @Schema(description = "Whether the recruiter accepted a LinkedIn connection", example = "true")
        @NotNull(message = "rhAcceptedConnection is required")
        Boolean rhAcceptedConnection,

        @Schema(description = "Whether an interview has been scheduled", example = "false")
        @NotNull(message = "interviewScheduled is required")
        Boolean interviewScheduled,

        @Schema(description = "Date/time of the next step (yyyy-MM-dd'T'HH:mm:ss)", example = "2024-06-10T14:00:00")
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime nextStepDateTime,

        @Schema(description = "Legacy status display name, used only when stage is omitted. Null or TO_SEND_LATER means a draft", example = "RH",
                allowableValues = {"RH", "Pending HR Response", "Pending Hiring Manager Response", "Technical Test", "Pending Technical Test Response", "Offer Negotiation", "Ghosting", "Rejected", "Approved", "TO_SEND_LATER"})
        String status,

        @Schema(description = "Whether a DM reminder to the recruiter is enabled", example = "true")
        @NotNull(message = "recruiterDmReminderEnabled is required")
        Boolean recruiterDmReminderEnabled,

        @Schema(description = "Personal notes about this application", example = "Follow up next Monday")
        String note,

        @Schema(description = "Platform or job board where the vacancy was found", example = "LinkedIn")
        String platform,

        @Schema(description = "Number of interviews held for this application", example = "2")
        @Min(0)
        Integer interviewCount,

        @Schema(description = "Funnel stage. Preferred over the legacy status; DRAFT means not sent yet", example = "APPLIED")
        ApplicationStage stage,

        @Schema(description = "Closing outcome; omit while the application is open", example = "REJECTED")
        ApplicationOutcome outcome,

        @Schema(description = "Who the next move waits on", example = "COMPANY")
        WaitingOn waitingOn
) {
    /** Legacy shape without the stage fields: the status is interpreted through the legacy conversion. */
    public ApplicationRequest(String vacancyName, String recruiterName, String organization, String vacancyLink,
                              LocalDate applicationDate, Boolean rhAcceptedConnection, Boolean interviewScheduled,
                              LocalDateTime nextStepDateTime, String status, Boolean recruiterDmReminderEnabled,
                              String note, String platform, Integer interviewCount) {
        this(vacancyName, recruiterName, organization, vacancyLink, applicationDate, rhAcceptedConnection,
                interviewScheduled, nextStepDateTime, status, recruiterDmReminderEnabled, note, platform, interviewCount,
                null, null, null);
    }
}
