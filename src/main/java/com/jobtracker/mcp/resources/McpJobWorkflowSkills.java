package com.jobtracker.mcp.resources;

import com.jobtracker.mcp.audit.AuditMcpOperation;
import com.jobtracker.exception.BadRequestException;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.ai.mcp.annotation.context.McpSyncRequestContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Service
public class McpJobWorkflowSkills {

    public static final String JOB_SEARCH = "job-search";
    public static final String TRACKING_JOB_LEADS = "tracking-job-leads";
    public static final String JOB_SEARCH_URI = "skill://applywell/job-search/SKILL.md";
    public static final String TRACKING_URI = "skill://applywell/tracking-job-leads/SKILL.md";

    private final String jobSearch = load(JOB_SEARCH);
    private final String tracking = load(TRACKING_JOB_LEADS);

    @McpResource(uri = JOB_SEARCH_URI, name = JOB_SEARCH, title = "Job Search",
            description = "Verified social-post job discovery workflow", mimeType = "text/markdown",
            annotations = @McpResource.McpAnnotations(audience = {Role.ASSISTANT}, priority = 1.0d))
    @AuditMcpOperation(action = "Job Search Skill")
    public String jobSearchResource(McpSyncServerExchange exchange) {
        return jobSearch;
    }

    @McpResource(uri = TRACKING_URI, name = TRACKING_JOB_LEADS, title = "Tracking Job Leads",
            description = "Deduplicate, register, tailor resumes and optionally draft email", mimeType = "text/markdown",
            annotations = @McpResource.McpAnnotations(audience = {Role.ASSISTANT}, priority = 1.0d))
    @AuditMcpOperation(action = "Tracking Job Leads Skill")
    public String trackingResource(McpSyncServerExchange exchange) {
        return tracking;
    }

    @McpPrompt(name = JOB_SEARCH, title = "Job Search",
            description = "Search and verify social-network vacancy posts with the user's filters")
    public GetPromptResult jobSearchPrompt() {
        return prompt("Job Search", jobSearch);
    }

    @McpPrompt(name = TRACKING_JOB_LEADS, title = "Tracking Job Leads",
            description = "Register verified leads, generate linked CVs and prepare authorized unsent drafts")
    public GetPromptResult trackingPrompt() {
        return prompt("Tracking Job Leads", tracking);
    }

    @McpTool(name = "Get-Workflow-Instructions", title = "Get Workflow Instructions",
            description = "Read the job-search or tracking-job-leads workflow before starting the corresponding task. "
                    + "Read-only; does not search, create applications, generate files, or draft emails.",
            annotations = @McpTool.McpAnnotations(readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    @AuditMcpOperation(action = "Get-Workflow-Instructions")
    public String getWorkflowInstructions(McpSyncRequestContext ctx,
            @McpToolParam(required = true, description = "Exact workflow name: job-search or tracking-job-leads") String name) {
        if (JOB_SEARCH.equals(name)) {
            return jobSearch;
        }
        if (TRACKING_JOB_LEADS.equals(name)) {
            return tracking;
        }
        throw new BadRequestException("Unknown workflow. Use job-search or tracking-job-leads.");
    }

    private static GetPromptResult prompt(String title, String instructions) {
        return new GetPromptResult(title, List.of(new PromptMessage(Role.USER, new TextContent(instructions))));
    }

    private static String load(String name) {
        var resource = new ClassPathResource("mcp/skills/" + name + "/SKILL.md");
        try (var stream = resource.getInputStream()) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException("Cannot load workflow " + name, ex);
        }
    }
}
