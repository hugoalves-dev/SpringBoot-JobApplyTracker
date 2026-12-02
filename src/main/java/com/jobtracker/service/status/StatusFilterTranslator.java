package com.jobtracker.service.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Translates a status filter value (stage key, outcome key or legacy status name) into what it means in the stage
 * model, so old clients and the assistant keep filtering correctly.
 */
public final class StatusFilterTranslator {

    public enum Kind { DRAFT, STAGE, OUTCOME, GHOSTING, LEGACY }

    public record Target(Kind kind, ApplicationStage stage, ApplicationOutcome outcome, String legacy) {}

    private StatusFilterTranslator() {}

    public static Target translate(String value) {
        String trimmed = value.trim();
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (StageResolver.isDraftKeyword(trimmed) || upper.equals(ApplicationStage.DRAFT.name())) {
            return new Target(Kind.DRAFT, ApplicationStage.DRAFT, null, null);
        }
        if (upper.equals("GHOSTING")) {
            return new Target(Kind.GHOSTING, null, null, null);
        }
        Optional<ApplicationStage> stage = enumValue(ApplicationStage.class, upper);
        if (stage.isPresent()) {
            return new Target(Kind.STAGE, stage.get(), null, null);
        }
        Optional<ApplicationOutcome> outcome = enumValue(ApplicationOutcome.class, upper);
        if (outcome.isPresent()) {
            return new Target(Kind.OUTCOME, null, outcome.get(), null);
        }
        return LegacyStatusMapper.map(trimmed, null, false, LocalDate.MIN)
                .map(s -> s.outcome() != null
                        ? new Target(Kind.OUTCOME, null, s.outcome(), null)
                        : new Target(Kind.STAGE, s.stage(), null, null))
                .orElse(new Target(Kind.LEGACY, null, null, trimmed));
    }

    private static <E extends Enum<E>> Optional<E> enumValue(Class<E> type, String name) {
        return Arrays.stream(type.getEnumConstants()).filter(e -> e.name().equals(name)).findFirst();
    }
}
