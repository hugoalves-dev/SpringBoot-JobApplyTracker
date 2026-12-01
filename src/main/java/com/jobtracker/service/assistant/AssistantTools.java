package com.jobtracker.service.assistant;

import com.jobtracker.dto.assistant.AssistantApplicationView;
import com.jobtracker.dto.dashboard.DashboardSummaryResponse;
import com.jobtracker.repository.assistant.AssistantApplicationQueryRepository.ApplicationStats;
import com.jobtracker.service.DashboardService;
import com.jobtracker.service.assistant.AssistantApplicationQueryService.ProfileMatchResult;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class AssistantTools {
    private final UUID userId;
    private final AssistantApplicationQueryService queries;
    private final DashboardService dashboard;
    private final int maxToolCalls;
    private final AtomicInteger toolCalls = new AtomicInteger();
    private final Set<String> sources = ConcurrentHashMap.newKeySet();

    public AssistantTools(UUID userId, AssistantApplicationQueryService queries, DashboardService dashboard) {
        this(userId, queries, dashboard, 0);
    }

    /** maxToolCalls <= 0 means unlimited. Each tool call is an extra provider round-trip. */
    public AssistantTools(UUID userId, AssistantApplicationQueryService queries, DashboardService dashboard,
                          int maxToolCalls) {
        this.userId = userId;
        this.queries = queries;
        this.dashboard = dashboard;
        this.maxToolCalls = maxToolCalls;
    }

    @Tool(description = "Search the authenticated user's applications using hybrid keyword + semantic retrieval "
            + "and optional structured filters. Each result's matchedBy says whether it matched the exact words "
            + "(KEYWORD), only related meaning (SEMANTIC), or both. Never accepts a user ID.")
    public List<AssistantApplicationView> searchApplications(SearchInput input) {
        consumeToolCall();
        sources.add("APPLICATION_SEARCH");
        return queries.search(userId, input.query(), input.organization(), input.status(), input.platform(),
                input.applicationDateFrom(), input.applicationDateTo(), input.archived(), input.limit());
    }

    @Tool(description = "Rank the authenticated user's applications by similarity to their own profile/resume "
            + "documents and explicitly check must-have requirements (stack, seniority, location, work modality, "
            + "salary wording) against each vacancy's stored text. Returns ranks and evidence, never fit scores.")
    public ProfileMatchResult matchApplicationsToProfile(MatchInput input) {
        consumeToolCall();
        sources.add("PROFILE_MATCH");
        return queries.matchProfile(userId, input.profileDocumentId(), input.requiredTerms(),
                input.onlyFullyMatching(), input.organization(), input.status(), input.platform(),
                input.applicationDateFrom(), input.applicationDateTo(), input.archived(), input.limit());
    }

    @Tool(description = "Get one sanitized application by ID, scoped to the authenticated user.")
    public AssistantApplicationView getApplication(GetInput input) {
        consumeToolCall();
        sources.add("APPLICATION_DETAIL");
        return queries.get(userId, input.applicationId());
    }

    @Tool(description = "Rank and count the authenticated user's applications grouped by company (organization) "
            + "and/or status, computed in the database. Use this first for rankings, totals per company or status, "
            + "distributions and 'which company ... the most' questions, e.g. companies with the most Ghosting this "
            + "year. Status is the CURRENT phase (the outcome when closed, otherwise the stage; ghosting is calculated) and periods filter by application date. Groups with the same rank "
            + "are tied. Never fetch timelines or search results to count by hand.")
    public ApplicationAggregation aggregateApplications(AggregateInput input) {
        consumeToolCall();
        sources.add("APPLICATION_AGGREGATION");
        return queries.aggregate(userId, input.groupBy(), input.statuses(), input.organization(), input.period(),
                input.applicationDateFrom(), input.applicationDateTo(), input.archived(), input.limit());
    }

    @Tool(description = "Count applications and interviews for a single filter combination. For counts per company "
            + "or per status use aggregateApplications.")
    public ApplicationStats getApplicationStats(StatsInput input) {
        consumeToolCall();
        sources.add("APPLICATION_STATS");
        return queries.stats(userId, input.query(), input.organization(), input.status(), input.platform(),
                input.applicationDateFrom(), input.applicationDateTo(), input.archived());
    }

    @Tool(description = "Get a bounded chronological list of individual applications, for the details or history "
            + "of specific applications. Not for counting or ranking: use aggregateApplications for that.")
    public List<AssistantApplicationView> getApplicationTimeline(TimelineInput input) {
        consumeToolCall();
        sources.add("APPLICATION_TIMELINE");
        return queries.timeline(userId, input.organization(), input.status(), input.applicationDateFrom(),
                input.applicationDateTo(), input.archived(), input.oldestFirst(), input.limit());
    }

    @Tool(description = "Get the existing ApplyWell dashboard summary for the authenticated user.")
    public DashboardSummaryResponse getDashboardSummary() {
        consumeToolCall();
        sources.add("DASHBOARD_SUMMARY");
        return dashboard.getSummary(userId);
    }

    public Set<String> sources() { return Set.copyOf(sources); }

    public int toolCalls() { return toolCalls.get(); }

    private void consumeToolCall() {
        if (toolCalls.incrementAndGet() > maxToolCalls && maxToolCalls > 0) {
            throw new IllegalStateException(
                    "Tool call budget exhausted for this request. Answer using the data already retrieved.");
        }
    }

    public record SearchInput(
            @ToolParam(description = "Optional free-text search query.", required = false) String query,
            @ToolParam(description = "Optional exact organization filter.", required = false) String organization,
            @ToolParam(description = "Optional phase filter. Stage key (DRAFT, APPLIED, RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER), outcome key (HIRED, REJECTED, ROLE_CANCELLED, WITHDREW) or Ghosting.", required = false) String status,
            @ToolParam(description = "Optional application platform filter.", required = false) String platform,
            @ToolParam(description = "Optional inclusive application date lower bound.", required = false) LocalDate applicationDateFrom,
            @ToolParam(description = "Optional inclusive application date upper bound.", required = false) LocalDate applicationDateTo,
            boolean archived,
            @ToolParam(description = "Optional result limit.", required = false) Integer limit) {}
    public record MatchInput(
            @ToolParam(description = "Optional profile document ID; omit to use all of the user's indexed profile documents.", required = false) UUID profileDocumentId,
            @ToolParam(description = "Optional must-have terms checked literally in the vacancy text, e.g. [\"Java\", \"Senior\", \"Remote\"].", required = false) List<String> requiredTerms,
            @ToolParam(description = "When true, drop applications missing any required term.", required = false) boolean onlyFullyMatching,
            @ToolParam(description = "Optional exact organization filter.", required = false) String organization,
            @ToolParam(description = "Optional phase filter. Stage key (DRAFT, APPLIED, RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER), outcome key (HIRED, REJECTED, ROLE_CANCELLED, WITHDREW) or Ghosting.", required = false) String status,
            @ToolParam(description = "Optional application platform filter.", required = false) String platform,
            @ToolParam(description = "Optional inclusive application date lower bound.", required = false) LocalDate applicationDateFrom,
            @ToolParam(description = "Optional inclusive application date upper bound.", required = false) LocalDate applicationDateTo,
            boolean archived,
            @ToolParam(description = "Optional result limit.", required = false) Integer limit) {}
    public record AggregateInput(
            @ToolParam(description = "ORGANIZATION (default), STATUS or ORGANIZATION_AND_STATUS.", required = false) ApplicationAggregation.GroupBy groupBy,
            @ToolParam(description = "Optional phases to include, e.g. [\"REJECTED\", \"Ghosting\"]. Stage key (DRAFT, APPLIED, RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER), outcome key (HIRED, REJECTED, ROLE_CANCELLED, WITHDREW) or Ghosting. Legacy status names are translated.", required = false) List<String> statuses,
            @ToolParam(description = "Optional exact organization filter.", required = false) String organization,
            @ToolParam(description = "Optional relative period resolved in the user's time zone, e.g. THIS_YEAR. Ignored when an explicit date bound is given.", required = false) ApplicationPeriod.Relative period,
            @ToolParam(description = "Optional inclusive application date lower bound.", required = false) LocalDate applicationDateFrom,
            @ToolParam(description = "Optional inclusive application date upper bound.", required = false) LocalDate applicationDateTo,
            @ToolParam(description = "Omit to include archived and active applications; true for archived only; false for active only.", required = false) Boolean archived,
            @ToolParam(description = "Optional maximum number of groups.", required = false) Integer limit) {}
    public record GetInput(UUID applicationId) {}
    public record StatsInput(String query, String organization, String status, String platform,
                             LocalDate applicationDateFrom, LocalDate applicationDateTo,
                             boolean archived) {}
    public record TimelineInput(String organization, String status, LocalDate applicationDateFrom,
                                LocalDate applicationDateTo, boolean archived,
                                boolean oldestFirst, Integer limit) {}
}
