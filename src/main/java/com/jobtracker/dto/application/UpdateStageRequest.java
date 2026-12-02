package com.jobtracker.dto.application;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(description = "Set the funnel stage, the optional closing outcome and who the next move waits on")
public record UpdateStageRequest(
        @Schema(description = "Funnel stage", example = "ASSESSMENT") @NotNull ApplicationStage stage,
        @Schema(description = "Closing outcome; omit while the application is open", example = "REJECTED") ApplicationOutcome outcome,
        @Schema(description = "Who the next move waits on; ignored when closed or a draft", example = "COMPANY") WaitingOn waitingOn
) {}
