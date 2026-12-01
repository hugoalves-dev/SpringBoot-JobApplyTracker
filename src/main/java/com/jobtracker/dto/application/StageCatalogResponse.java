package com.jobtracker.dto.application;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "Valid stage, outcome and waiting-on keys with PT-BR labels and entry criteria")
public record StageCatalogResponse(List<Option> stages, List<Option> outcomes, List<Option> waitingOn) {

    public record Option(
            @Schema(example = "APPLIED") String key,
            @Schema(example = "Candidatura enviada") String label,
            @Schema(example = "Application sent, manually or automatically.") String description) {}
}
