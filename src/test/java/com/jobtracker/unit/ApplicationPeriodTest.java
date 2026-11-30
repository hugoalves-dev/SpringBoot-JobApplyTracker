package com.jobtracker.unit;

import com.jobtracker.service.assistant.ApplicationPeriod;
import com.jobtracker.service.assistant.ApplicationPeriod.Relative;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApplicationPeriodTest {
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 23);

    @Test
    void resolvesRelativePeriodsAgainstTheUsersToday() {
        assertThat(ApplicationPeriod.resolve(Relative.THIS_YEAR, null, null, TODAY, ZONE))
                .isEqualTo(new ApplicationPeriod("THIS_YEAR", LocalDate.of(2026, 1, 1), TODAY, ZONE.getId()));
        assertThat(ApplicationPeriod.resolve(Relative.LAST_YEAR, null, null, TODAY, ZONE))
                .isEqualTo(new ApplicationPeriod("LAST_YEAR", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31),
                        ZONE.getId()));
        assertThat(ApplicationPeriod.resolve(Relative.LAST_30_DAYS, null, null, TODAY, ZONE).from())
                .isEqualTo(LocalDate.of(2026, 10, 25));
        assertThat(ApplicationPeriod.resolve(Relative.LAST_12_MONTHS, null, null, TODAY, ZONE).from())
                .isEqualTo(LocalDate.of(2025, 11, 24));
    }

    @Test
    void explicitBoundsWinAndOmittedPeriodMeansAllTime() {
        LocalDate from = LocalDate.of(2026, 3, 1);
        assertThat(ApplicationPeriod.resolve(Relative.THIS_YEAR, from, null, TODAY, ZONE))
                .isEqualTo(new ApplicationPeriod("CUSTOM", from, null, ZONE.getId()));
        assertThat(ApplicationPeriod.resolve(null, null, null, TODAY, ZONE).label()).isEqualTo("ALL_TIME");
    }

    @Test
    void rejectsInvertedBounds() {
        assertThatThrownBy(() -> ApplicationPeriod.resolve(null, TODAY, TODAY.minusDays(1), TODAY, ZONE))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
