package com.jobtracker.service.assistant;

import java.time.LocalDate;
import java.time.ZoneId;

/** An application-date window. Relative periods resolve against "today" in the user's zone. */
public record ApplicationPeriod(String label, LocalDate from, LocalDate to, String timeZone) {

    public enum Relative { THIS_YEAR, LAST_YEAR, THIS_MONTH, LAST_30_DAYS, LAST_90_DAYS, LAST_12_MONTHS }

    public static ApplicationPeriod resolve(Relative relative, LocalDate from, LocalDate to, LocalDate today,
                                            ZoneId zone) {
        if (from != null || to != null) {
            if (from != null && to != null && from.isAfter(to)) {
                throw new IllegalArgumentException("applicationDateFrom must not be after applicationDateTo");
            }
            return new ApplicationPeriod("CUSTOM", from, to, zone.getId());
        }
        if (relative == null) return new ApplicationPeriod("ALL_TIME", null, null, zone.getId());
        return switch (relative) {
            case THIS_YEAR -> new ApplicationPeriod(relative.name(), today.withDayOfYear(1), today, zone.getId());
            case LAST_YEAR -> {
                LocalDate start = today.minusYears(1).withDayOfYear(1);
                yield new ApplicationPeriod(relative.name(), start, start.withMonth(12).withDayOfMonth(31), zone.getId());
            }
            case THIS_MONTH -> new ApplicationPeriod(relative.name(), today.withDayOfMonth(1), today, zone.getId());
            case LAST_30_DAYS -> new ApplicationPeriod(relative.name(), today.minusDays(29), today, zone.getId());
            case LAST_90_DAYS -> new ApplicationPeriod(relative.name(), today.minusDays(89), today, zone.getId());
            case LAST_12_MONTHS -> new ApplicationPeriod(relative.name(), today.minusMonths(12).plusDays(1), today,
                    zone.getId());
        };
    }
}
