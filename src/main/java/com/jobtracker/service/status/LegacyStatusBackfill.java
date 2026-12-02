package com.jobtracker.service.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.repository.ApplicationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Idempotent best-effort conversion of legacy statuses. A row is visited once: converted rows get a stage, the rest
 * keep only their legacy value in {@code legacy_status}, which also marks them as attempted.
 */
@Component
public class LegacyStatusBackfill {

    private static final Logger log = LoggerFactory.getLogger(LegacyStatusBackfill.class);

    private final ApplicationRepository applicationRepository;

    public LegacyStatusBackfill(ApplicationRepository applicationRepository) {
        this.applicationRepository = applicationRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public int run() {
        int converted = 0;
        int kept = 0;
        List<JobApplication> batch;
        while (!(batch = applicationRepository.findTop500ByLegacyStatusIsNullAndStageIsNullOrderByIdAsc()).isEmpty()) {
            int progress = 0;
            for (JobApplication app : batch) {
                Optional<StageState> state = LegacyStatusMapper.map(
                        app.getStatus(), app.getPreviousStatus(), app.isToSendLater(), app.getApplicationDate());
                StageState s = state.map(StageState::normalized).orElse(new StageState(null, null, null));
                int updated = applicationRepository.applyStatusMapping(
                        app.getId(), s.stage(), s.outcome(), s.waitingOn(), legacyMarker(app));
                progress += updated;
                if (state.isPresent()) converted += updated; else kept += updated;
            }
            if (progress == 0) {
                log.warn("Legacy status backfill stopped: a batch of {} rows made no progress", batch.size());
                break;
            }
        }
        if (converted + kept > 0) {
            log.info("Legacy status backfill: {} converted, {} kept in the legacy format", converted, kept);
        }
        return converted + kept;
    }

    /** Unconverted drafts have no status text; the marker keeps them from being selected again. */
    private static String legacyMarker(JobApplication app) {
        return app.getStatus() == null ? "TO_SEND_LATER" : app.getStatus();
    }
}
