package com.jobtracker.service.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Best-effort conversion of the legacy free-text status into stage/outcome/waitingOn, following the table agreed in
 * docs/superpowers/specs/2026-12-01-application-status-cutover-design.md §3. Empty means "keep the legacy value".
 */
public final class LegacyStatusMapper {

    private static final String TO_SEND_LATER = "to_send_later";
    private static final Set<String> REJECTED = keys("Rejected", "REJEITADO", "Rejeitado");
    private static final Set<String> GHOSTING = keys("Ghosting");
    private static final Set<String> WITHDRAWN = keys("Tarde demais", "TARDE_DEMAIS");
    private static final Set<String> HIRED = keys("Approved");

    private static final Map<String, StageState> OPEN_STAGES = Map.ofEntries(
            open("RH", ApplicationStage.APPLIED, null),
            open("Pending HR Response", ApplicationStage.RECRUITER_SCREEN, WaitingOn.COMPANY),
            open("FIZ_A_RH_AGUARDANDO_ATUALIZACAO", ApplicationStage.RECRUITER_SCREEN, WaitingOn.COMPANY),
            open("Fiz a RH - Aguardando Atualização", ApplicationStage.RECRUITER_SCREEN, WaitingOn.COMPANY),
            open("Pending Hiring Manager Response", ApplicationStage.HIRING_MANAGER, WaitingOn.COMPANY),
            open("FIZ_A_HIRING_MANAGER_AGUARDANDO_ATUALIZACAO", ApplicationStage.HIRING_MANAGER, WaitingOn.COMPANY),
            open("Fiz a Hiring Manager - Aguardando Atualização", ApplicationStage.HIRING_MANAGER, WaitingOn.COMPANY),
            open("Technical Test", ApplicationStage.ASSESSMENT, null),
            open("TESTE_TECNICO", ApplicationStage.ASSESSMENT, null),
            open("Teste Técnico", ApplicationStage.ASSESSMENT, null),
            open("Pending Technical Test Response", ApplicationStage.ASSESSMENT, WaitingOn.COMPANY),
            open("FIZ_TESTE_TECNICO_AGUARDANDO_ATUALIZACAO", ApplicationStage.ASSESSMENT, WaitingOn.COMPANY),
            open("Fiz teste Técnico - aguardando atualização", ApplicationStage.ASSESSMENT, WaitingOn.COMPANY),
            open("ENTREVISTA_MARCADA", ApplicationStage.INTERVIEW, null),
            open("Entrevista marcada", ApplicationStage.INTERVIEW, null),
            open("Offer Negotiation", ApplicationStage.OFFER, null),
            open("RH (Negociação)", ApplicationStage.OFFER, null),
            open("RH_NEGOCIACAO", ApplicationStage.OFFER, null)
    );

    private LegacyStatusMapper() {}

    public static Optional<StageState> map(String status, String previousStatus, boolean toSendLater, LocalDate applicationDate) {
        String key = key(status);
        if (key == null || key.equals(TO_SEND_LATER)) {
            return applicationDate == null && (toSendLater || key != null)
                    ? Optional.of(new StageState(ApplicationStage.DRAFT, null, null))
                    : Optional.empty();
        }
        if (GHOSTING.contains(key)) {
            return ghosting(key(previousStatus), applicationDate);
        }
        if (REJECTED.contains(key)) {
            return rejected(key(previousStatus), applicationDate);
        }
        return closingOrOpen(key, applicationDate);
    }

    private static Optional<StageState> closingOrOpen(String key, LocalDate applicationDate) {
        if (HIRED.contains(key)) {
            return Optional.of(new StageState(ApplicationStage.OFFER, ApplicationOutcome.HIRED, null));
        }
        if (WITHDRAWN.contains(key)) {
            ApplicationStage stage = applicationDate == null ? ApplicationStage.DRAFT : ApplicationStage.APPLIED;
            return Optional.of(new StageState(stage, ApplicationOutcome.WITHDREW, null));
        }
        StageState open = OPEN_STAGES.get(key);
        if (open == null || (open.stage() == ApplicationStage.APPLIED && applicationDate == null)) {
            return Optional.empty();
        }
        return Optional.of(open);
    }

    private static Optional<StageState> rejected(String previous, LocalDate applicationDate) {
        if (previous == null && applicationDate == null) {
            // The API never accepted a status without a date: this shape is the old nightly job expiring a draft.
            return Optional.of(new StageState(ApplicationStage.DRAFT, null, null));
        }
        ApplicationStage last = previous == null ? null : openStage(previous, applicationDate);
        return Optional.of(new StageState(last != null ? last : ApplicationStage.APPLIED, ApplicationOutcome.REJECTED, null));
    }

    private static Optional<StageState> ghosting(String previous, LocalDate applicationDate) {
        // A closing status under Ghosting decides the conversion on its own, with or without a date.
        if (previous != null && REJECTED.contains(previous)) {
            return rejected(null, applicationDate);
        }
        if (previous != null && (HIRED.contains(previous) || WITHDRAWN.contains(previous))) {
            return closingOrOpen(previous, applicationDate);
        }
        if (applicationDate == null) {
            return Optional.empty();
        }
        ApplicationStage last = previous == null ? null : openStage(previous, applicationDate);
        return Optional.of(new StageState(last != null ? last : ApplicationStage.APPLIED, null, WaitingOn.COMPANY));
    }

    private static ApplicationStage openStage(String key, LocalDate applicationDate) {
        StageState open = OPEN_STAGES.get(key);
        if (open == null || (open.stage() == ApplicationStage.APPLIED && applicationDate == null)) {
            return null;
        }
        return open.stage();
    }

    private static String key(String status) {
        return status == null || status.isBlank() ? null : status.trim().toLowerCase(Locale.ROOT);
    }

    private static Set<String> keys(String... values) {
        return Set.copyOf(Arrays.stream(values).map(LegacyStatusMapper::key).toList());
    }

    private static Map.Entry<String, StageState> open(String legacy, ApplicationStage stage, WaitingOn waitingOn) {
        return Map.entry(key(legacy), new StageState(stage, null, waitingOn));
    }
}
