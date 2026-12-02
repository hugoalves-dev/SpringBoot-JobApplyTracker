# Stage/Outcome Cutover — Frontend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The React app reads and writes stage/outcome/waitingOn instead of the legacy status, forces a stage choice when saving a legacy record, and shows ghosting as calculated by the backend.

**Architecture:** One module (`src/lib/stages.ts`) owns keys, PT-BR fallback labels, ordering and display helpers, fed by `GET /applications/stages`. Every view (form, table, cards, board, filters, metrics) goes through it; `src/lib/statuses.ts` is deleted.

**Tech Stack:** React + TypeScript + Vite, react-hook-form, Tailwind, Playwright (mocked API).

**Spec:** `SpringBoot-JobApplyTracker/docs/superpowers/specs/2026-12-01-application-status-cutover-design.md` §8. **Depends on:** backend plan deployed (fields `stage`, `outcome`, `waitingOn`, `legacyStatus`, `ghosting`; `GET /applications/stages`; `PATCH /applications/{id}/stage`; filters `stage`, `outcome`, `ghosting`).

## Global Constraints

- Stage keys/order: `DRAFT, APPLIED, RECRUITER_SCREEN, HIRING_MANAGER, ASSESSMENT, INTERVIEW, OFFER`; outcomes `HIRED, REJECTED, ROLE_CANCELLED, WITHDREW`; waitingOn `COMPANY, CANDIDATE`.
- Fallback labels: Rascunho, Candidatura enviada, Triagem com RH, Etapa com gestor, Teste técnico, Entrevistas, Proposta / Contratado, Rejeitada, Vaga cancelada, Desisti / Empresa, Eu. "Em andamento" = no outcome.
- Legacy record (`stage == null && legacyStatus != null`): shows `legacyStatus` in italics; the form blocks saving until a stage is chosen, with the copy `Status antigo: "<legacyStatus>". Escolha a etapa para salvar.`
- Form never sends `status`. DRAFT sends `applicationDate: null`.
- Interview confirmation dialog fires when entering a progress stage (`RECRUITER_SCREEN…OFFER`) from a non-progress stage.
- Checks: `npm run typecheck && npm run lint && npx playwright test --trace off`.

## Review Focus

- Editing a legacy record's note only — Save stays disabled until a stage is picked. Test in Task 2.
- Choosing an outcome hides "Aguardando" and the payload sends `waitingOn: null`. Test in Task 2.
- HIRED offered only when stage is OFFER; WITHDREW the only outcome on Rascunho. Test in Task 2.
- Board with an archived ghosted record — no ghosting badge (backend already sends `ghosting:false`); board does not recompute. Test in Task 3.
- Old API response without `stage` (deploy race) — list renders `legacyStatus ?? status` instead of crashing. Test in Task 3.

---

### Task 1: Types, API client, stages module

**Files:** Modify `src/types/index.ts`, `src/api/applications.ts`; Create `src/lib/stages.ts`; Delete `src/lib/statuses.ts`, `APPLICATION_STATUSES`, `TO_SEND_LATER_STATUS`; Modify `tests/` mocks (`mockApi.ts`, `data.ts`).

**Interfaces — Produces:**
- Types `Stage`, `Outcome`, `WaitingOn`; `Application` gains `stage: Stage | null`, `outcome: Outcome | null`, `waitingOn: WaitingOn | null`, `legacyStatus?: string | null`, `ghosting: boolean`; `ApplicationRequest`/`ApplicationPatch` drop `status`, gain the three fields.
- `getStageCatalog(): Promise<StageCatalog>`, `updateStage(id, {stage, outcome?, waitingOn?})`.
- `stages.ts`: `STAGE_ORDER`, `OUTCOMES`, `stageLabel(k)`, `outcomeLabel(k)`, `isProgress(stage)`, `isLegacy(app)`, `displayPhase(app): {label: string, tone: 'draft'|'open'|'closed'|'legacy', ghosting: boolean}`, `allowedOutcomes(stage): Outcome[]`, `useStageCatalog()` (live labels, fallback to constants).

- [ ] Replace every import of `statuses.ts`; `npm run typecheck` passes. Commit.

### Task 2: Application form

**Files:** `src/pages/applications/ApplicationForm.tsx`, `src/lib/interviews.ts` (`requiresInterviewConfirmation(prev: Stage|null, next: Stage)` using `isProgress`); Test `tests/applications.spec.ts`, `tests/interview-confirmation.spec.ts`.

- [ ] Playwright tests: legacy record (`legacyStatus:"Approved"`, `stage:null`) → warning visible, Save disabled; pick Proposta + Contratado → PUT body has `stage:"OFFER", outcome:"HIRED", waitingOn:null` and no `status`. New application default stage APPLIED + waiting COMPANY. Rascunho clears date and limits outcomes to Desisti. Entering Triagem com RH from Candidatura enviada opens the interview confirmation; Teste técnico → Entrevistas does not.
- [ ] Implement: remove the status select, the "to send later" checkbox (Rascunho replaces it) and the statuses fetch; fields Etapa / Resultado / Aguardando per spec §8 sketch. Run → PASS. Commit.

### Task 3: List, table, cards, board, badge

**Files:** `src/components/ui/StatusBadge.tsx` (→ `PhaseBadge`), `src/components/applications/ApplicationsTable.tsx`, `ApplicationsCards.tsx`, `ApplicationsBoard.tsx`; Test `tests/applications.spec.ts`.

- [ ] Tests: badge shows outcome label when closed, else stage label, plus a "ghosting" tag when `ghosting`; legacy shows italic legacy text; response without `stage` falls back to `legacyStatus ?? status`. Board columns = `STAGE_ORDER` + "Encerradas" (cards show the outcome) + "Status antigo" (only if any).
- [ ] Implement with `displayPhase`; PASS; commit.

### Task 4: Filters, metrics, dashboard copy

**Files:** `src/pages/applications/ApplicationsList.tsx`, `src/pages/metrics/Metrics.tsx`, `src/pages/exports/Exports.tsx`, `src/pages/dashboard/Dashboard.tsx` (copy only if needed); Tests `tests/dashboard.spec.ts`, `tests/exports.spec.ts`, metrics spec if present.

- [ ] Quick filter = stage select; advanced filters add Resultado and "Só ghosting" (query `stage`, `outcome`, `ghosting=true`); export filters send `stage[]`/`outcome[]`.
- [ ] Metrics funnel: Applications → Applied (stage ≠ DRAFT, non-legacy) → Contato (stage index ≥ RECRUITER_SCREEN) → Teste técnico (≥ ASSESSMENT) → Entrevistas (≥ INTERVIEW) → Proposta (OFFER) → Contratado (HIRED). Breakdown bars: one per stage, one per outcome, one "Status antigo". Filter = stage.
- [ ] Tests for the funnel numbers with a 7-record fixture (one per case) and for query params sent; PASS; commit.

### Task 5: Verification

- [ ] `npm run typecheck && npm run lint && npx playwright test --trace off` green; `grep -rn "statuses'\|TO_SEND_LATER\|'Rejected'" src` returns nothing. Push, open draft PR, watch CI.
