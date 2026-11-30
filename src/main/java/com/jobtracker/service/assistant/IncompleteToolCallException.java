package com.jobtracker.service.assistant;

/**
 * The model emitted tool arguments that are not a complete JSON object, typically because the
 * response hit its output-token limit mid tool call. Deliberately not a ToolExecutionException:
 * Spring AI would feed that back to the model, which tends to repeat the same oversized call.
 * Stackless and cause-free on purpose: Spring AI logs it at every aggregation layer, and the parser
 * cause could quote fragments of the user's tool arguments.
 */
public class IncompleteToolCallException extends RuntimeException {
    private final String toolName;

    public IncompleteToolCallException(String toolName) {
        super("Incomplete arguments for tool " + toolName, null, false, false);
        this.toolName = toolName;
    }

    public String toolName() { return toolName; }
}
