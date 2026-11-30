package com.jobtracker.unit;

import com.jobtracker.service.assistant.IncompleteToolCallException;
import com.jobtracker.service.assistant.ValidatingToolCallback;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ValidatingToolCallbackTest {
    private final ToolCallback delegate = mock(ToolCallback.class);
    private final ToolCallback callback = new ValidatingToolCallback(delegate);

    ValidatingToolCallbackTest() {
        when(delegate.getToolDefinition()).thenReturn(ToolDefinition.builder()
                .name("aggregateApplications").description("d").inputSchema("{}").build());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"input\": {\"stat", "{\"input\": {\"statuses\": [\"Ghosting\"]", "{\"in",
            "[1, 2]", "\"text\"", "{} trailing"})
    void neverRunsATruncatedOrNonObjectToolCall(String arguments) {
        assertThatThrownBy(() -> callback.call(arguments))
                .isInstanceOf(IncompleteToolCallException.class)
                .extracting(ex -> ((IncompleteToolCallException) ex).toolName())
                .isEqualTo("aggregateApplications");
        verify(delegate, never()).call(anyString());
    }

    @Test
    void delegatesCompleteArgumentsUnchanged() {
        String arguments = "{\"input\": {\"statuses\": [\"Ghosting\"], \"period\": \"THIS_YEAR\"}}";
        when(delegate.call(arguments)).thenReturn("ok");

        assertThat(callback.call(arguments)).isEqualTo("ok");
    }

    @Test
    void treatsBlankArgumentsOfANoArgToolAsAnEmptyObject() {
        when(delegate.call("{}")).thenReturn("ok");

        assertThat(callback.call(" ")).isEqualTo("ok");
    }
}
