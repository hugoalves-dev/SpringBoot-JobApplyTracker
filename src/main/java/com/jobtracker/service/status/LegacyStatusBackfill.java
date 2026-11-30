package com.jobtracker.service.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.StatusMigrationState;
import com.jobtracker.repository.ApplicationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * One-off, idempotent migration of legacy statuses into stage/outcome/waitingOn. Only rows that were never mapped are
 * read, so restarts after the first run do nothing; new writes are mapped by ApplicationService (dual-write).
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
        Map<StatusMigrationState, Integer> totals = new EnumMap<>(StatusMigrationState.class);
        int migrated = 0;
        List<JobApplication> batch;
        while (!(batch = applicationRepository.findTop500ByStatusMigrationIsNullOrderByIdAsc()).isEmpty()) {
            int batchMigrated = 0;
            for (JobApplication app : batch) {
                StatusMapping mapping = LegacyStatusMapper.map(
                        app.getStatus(), app.getPreviousStatus(), app.isToSendLater(), app.getApplicationDate());
                int updated = applicationRepository.applyStatusMapping(app.getId(), mapping.stage(), mapping.outcome(),
                        mapping.waitingOn(), app.getStatus(), mapping.state());
                if (updated > 0) {
                    batchMigrated += updated;
                    totals.merge(mapping.state(), updated, Integer::sum);
                    log.debug("Legacy status mapped: id={} status={} previous={} -> {}",
                            app.getId(), app.getStatus(), app.getPreviousStatus(), mapping);
                }
            }
            migrated += batchMigrated;
            if (batchMigrated == 0) {
                log.warn("Legacy status backfill stopped: a batch of {} rows made no progress", batch.size());
                break;
            }
        }
        if (migrated > 0) {
            log.info("Legacy status backfill migrated {} applications: {}", migrated, totals);
        }
        return migrated;
    }
}
