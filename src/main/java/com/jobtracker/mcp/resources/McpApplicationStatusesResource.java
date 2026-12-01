package com.jobtracker.mcp.resources;

import com.jobtracker.dto.application.StageCatalogResponse;
import com.jobtracker.service.status.StageCatalog;
import com.jobtracker.mcp.McpResourcesConfig;
import com.jobtracker.mcp.audit.AuditMcpOperation;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.Role;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.McpResource.McpAnnotations;
import org.springframework.stereotype.Service;


@Service
public class McpApplicationStatusesResource {

    private static final String LAST_MODIFIED = "2026-12-01";


    @McpResource(
            uri = McpResourcesConfig.URI_APPLICATION_STATUSES,
            name = "Application Statuses",
            title = "Application Statuses",
            description = "Markdown catalog of stages, outcomes and waiting-on values with entry criteria.",
            mimeType = "text/markdown",
            annotations = @McpAnnotations(
                    audience = {Role.ASSISTANT},
                    lastModified = LAST_MODIFIED,
                    priority = 0.9d))
    @AuditMcpOperation(action = "Application Statuses")
    public String applicationStatuses(McpSyncServerExchange exchange) {
        StageCatalogResponse catalog = StageCatalog.catalog();
        StringBuilder text = new StringBuilder("""
                # Application funnel model

                Send `stage` (and `outcome` when closing). Keys are case-insensitive. Ghosting is calculated, never set.

                ## Stages
                """);
        catalog.stages().forEach(o -> text.append("- `").append(o.key()).append("` (").append(o.label()).append("): ")
                .append(o.description()).append('\n'));
        text.append("\n## Outcomes\n");
        catalog.outcomes().forEach(o -> text.append("- `").append(o.key()).append("` (").append(o.label()).append("): ")
                .append(o.description()).append('\n'));
        text.append("\n## Waiting on\n");
        catalog.waitingOn().forEach(o -> text.append("- `").append(o.key()).append("`: ").append(o.description()).append('\n'));
        return text.toString();
    }
}
