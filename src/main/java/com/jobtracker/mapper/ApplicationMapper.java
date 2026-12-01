package com.jobtracker.mapper;

import com.jobtracker.dto.application.ApplicationResponse;
import com.jobtracker.entity.JobApplication;
import org.springframework.stereotype.Component;

@Component
public class ApplicationMapper {

    public ApplicationResponse toResponse(JobApplication app) {
        return new ApplicationResponse(
            app.getId(),
            app.getVacancyName(),
            app.getRecruiterName(),
            app.getOrganization(),
            app.getVacancyLink(),
            app.getApplicationDate(),
            app.isRhAcceptedConnection(),
            app.isInterviewScheduled(),
            app.getNextStepDateTime(),
            app.getStatus(),
            app.getPreviousStatus(),
            app.isRecruiterDmReminderEnabled(),
            app.getRecruiterDmSentAt(),
            app.getNote(),
            app.getPlatform(),
            app.isArchived(),
            app.getArchivedAt(),
            app.getDriveVacancyFolderId(),
            app.getDriveResumeFileId(),
            app.getDriveResumeFileName(),
            app.getDriveResumeDocumentUrl(),
            app.getDriveResumeGeneratedAt(),
            app.isToSendLater(),
            app.getInterviewCount(),
            app.getCreatedAt(),
            app.getUpdatedAt(),
            name(app.getStage()),
            name(app.getOutcome()),
            name(app.getWaitingOn()),
            app.getStage() == null ? app.getLegacyStatus() : null
        );
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
