package com.jobtracker.mcp.resources;

import com.jobtracker.entity.ApplicationStatusEntity;
import com.jobtracker.mcp.McpResourcesConfig;
import com.jobtracker.mcp.audit.AuditMcpOperation;
import com.jobtracker.repository.ApplicationStatusRepository;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.Role;
import org.springframework.ai.mcp.annotation.McpResource;
import org.springframework.ai.mcp.annotation.McpResource.McpAnnotations;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class McpApplicationStatusesResource {

    private static final String LAST_MODIFIED = "2026-11-30";

    private static final Map<String, String> MEANINGS = Map.of(
            "RH", "application sent (manual or automatic); no recruiter contact implied",
            "Pending HR Response", "a human recruiter contacted or screened the candidate and a reply is pending; never for automatic acknowledgements",
            "Pending Hiring Manager Response", "the candidate talked to the hiring manager and a reply is pending",
            "Technical Test", "assessment received or in progress",
            "Pending Technical Test Response", "assessment submitted, waiting for feedback",
            "Offer Negotiation", "offer received or being negotiated; not an acceptance",
            "Ghosting", "no reply after follow-ups",
            "Rejected", "the company explicitly rejected the candidate; if the role was cancelled, say so in the note",
            "Approved", "hired: offer accepted and confirmed");

    private final ApplicationStatusRepository applicationStatusRepository;

    public McpApplicationStatusesResource(ApplicationStatusRepository applicationStatusRepository) {
        this.applicationStatusRepository = applicationStatusRepository;
    }

    @McpResource(
            uri = McpResourcesConfig.URI_APPLICATION_STATUSES,
            name = "Application Statuses",
            title = "Application Statuses",
            description = "Markdown catalog of valid application statuses.",
            mimeType = "text/markdown",
            annotations = @McpAnnotations(
                    audience = {Role.ASSISTANT},
                    lastModified = LAST_MODIFIED,
                    priority = 0.9d))
    @AuditMcpOperation(action = "Application Statuses")
    public String applicationStatuses(McpSyncServerExchange exchange) {
        StringBuilder text = new StringBuilder("""
                # Valid Application Status Values

                Use the exact names below (case-sensitive). Call List-Statuses or \
                GET /api/v1/applications/statuses to retrieve them at runtime.

                """);

        for (ApplicationStatusEntity status : applicationStatusRepository.findAllByOrderByDisplayOrderAsc()) {
            text.append("- ").append(status.getName());
            String meaning = MEANINGS.get(status.getName());
            if (meaning != null) {
                text.append(" — ").append(meaning);
            }
            text.append('\n');
        }

        text.append("\nOmit status (pass null) when logging a draft/to-send-later application.\n");
        return text.toString();
    }
}
