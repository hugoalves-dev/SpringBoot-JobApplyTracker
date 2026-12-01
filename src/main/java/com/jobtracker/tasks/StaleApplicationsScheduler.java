package com.jobtracker.tasks;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.service.status.LegacyStatusMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * Marks open, active applications without any update for a month as Ghosting. Closed outcomes, archived records and
 * drafts are never touched: overwriting them used to turn rejections into ghosting and unsent drafts into rejections.
 */
@Component
public class StaleApplicationsScheduler {

    private static final String GHOSTING = "Ghosting";

    private static final Set<String> TERMINAL_STATUSES = Set.of(
            GHOSTING, "GHOSTING",
            "Rejected", "REJEITADO", "Rejeitado",
            "Approved",
            "Tarde demais", "TARDE_DEMAIS"
    );

    private final ApplicationRepository applicationRepository;

    public StaleApplicationsScheduler(ApplicationRepository applicationRepository) {
        this.applicationRepository = applicationRepository;
    }

    @Scheduled(cron = "0 0 0 * * ?")
    @Transactional
    public void updateStaleApplications() {
        List<JobApplication> staleApplications = applicationRepository
                .findStaleActiveApplications(TERMINAL_STATUSES, LocalDateTime.now().minusMonths(1));
        for (JobApplication application : staleApplications) {
            application.setPreviousStatus(application.getStatus());
            application.setStatus(GHOSTING);
            JobApplication app = application;
            LegacyStatusMapper.map(app.getStatus(), app.getPreviousStatus(), app.isToSendLater(), app.getApplicationDate())
                .ifPresentOrElse(app::applyStage, () -> app.applyStage(new com.jobtracker.service.status.StageState(null, null, null)));
        app.setLegacyStatus(app.getStage() == null ? app.getStatus() : null);
        }
        if (!staleApplications.isEmpty()) {
            applicationRepository.saveAll(staleApplications);
        }
    }
}
