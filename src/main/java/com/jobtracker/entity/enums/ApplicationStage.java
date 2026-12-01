package com.jobtracker.entity.enums;

public enum ApplicationStage {
    DRAFT, APPLIED, RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER;

    /** Stages reached only after a human on the company side engaged: interview metrics and XP use these. */
    public boolean isProgress() {
        return ordinal() >= RECRUITER_SCREEN.ordinal();
    }
}
