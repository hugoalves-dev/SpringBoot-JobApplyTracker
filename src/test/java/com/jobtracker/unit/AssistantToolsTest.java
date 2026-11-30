package com.jobtracker.unit;

import com.jobtracker.config.AssistantProperties;
import com.jobtracker.repository.ApplicationRepository;
import com.jobtracker.repository.assistant.AssistantApplicationQueryRepository;
import com.jobtracker.service.DashboardService;
import com.jobtracker.service.assistant.AssistantApplicationQueryService;
import com.jobtracker.service.assistant.AssistantTools;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class AssistantToolsTest {
    @Test
    void contextualOrganizationFollowUpCanSearchWithoutRepeatingTextQuery() {
        UUID userId = UUID.randomUUID();
        AssistantApplicationQueryRepository repository = mock(AssistantApplicationQueryRepository.class);
        AssistantApplicationQueryService queryService = new AssistantApplicationQueryService(
                repository, mock(ApplicationRepository.class), new AssistantProperties(),
                mock(com.jobtracker.service.semantic.SemanticSearchService.class),
                new com.jobtracker.config.SemanticSearchProperties(),
                mock(com.jobtracker.repository.semantic.SemanticEmbeddingRepository.class),
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        AssistantTools tools = new AssistantTools(userId, queryService, mock(DashboardService.class));

        AssistantTools.SearchInput input = new AssistantTools.SearchInput(
                null, "CWI", null, null, null, null, false, null);

        assertThatCode(() -> tools.searchApplications(input)).doesNotThrowAnyException();

        verify(repository).search(userId, null, "CWI", null, null,
                null, null, false, 10, false);
        assertThat(tools.sources()).contains("APPLICATION_SEARCH");
    }

    @Test
    void toolCallBudgetStopsRunawayToolLoops() {
        DashboardService dashboard = mock(DashboardService.class);
        AssistantTools tools = new AssistantTools(UUID.randomUUID(), mock(AssistantApplicationQueryService.class),
                dashboard, 2);

        tools.getDashboardSummary();
        tools.getDashboardSummary();

        assertThatThrownBy(tools::getDashboardSummary)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Tool call budget exhausted");
        verify(dashboard, times(2)).getSummary(any());
        assertThat(tools.toolCalls()).isEqualTo(3);
    }

    @Test
    void aggregationToolBindsTheAuthenticatedUserAndPassesFiltersThrough() {
        UUID userId = UUID.randomUUID();
        AssistantApplicationQueryService queries = mock(AssistantApplicationQueryService.class);
        AssistantTools tools = new AssistantTools(userId, queries, mock(DashboardService.class));

        tools.aggregateApplications(new AssistantTools.AggregateInput(null, java.util.List.of("Ghosting"), null,
                com.jobtracker.service.assistant.ApplicationPeriod.Relative.THIS_YEAR, null, null, null, 5));

        verify(queries).aggregate(userId, null, java.util.List.of("Ghosting"), null,
                com.jobtracker.service.assistant.ApplicationPeriod.Relative.THIS_YEAR, null, null, null, 5);
        assertThat(tools.sources()).containsExactly("APPLICATION_AGGREGATION");
    }
}
