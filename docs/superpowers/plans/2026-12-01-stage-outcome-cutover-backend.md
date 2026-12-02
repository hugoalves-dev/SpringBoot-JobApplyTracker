# Stage/Outcome Cutover — Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make stage/outcome/waitingOn the read and write model for every backend consumer (REST, MCP, assistant, dashboard, metrics, gamification, export), with best-effort conversion of legacy statuses and calculated ghosting.

**Architecture:** A pure `LegacyStatusMapper` converts legacy values; a `StageResolver` decides the stage of every content write (explicit stage → convertible legacy status → keep current, failing on unconverted records); `GhostingPolicy` is the single ghosting rule used by responses, dashboard, analytics and gamification. Legacy `status` stays accepted on input during the transition so the current frontend keeps working.

**Tech Stack:** Spring Boot 4, JPA/Hibernate, Flyway (PostgreSQL), Spring AI MCP annotations, JUnit 5 + Mockito.

**Spec:** `docs/superpowers/specs/2026-12-01-application-status-cutover-design.md` (conversion table §3, write rules §6, ghosting §5)

## Global Constraints

- Keys: stages `DRAFT, APPLIED, RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER`; outcomes `HIRED, REJECTED, ROLE_CANCELLED, WITHDREW`; waitingOn `COMPANY, CANDIDATE`.
- "Progress" stages (interview metrics, gamification): `RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER`.
- Unconverted ⇔ `stage IS NULL AND legacy_status IS NOT NULL`; never attempted ⇔ `legacy_status IS NULL AND stage IS NULL`.
- Consistency: outcome requires stage; DRAFT allows only `WITHDREW`; `HIRED` requires `OFFER`; waitingOn is stored null when outcome is set or stage is DRAFT; stage ≠ DRAFT requires `applicationDate`; DRAFT clears `applicationDate` and sets `to_send_later=true`.
- Ghosting: `stage != null && stage != DRAFT && outcome == null && waitingOn != CANDIDATE && !archived && updatedAt < now - app.applications.ghosting-after-days (default 30)`. Never persisted.
- `status` column: **transition rule (deviation from spec §4, for the old frontend)** — a write that arrives as a legacy status stores that value in `status`; a write that arrives as `stage` stores `status = null`. No business logic reads `status`.
- API error messages in English, as today. MCP copy in English.
- Migrations only in `src/main/resources/db/migration/postgresql/`. V40 is unreleased: rewrite it in place.
- Local checks: `mvn -B -ntp -q test -Dtest='com.jobtracker.unit.**.*Test' -Dsurefire.failIfNoSpecifiedTests=false` (ITs need Docker → CI).

## Review Focus

- Archive/restore/mark-DM/reminder/delete on an **unconverted** record — must succeed without a stage. Test in Task 2.
- PATCH that only changes `applicationDate` to null on an open (non-DRAFT) record — must 400, not silently turn it into a draft. Test in Task 2.
- Legacy `status: "TO_SEND_LATER"` or blank from the current frontend — must map to DRAFT. Test in Task 2.
- Dashboard totals with unconverted records — they count in `totalApplications` and in no stage/outcome bucket. Test in Task 4.
- Ghosting boundary at exactly 30 days and on archived records. Test in Task 3.

---

### Task 1: Converter rules + schema/backfill rework

**Files:** Modify `entity/enums/ApplicationStage.java` (add `boolean isProgress()`), `service/status/LegacyStatusMapper.java`, `service/status/StatusMapping.java` → replace with `service/status/StageState.java`, `service/status/LegacyStatusBackfill.java`, `entity/JobApplication.java` (drop `statusMigration`; add `void applyStage(StageState s)`), `repository/ApplicationRepository.java`, `postgresql/V40__add_application_stage_outcome.sql` (drop `status_migration` + its index); Delete `entity/enums/StatusMigrationState.java`; Tests `unit/status/LegacyStatusMapperTest.java`, `unit/status/LegacyStatusBackfillTest.java`.

**Interfaces — Produces:**
- `record StageState(ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn)` with `StageState normalized()` (applies waitingOn-null rule) and `void validate()` (throws `BadRequestException` per Global Constraints).
- `static Optional<StageState> LegacyStatusMapper.map(String status, String previousStatus, boolean toSendLater, LocalDate applicationDate)` — empty = not converted. Blank or `TO_SEND_LATER` status is treated like null.
- `JobApplication#applyStage(StageState)` sets stage/outcome/waitingOn, `toSendLater = stage == DRAFT`, clears `applicationDate` on DRAFT.
- `ApplicationRepository#findTop500ByLegacyStatusIsNullAndStageIsNullOrderByIdAsc()`; `applyStatusMapping(UUID id, ApplicationStage, ApplicationOutcome, WaitingOn, String legacyStatus)` (bulk, `WHERE legacy_status IS NULL AND stage IS NULL`). For rows that do not convert, it still writes `legacyStatus` so they are not retried.

- [ ] Rewrite mapper tests to the spec §3 table, one case per row, including: `Pending HR Response`→RECRUITER_SCREEN+COMPANY; `RH (Negociação)`→OFFER; `Approved`→OFFER+HIRED; `Tarde demais` with date→APPLIED+WITHDREW, without→DRAFT+WITHDREW; Ghosting over `Approved`→OFFER+HIRED; Ghosting over `Tarde demais`→APPLIED+WITHDREW; Ghosting without previous + date→APPLIED+COMPANY; Ghosting without date→empty; `RH` without date→empty; `"garbage"`→empty; `" rejected "`→APPLIED+REJECTED. Backfill test: unconverted row is written with null stage and its legacy value; second run reads nothing.
- [ ] Run → FAIL. Implement. Run → PASS. Commit `refactor(status): best-effort conversion, drop NEEDS_REVIEW`.

### Task 2: Stage resolution on writes

**Files:** Create `service/status/StageResolver.java`, `service/status/StageInput.java`; Modify `dto/application/ApplicationRequest.java`, `ApplicationPatchRequest.java` (+ `hasStage()`, etc.), `service/ApplicationService.java`, `controller/ApplicationController.java`; Create `dto/application/UpdateStageRequest.java`; Test `unit/status/StageResolverTest.java`, `unit/ApplicationServiceTest.java`.

**Interfaces:**
- Consumes: `StageState`, `LegacyStatusMapper.map`, `JobApplication#applyStage`.
- Produces: `record StageInput(boolean stageProvided, ApplicationStage stage, ApplicationOutcome outcome, WaitingOn waitingOn, boolean legacyProvided, String legacyStatus)`; `static StageState StageResolver.resolve(JobApplication current, StageInput input, LocalDate effectiveApplicationDate)` — rules spec §6 1-3; unconverted + nothing provided → `BadRequestException("This application still uses a legacy status; provide a stage")`; unconvertible legacy → `BadRequestException("Status '<v>' cannot be converted; provide a stage")`.
- `ApplicationService#updateStage(UUID id, UpdateStageRequest)`; `PATCH /api/v1/applications/{id}/stage`. `updateStatus` keeps working through the resolver.
- Request fields `stage`, `outcome`, `waitingOn` (enum-typed, Jackson rejects unknown keys with 400). `status` stays, documented as legacy.
- `status` column per the transition rule in Global Constraints.

- [ ] Tests (`StageResolverTest`): explicit stage wins over legacy; convertible legacy used; unconvertible legacy → 400; nothing provided keeps current; nothing provided on unconverted → 400; `TO_SEND_LATER` → DRAFT; HIRED with ASSESSMENT → 400; outcome on DRAFT other than WITHDREW → 400.
- [ ] Tests (`ApplicationServiceTest`): create with `stage=APPLIED` + date → `status` null, `toSendLater` false; create with legacy `RH` → stage APPLIED and `status` "RH"; patch note-only on unconverted → 400; `archive`, `markDmSent`, `updateReminder` on unconverted succeed; patch `applicationDate=null` on APPLIED → 400; `updateStage(DRAFT)` clears the date.
- [ ] Run → FAIL. Implement; delete the old `applyStatusChange`/`previous_status` bookkeeping (resolver replaces it; `previous_status` is no longer written). Run → PASS. Commit.

### Task 3: Ghosting policy, scheduler removal, response shape

**Files:** Create `service/status/GhostingPolicy.java`; Delete `tasks/StaleApplicationsScheduler.java` + its test; Modify `application.yml` (`app.applications.ghosting-after-days: 30`), `dto/application/ApplicationResponse.java`, `mapper/ApplicationMapper.java` (now a bean that gets `GhostingPolicy`), `repository/ApplicationRepository.java`; Test `unit/status/GhostingPolicyTest.java`.

**Interfaces — Produces:**
- `GhostingPolicy#isGhosting(JobApplication app)`, `GhostingPolicy#cutoff(): LocalDateTime` (uses an injected `Clock`).
- `ApplicationRepository#countGhosting(UUID userId, LocalDateTime cutoff)` and a reusable `ApplicationSpecifications.ghosting(LocalDateTime cutoff)` — the same predicate as `isGhosting`, archived excluded.
- `ApplicationResponse`: replace `statusMigration` with `String legacyStatus` (non-null only when unconverted) and `boolean ghosting`; keep `stage`, `outcome`, `waitingOn`, `status`.

- [ ] Tests: each false term flips the result (DRAFT, outcome set, CANDIDATE, archived, null stage); `updatedAt` 29 days → false, 31 → true; waitingOn null → counts.
- [ ] Implement; PASS; commit.

### Task 4: Dashboard, interview metrics, gamification

**Files:** Modify `service/DashboardService.java`, `service/InterviewMetricsService.java`, `service/GamificationService.java`, `repository/ApplicationRepository.java`; Tests `unit/DashboardServiceTest.java` (create if absent), `InterviewMetricsServiceTest`, `GamificationServiceTest`.

**Interfaces:**
- `InterviewMetricsService#recordStageTransition(JobApplication app, ApplicationStage from, ApplicationStage to)` — records when `to.isProgress() && (from == null || !from.isProgress())`; `old_status/new_status` get the stage names.
- `GamificationService#onApplicationUpdated(JobApplication, ApplicationStage previousStage, boolean previousInterviewScheduled, String previousNote)` and `onApplicationStageUpdated(JobApplication, ApplicationStage previousStage)`; interview progress = entering a progress stage; OFFER_WON = entering OFFER; GHOSTBUSTER = any `GhostingPolicy#isGhosting`.
- Dashboard: `toSendLater` = stage DRAFT; `waitingResponses` = open, stage ∉ {null, DRAFT}, waitingOn ≠ CANDIDATE, not archived; `rejectedCount` = outcome REJECTED; `ghostingCount` = `countGhosting`.

- [ ] Tests: fixture with one of each (DRAFT, APPLIED waiting, ASSESSMENT waiting CANDIDATE, REJECTED, ROLE_CANCELLED, stale APPLIED, unconverted) → expected counts (`rejectedCount` 1, ghosting 1, toSendLater 1, total 7). Entering RECRUITER_SCREEN from APPLIED records one event; ASSESSMENT→INTERVIEW records none.
- [ ] Implement; remove the legacy string sets; PASS; commit.

### Task 5: Filters, specifications, export

**Files:** `dto/application/ApplicationFilter.java`, `dto/export/ExportFilters.java`, `repository/ApplicationSpecifications.java`, `controller/ApplicationController.java` (query params `stage`, `outcome`, `ghosting`), `service/export/ExportColumn.java`; Tests `unit/export/*`, `ApplicationSpecifications` coverage via `ApplicationRepositoryIT` (CI).

- [ ] Filters accept `stage`, `outcome` (lists for export), `ghosting` (Boolean); legacy `status` is converted with `LegacyStatusMapper.map(status, null, false, LocalDate.MIN)` to stage/outcome predicates; `TO_SEND_LATER` → DRAFT; unconvertible legacy filters on `legacy_status` equality. Global search also matches stage/outcome keys.
- [ ] Export columns: `STATUS` becomes the display of `outcome ?: stage ?: legacy_status`; add `STAGE`, `OUTCOME`, `WAITING_ON`, `GHOSTING`.
- [ ] Tests for legacy-filter translation and export column values; PASS; commit.

### Task 6: Assistant queries

**Files:** `repository/assistant/AssistantApplicationQueryRepository.java`, `service/assistant/AssistantTools.java`, `service/assistant/AssistantApplicationQueryService.java`; Tests `unit/AssistantApplicationQueryRepositoryTest.java`, `AssistantToolsTest.java`.

- [ ] Replace `CANONICAL_STATUS` with `COALESCE(outcome, stage, legacy_status)` exposed as `phase`; filters accept stage/outcome keys or legacy names (translated by the mapper); the `GroupBy.STATUS` aggregate groups by `phase`. Tool descriptions list the new keys. `"Ghosting"` in a filter means the ghosting predicate.
- [ ] Update tests' expected SQL fragments and alias cases; PASS; commit.

### Task 7: Catalog endpoint + MCP

**Files:** Create `dto/application/StageCatalogResponse.java`, `service/status/StageCatalog.java`; Modify `ApplicationController` (`GET /applications/stages`), `mcp/tools/McpApplicationTools.java`, `mcp/tools/McpAnalyticsTools.java`, `mcp/resources/McpApplicationStatusesResource.java`, `McpApplicationCreationRulesResource.java`, `McpApplicationLifecycleRulesResource.java`, `mcp/McpPromptsConfig.java`; Tests `unit/mcp/*`.

**Interfaces:** `record StageCatalogResponse(List<Option> stages, List<Option> outcomes, List<Option> waitingOn)`, `record Option(String key, String label, String description)`; PT-BR labels: Rascunho, Candidatura enviada, Triagem com RH, Etapa com gestor, Teste técnico, Entrevistas, Proposta / Contratado, Rejeitada, Vaga cancelada, Desisti / Empresa, Eu. Descriptions = RFC §3 entry criteria.

- [ ] MCP: `Create-Application`/`Update-Application`/`Patch-Application` gain `stage`, `outcome`, `waitingOn`; new `Update-Application-Stage(id, stage, outcome?, waitingOn?)`; `List-Statuses` returns the catalog as markdown; resources rewritten (APPLIED = sent, no recruiter contact; Rejected only for explicit rejection, ROLE_CANCELLED for cancelled roles; never archive on close); `Get-Analytics` uses outcome/ghosting/stage breakdowns.
- [ ] Tests: catalog lists all keys; `Update-Application-Stage` delegates; analytics counts with the Task 4 fixture; bump `LAST_MODIFIED`. PASS; commit.

### Task 8: Verification and rollout

- [ ] Run the unit suite command; expect 0 failures. `grep -rn '"Rejected"\|"Ghosting"\|"Offer Negotiation"' src/main/java` → only `LegacyStatusMapper`, `ApplicationStatus`, seeding/catalog compat.
- [ ] Push; CI green (ITs). Update PR description with "what changes on the dashboard" (spec §9.5).
- [ ] After backend deploy: n8n workflow `V8fLB09X5wjN6ZeY` → `stage: "APPLIED"` instead of `status: "RH"`.
