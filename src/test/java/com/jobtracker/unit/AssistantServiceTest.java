package com.jobtracker.unit;

import com.jobtracker.config.AssistantProperties;
import com.jobtracker.exception.AssistantQuotaExceededException;
import com.jobtracker.exception.BadRequestException;
import com.jobtracker.exception.ServiceUnavailableException;
import com.jobtracker.service.DashboardService;
import com.jobtracker.service.assistant.AssistantApplicationQueryService;
import com.jobtracker.service.assistant.AssistantProviderErrorMapper;
import com.jobtracker.service.assistant.AssistantQuotaService;
import com.jobtracker.service.assistant.AssistantService;
import com.jobtracker.service.assistant.IncompleteToolCallException;
import com.jobtracker.util.SecurityUtils;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantServiceTest {
    @Test
    void rejectsBlankMessagesBeforeCallingAProvider() {
        AssistantQuotaService quota = untrackedQuota();
        AssistantService service = service(new AssistantProperties(), null, quota);
        assertThatThrownBy(() -> service.stream(UUID.randomUUID(), " "))
                .isInstanceOf(BadRequestException.class);
        verify(quota, never()).reserve(any());
    }

    @Test
    void failsSafelyWhenDisabled() {
        AssistantProperties properties = new AssistantProperties();
        properties.setEnabled(false);
        AssistantQuotaService quota = untrackedQuota();
        AssistantService service = service(properties, null, quota);
        assertThatThrownBy(() -> service.stream(UUID.randomUUID(), "How many applications?"))
                .isInstanceOf(ServiceUnavailableException.class);
        verify(quota, never()).reserve(any());
    }

    @Test
    void quotaRejectionNeverReachesTheProvider() {
        AssistantProperties properties = enabled();
        ChatModel model = model();
        AssistantQuotaService quota = mock(AssistantQuotaService.class);
        when(quota.reserve(any())).thenThrow(new AssistantQuotaExceededException(
                AssistantQuotaExceededException.Reason.DAILY_QUOTA, 60L, null));

        AssistantService service = service(properties, model, quota);

        assertThatThrownBy(() -> service.stream(UUID.randomUUID(), "Oi"))
                .isInstanceOf(AssistantQuotaExceededException.class);
        verify(model, never()).stream(any(Prompt.class));
    }

    @Test
    void capsOutputTokensForAnyProvider() {
        AssistantProperties properties = enabled();
        properties.setMaxOutputTokens(256);
        ChatModel model = model();
        AssistantService service = service(properties, model, untrackedQuota());

        service.stream(UUID.randomUUID(), "Oi").content().blockLast();

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(prompt.capture());
        assertThat(prompt.getValue().getOptions().getMaxTokens()).isEqualTo(256);
    }

    @Test
    void zeroMaxOutputTokensKeepsTheProviderDefault() {
        AssistantProperties properties = enabled();
        properties.setMaxOutputTokens(0);
        ChatModel model = model();
        AssistantService service = service(properties, model, untrackedQuota());

        service.stream(UUID.randomUUID(), "Oi").content().blockLast();

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(prompt.capture());
        assertThat(prompt.getValue().getOptions().getMaxTokens()).isNull();
    }

    @Test
    void neverExecutesTruncatedToolArgumentsAndRetriesOnceWithALargerBudget() {
        AssistantProperties properties = enabled();
        properties.setMaxOutputTokens(1024);
        properties.setRetryMaxOutputTokens(8192);
        ChatModel model = model();
        DashboardService dashboard = mock(DashboardService.class);
        when(model.stream(any(Prompt.class))).thenReturn(
                Flux.just(truncatedToolCall()),
                Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))))));
        AssistantService service = service(properties, model, untrackedQuota(), dashboard);

        List<String> tokens = service.stream(UUID.randomUUID(), "Qual empresa mais me deu ghosting?")
                .content().collectList().block();

        assertThat(tokens).containsExactly("ok");
        verify(dashboard, never()).getSummary(any());
        ArgumentCaptor<Prompt> prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(model, times(2)).stream(prompts.capture());
        assertThat(prompts.getAllValues()).extracting(p -> p.getOptions().getMaxTokens())
                .containsExactly(1024, 8192);
        long userMessages = prompts.getAllValues().get(1).getInstructions().stream()
                .filter(m -> m.getMessageType() == MessageType.USER).count();
        assertThat(userMessages).as("retry must not duplicate the question in memory").isEqualTo(1);
    }

    @Test
    void endsWithAControlledErrorWhenTheRetryIsTruncatedToo() {
        ChatModel model = model();
        when(model.stream(any(Prompt.class))).thenAnswer(invocation -> Flux.just(truncatedToolCall()));
        AssistantService service = service(enabled(), model, untrackedQuota());

        assertThatThrownBy(() -> service.stream(UUID.randomUUID(), "Ranking").content().blockLast())
                .isInstanceOf(IncompleteToolCallException.class);
        verify(model, times(2)).stream(any(Prompt.class));
        assertThat(new AssistantProviderErrorMapper().map(new IncompleteToolCallException("x")).code())
                .isEqualTo("RESPONSE_INCOMPLETE");
    }

    @Test
    void doesNotRetryProviderFailures() {
        ChatModel model = model();
        when(model.stream(any(Prompt.class))).thenReturn(Flux.error(new IllegalStateException("provider down")));
        AssistantService service = service(enabled(), model, untrackedQuota());

        assertThatThrownBy(() -> service.stream(UUID.randomUUID(), "Oi").content().blockLast())
                .hasMessageContaining("provider down");
        verify(model, times(1)).stream(any(Prompt.class));
    }

    @Test
    void enforcesATotalDeadlineSoTheStreamAlwaysTerminates() {
        AssistantProperties properties = enabled();
        properties.setStreamTimeout(Duration.ofMillis(200));
        ChatModel model = model();
        when(model.stream(any(Prompt.class))).thenReturn(Flux.interval(Duration.ofMillis(50))
                .map(i -> new ChatResponse(List.of(new Generation(new AssistantMessage("t"))))));
        AssistantService service = service(properties, model, untrackedQuota());

        assertThatThrownBy(() -> service.stream(UUID.randomUUID(), "Oi").content().blockLast(Duration.ofSeconds(5)))
                .hasCauseInstanceOf(TimeoutException.class);
        assertThat(new AssistantProviderErrorMapper().map(new TimeoutException()).code()).isEqualTo("TIMEOUT");
    }

    @Test
    void tellsTheModelTodaysDateInTheUsersZone() {
        ChatModel model = model();
        AssistantService service = service(enabled(), model, untrackedQuota());

        service.stream(UUID.randomUUID(), "Oi").content().blockLast();

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(prompt.capture());
        assertThat(prompt.getValue().getSystemMessage().getText())
                .contains("Today is " + java.time.LocalDate.now(java.time.ZoneId.of("America/Sao_Paulo")))
                .contains("aggregateApplications");
    }

    private static ChatResponse truncatedToolCall() {
        AssistantMessage message = AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call_1", "function", "getDashboardSummary",
                        "{\"input\": {\"stat")))
                .build();
        return new ChatResponse(List.of(new Generation(message,
                ChatGenerationMetadata.builder().finishReason("LENGTH").build())));
    }

    private static AssistantProperties enabled() {
        AssistantProperties properties = new AssistantProperties();
        properties.setEnabled(true);
        return properties;
    }

    private static ChatModel model() {
        ChatModel model = mock(ChatModel.class);
        when(model.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))))));
        return model;
    }

    private AssistantService service(AssistantProperties properties, ChatModel model, AssistantQuotaService quota) {
        return service(properties, model, quota, mock(DashboardService.class));
    }

    private AssistantService service(AssistantProperties properties, ChatModel model, AssistantQuotaService quota,
                                     DashboardService dashboard) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        if (model != null) factory.addBean("chatModel", model);
        SecurityUtils security = mock(SecurityUtils.class);
        when(security.getCurrentUserId()).thenReturn(UUID.randomUUID());
        return new AssistantService(factory.getBeanProvider(ChatModel.class),
                mock(AssistantApplicationQueryService.class), dashboard,
                security, properties, new SimpleMeterRegistry(),
                quota, new AssistantProviderErrorMapper());
    }

    private static AssistantQuotaService untrackedQuota() {
        AssistantQuotaService quota = mock(AssistantQuotaService.class);
        when(quota.reserve(any())).thenReturn(AssistantQuotaService.Reservation.untracked());
        return quota;
    }
}
