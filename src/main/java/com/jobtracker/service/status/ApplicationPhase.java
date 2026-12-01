package com.jobtracker.service.status;

import com.jobtracker.entity.JobApplication;

/** What a reader should call an application's position: its outcome when closed, else its stage, else the legacy text. */
public final class ApplicationPhase {

    private ApplicationPhase() {}

    public static String key(JobApplication app) {
        if (app.getOutcome() != null) return app.getOutcome().name();
        if (app.getStage() != null) return app.getStage().name();
        return app.getLegacyStatus() != null ? app.getLegacyStatus() : app.getStatus();
    }

    public static String label(JobApplication app) {
        return StageLabels.label(key(app));
    }
}
