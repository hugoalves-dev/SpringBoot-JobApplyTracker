package com.jobtracker.service.assistant;

import java.util.List;

/**
 * Compact, model-facing result of a database-side GROUP BY. Groups sharing a rank are tied.
 * Status is the application's current status and dates are application dates: ApplyWell does not
 * record when a status changed, so "ghosted this year" means applied this year and currently Ghosting.
 */
public record ApplicationAggregation(
        String groupBy,
        ApplicationPeriod period,
        String dateBasis,
        String statusBasis,
        List<String> statuses,
        String archived,
        long totalApplications,
        int totalGroups,
        List<Group> groups,
        boolean truncated,
        boolean tieAtCutoff,
        String note) {

    public enum GroupBy { ORGANIZATION, STATUS, ORGANIZATION_AND_STATUS }

    public record Group(int rank, String organization, String status, String statusLabel, long applications) {}
}
