package com.jobtracker.unit.mcp;

import com.jobtracker.exception.BadRequestException;
import com.jobtracker.mcp.resources.McpJobWorkflowSkills;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpJobWorkflowSkillsTest {

    private final McpJobWorkflowSkills skills = new McpJobWorkflowSkills();

    @Test
    void searchUsesOneSourceAcrossResourcePromptAndTool() {
        String content = skills.jobSearchResource(null);
        assertThat(content).startsWith("---\nname: job-search")
                .contains("AND \"vaga\"", "AND \"oportunidade\"", "AND \"contratando\"", "AND \"vagas\"",
                        "direct individual-post permalink", "incomplete coverage", "read-only");
        assertThat(skills.getWorkflowInstructions(null, "job-search")).isEqualTo(content);
        assertThat(((TextContent) skills.jobSearchPrompt().messages().getFirst().content()).text())
                .isEqualTo(content);
    }

    @Test
    void trackingUsesCurrentNativeContractsAcrossResourcePromptAndTool() {
        String content = skills.trackingResource(null);
        assertThat(content).startsWith("---\nname: tracking-job-leads")
                .contains("stage DRAFT", "toSendLater: true", "archived=false", "archived=true",
                        "List-Base-Information", "Get-Base-Information-Content", "Detect-Resume-Placeholders",
                        "Generate-Application-Resume", "workflowCompleted: true", "documentUrl", "pdfUrl",
                        "List-Email-Accounts", "Create-Email-Draft", "attachResume=true", "Never invent recipients");
        assertThat(skills.getWorkflowInstructions(null, "tracking-job-leads")).isEqualTo(content);
        assertThat(((TextContent) skills.trackingPrompt().messages().getFirst().content()).text())
                .isEqualTo(content);
    }

    @Test
    void rejectsUnknownWorkflowNamesInsteadOfReadingArbitraryFiles() {
        assertThatThrownBy(() -> skills.getWorkflowInstructions(null, "../application.yml"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> skills.getWorkflowInstructions(null, null))
                .isInstanceOf(BadRequestException.class);
    }
}
