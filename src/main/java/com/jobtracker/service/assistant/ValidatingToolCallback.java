package com.jobtracker.service.assistant;

import org.jspecify.annotations.Nullable;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;

/** Refuses to run a tool unless its arguments are one complete JSON object. */
public final class ValidatingToolCallback implements ToolCallback {
    private static final JsonMapper JSON = JsonMapper.shared();
    private final ToolCallback delegate;

    public ValidatingToolCallback(ToolCallback delegate) {
        this.delegate = delegate;
    }

    public static ToolCallback[] wrap(ToolCallback... callbacks) {
        return Arrays.stream(callbacks).map(ValidatingToolCallback::new).toArray(ToolCallback[]::new);
    }

    @Override
    public ToolDefinition getToolDefinition() { return delegate.getToolDefinition(); }

    @Override
    public ToolMetadata getToolMetadata() { return delegate.getToolMetadata(); }

    @Override
    public String call(String toolInput) {
        return delegate.call(validated(toolInput));
    }

    @Override
    public String call(String toolInput, @Nullable ToolContext toolContext) {
        return delegate.call(validated(toolInput), toolContext);
    }

    private String validated(String toolInput) {
        if (toolInput == null || toolInput.isBlank()) return "{}";
        String name = getToolDefinition().name();
        try {
            JsonNode node = JSON.readTree(toolInput);
            if (node == null || !node.isObject()) throw new IncompleteToolCallException(name);
        } catch (JacksonException ex) {
            throw new IncompleteToolCallException(name);
        }
        return toolInput;
    }
}
