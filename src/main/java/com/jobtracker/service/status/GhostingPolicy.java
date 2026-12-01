package com.jobtracker.service.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * Ghosting is calculated, never stored: an open, active application still waiting on the company with no update for
 * longer than the configured window. Queries use {@link #cutoff()} with the same terms.
 */
@Component
public class GhostingPolicy {

    private final Clock clock;
    private final int afterDays;

    @Autowired
    public GhostingPolicy(@Value("${app.applications.ghosting-after-days:30}") int afterDays) {
        this(Clock.systemDefaultZone(), afterDays);
    }

    public GhostingPolicy(Clock clock, int afterDays) {
        this.clock = clock;
        this.afterDays = afterDays;
    }

    public LocalDateTime cutoff() {
        return LocalDateTime.now(clock).minusDays(afterDays);
    }

    public boolean isGhosting(JobApplication app) {
        return app.getStage() != null
                && app.getStage() != ApplicationStage.DRAFT
                && app.getOutcome() == null
                && app.getWaitingOn() != WaitingOn.CANDIDATE
                && !app.isArchived()
                && app.getUpdatedAt() != null
                && app.getUpdatedAt().isBefore(cutoff());
    }
}
