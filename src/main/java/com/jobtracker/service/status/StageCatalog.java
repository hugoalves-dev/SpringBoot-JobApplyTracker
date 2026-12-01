package com.jobtracker.service.status;

import com.jobtracker.dto.application.StageCatalogResponse;
import com.jobtracker.dto.application.StageCatalogResponse.Option;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;

import java.util.Arrays;

public final class StageCatalog {

    private static final StageCatalogResponse CATALOG = new StageCatalogResponse(
            Arrays.stream(ApplicationStage.values())
                    .map(s -> new Option(s.name(), StageLabels.STAGES.get(s), StageLabels.STAGE_CRITERIA.get(s))).toList(),
            Arrays.stream(ApplicationOutcome.values())
                    .map(o -> new Option(o.name(), StageLabels.OUTCOMES.get(o), StageLabels.OUTCOME_CRITERIA.get(o))).toList(),
            Arrays.stream(WaitingOn.values())
                    .map(w -> new Option(w.name(), StageLabels.WAITING_ON.get(w),
                            w == WaitingOn.COMPANY ? "The company owes the next reply." : "The candidate owes the next move."))
                    .toList());

    private StageCatalog() {}

    public static StageCatalogResponse catalog() {
        return CATALOG;
    }

    /** Parses a user/model-supplied key with an error that lists the valid values. */
    public static <E extends Enum<E>> E parse(Class<E> type, String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String upper = value.trim().toUpperCase(java.util.Locale.ROOT);
        return Arrays.stream(type.getEnumConstants()).filter(e -> e.name().equals(upper)).findFirst()
                .orElseThrow(() -> new com.jobtracker.exception.BadRequestException("Invalid " + field + " '" + value
                        + "'. Valid values: " + Arrays.toString(type.getEnumConstants())));
    }
}
