package com.jobtracker.service.status;

import com.jobtracker.entity.enums.ApplicationOutcome;
import com.jobtracker.entity.enums.ApplicationStage;
import com.jobtracker.entity.enums.WaitingOn;

import java.util.Locale;
import java.util.Map;

/** PT-BR labels and entry criteria for the stage model; the frontend and MCP read them from the catalog endpoint. */
public final class StageLabels {

    public static final Map<ApplicationStage, String> STAGES = Map.of(
            ApplicationStage.DRAFT, "Rascunho",
            ApplicationStage.APPLIED, "Candidatura enviada",
            ApplicationStage.RECRUITER_SCREEN, "Triagem com RH",
            ApplicationStage.HIRING_MANAGER, "Etapa com gestor",
            ApplicationStage.ASSESSMENT, "Teste técnico",
            ApplicationStage.INTERVIEW, "Entrevistas",
            ApplicationStage.OFFER, "Proposta");

    public static final Map<ApplicationOutcome, String> OUTCOMES = Map.of(
            ApplicationOutcome.HIRED, "Contratado",
            ApplicationOutcome.REJECTED, "Rejeitada",
            ApplicationOutcome.ROLE_CANCELLED, "Vaga cancelada",
            ApplicationOutcome.WITHDREW, "Desisti");

    public static final Map<WaitingOn, String> WAITING_ON = Map.of(
            WaitingOn.COMPANY, "Empresa",
            WaitingOn.CANDIDATE, "Eu");

    public static final Map<ApplicationStage, String> STAGE_CRITERIA = Map.of(
            ApplicationStage.DRAFT, "Not sent yet.",
            ApplicationStage.APPLIED, "Application sent, manually or automatically. Implies no recruiter contact; automatic acknowledgements do not move it.",
            ApplicationStage.RECRUITER_SCREEN, "A human recruiter replied, asked questions or held a screening call.",
            ApplicationStage.HIRING_MANAGER, "Invited to or talked with the hiring manager.",
            ApplicationStage.ASSESSMENT, "Technical test or case received.",
            ApplicationStage.INTERVIEW, "Interview round; each interview is counted separately in interviewCount.",
            ApplicationStage.OFFER, "Formal offer received or being negotiated. Not an acceptance.");

    public static final Map<ApplicationOutcome, String> OUTCOME_CRITERIA = Map.of(
            ApplicationOutcome.HIRED, "Offer accepted and hiring confirmed. Requires stage OFFER.",
            ApplicationOutcome.REJECTED, "The company explicitly rejected the candidate.",
            ApplicationOutcome.ROLE_CANCELLED, "The company cancelled or froze the role. Not a personal rejection.",
            ApplicationOutcome.WITHDREW, "The candidate stopped: missed the deadline, declined the offer or lost interest.");

    private StageLabels() {}

    /** Label for a stage/outcome key in any case; unknown values (legacy text) are returned unchanged. */
    public static String label(String key) {
        if (key == null) return null;
        String upper = key.trim().toUpperCase(Locale.ROOT);
        for (ApplicationOutcome outcome : ApplicationOutcome.values()) {
            if (outcome.name().equals(upper)) return OUTCOMES.get(outcome);
        }
        for (ApplicationStage stage : ApplicationStage.values()) {
            if (stage.name().equals(upper)) return STAGES.get(stage);
        }
        if (upper.equals("GHOSTING")) return "Ghosting";
        return key;
    }
}
