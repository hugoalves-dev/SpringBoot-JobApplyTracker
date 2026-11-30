package com.jobtracker.service.status;

import com.jobtracker.entity.JobApplication;
import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Derives the stage/outcome/waitingOn model from the legacy free-text status. Only mappings the legacy data
 * proves on its own are MAPPED; anything ambiguous is NEEDS_REVIEW so nothing is inferred silently.
 * See docs/superpowers/specs/2026-11-30-application-status-model-rfc.md, section 5.2.
 */
public final class LegacyStatusMapper {

    private static final Set<String> REJECTED = keys("Rejected", "REJEITADO", "Rejeitado");
    private static final Set<String> GHOSTING = keys("Ghosting");

    private static final Map<String, StatusMapping> OPEN_STAGES = Map.ofEntries(
            stage("RH", ApplicationStage.APPLIED, null),
            stage("Pending Hiring Manager Response", ApplicationStage.HIRING_MANAGER, WaitingOn.COMPANY),
            stage("FIZ_A_HIRING_MANAGER_AGUARDANDO_ATUALIZACAO", ApplicationStage.HIRING_MANAGER, WaitingOn.COMPANY),
            stage("Fiz a Hiring Manager - Aguardando Atualização", ApplicationStage.HIRING_MANAGER, WaitingOn.COMPANY),
            stage("FIZ_A_RH_AGUARDANDO_ATUALIZACAO", ApplicationStage.RECRUITER_SCREEN, WaitingOn.COMPANY),
            stage("Fiz a RH - Aguardando Atualização", ApplicationStage.RECRUITER_SCREEN, WaitingOn.COMPANY),
            stage("Technical Test", ApplicationStage.ASSESSMENT, null),
            stage("TESTE_TECNICO", ApplicationStage.ASSESSMENT, null),
            stage("Teste Técnico", ApplicationStage.ASSESSMENT, null),
            stage("Pending Technical Test Response", ApplicationStage.ASSESSMENT, WaitingOn.COMPANY),
            stage("FIZ_TESTE_TECNICO_AGUARDANDO_ATUALIZACAO", ApplicationStage.ASSESSMENT, WaitingOn.COMPANY),
            stage("Fiz teste Técnico - aguardando atualização", ApplicationStage.ASSESSMENT, WaitingOn.COMPANY),
            stage("ENTREVISTA_MARCADA", ApplicationStage.INTERVIEW, null),
            stage("Entrevista marcada", ApplicationStage.INTERVIEW, null),
            stage("Offer Negotiation", ApplicationStage.OFFER, null)
    );

    private LegacyStatusMapper() {}

    public static StatusMapping map(String status, String previousStatus, boolean toSendLater, LocalDate applicationDate) {
        String key = key(status);
        if (key == null) {
            return toSendLater && applicationDate == null
                    ? StatusMapping.mapped(ApplicationStage.DRAFT, null, null, "draft")
                    : StatusMapping.needsReview("null-status-inconsistent-draft");
        }
        if (REJECTED.contains(key)) {
            return mapRejected(previousStatus, applicationDate);
        }
        if (GHOSTING.contains(key)) {
            return mapGhosting(previousStatus, applicationDate);
        }
        return openStage(key, applicationDate);
    }

    public static void apply(JobApplication app) {
        StatusMapping mapping = map(app.getStatus(), app.getPreviousStatus(), app.isToSendLater(), app.getApplicationDate());
        app.setStage(mapping.stage());
        app.setOutcome(mapping.outcome());
        app.setWaitingOn(mapping.waitingOn());
        app.setLegacyStatus(app.getStatus());
        app.setStatusMigration(mapping.state());
    }

    private static StatusMapping openStage(String key, LocalDate applicationDate) {
        StatusMapping mapping = OPEN_STAGES.get(key);
        if (mapping == null) {
            return StatusMapping.needsReview("ambiguous-or-unknown-status");
        }
        if (mapping.stage() == ApplicationStage.APPLIED && applicationDate == null) {
            return StatusMapping.needsReview("rh-without-application-date");
        }
        return mapping;
    }

    private static StatusMapping mapRejected(String previousStatus, LocalDate applicationDate) {
        String previous = key(previousStatus);
        if (previous == null && applicationDate == null) {
            // The API never accepts a status without a date, so this shape is the nightly job expiring a draft.
            return StatusMapping.mapped(ApplicationStage.DRAFT, null, null, "scheduler-expired-draft");
        }
        StatusMapping last = previous == null ? null : openStage(previous, applicationDate);
        if (last != null && last.isOpenStage()) {
            return StatusMapping.mapped(last.stage(), ApplicationOutcome.REJECTED, null, "rejected-after-" + last.stage());
        }
        return StatusMapping.mapped(ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null, "rejected-last-known-applied");
    }

    private static StatusMapping mapGhosting(String previousStatus, LocalDate applicationDate) {
        String previous = key(previousStatus);
        if (previous == null) {
            return StatusMapping.needsReview("ghosting-without-previous");
        }
        if (REJECTED.contains(previous)) {
            return applicationDate == null
                    ? StatusMapping.needsReview("ghosting-over-rejected-without-date")
                    : StatusMapping.mapped(ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null, "ghosting-over-rejected");
        }
        StatusMapping last = openStage(previous, applicationDate);
        return last.isOpenStage()
                ? StatusMapping.mapped(last.stage(), null, WaitingOn.COMPANY, "ghosting-after-" + last.stage())
                : StatusMapping.needsReview("ghosting-over-unmappable-previous");
    }

    private static String key(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        return status.trim().toLowerCase(Locale.ROOT);
    }

    private static Set<String> keys(String... values) {
        return Set.of(java.util.Arrays.stream(values).map(LegacyStatusMapper::key).distinct().toArray(String[]::new));
    }

    private static Map.Entry<String, StatusMapping> stage(String legacy, ApplicationStage stage, WaitingOn waitingOn) {
        return Map.entry(key(legacy), StatusMapping.mapped(stage, null, waitingOn, "stage-" + stage));
    }
}
