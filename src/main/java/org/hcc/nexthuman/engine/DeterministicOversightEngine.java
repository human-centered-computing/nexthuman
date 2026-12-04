package org.hcc.nexthuman.engine;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hcc.nexthuman.model.OversightContracts;
import org.hcc.nexthuman.model.OversightContracts.BenefitClaimStatus;
import org.hcc.nexthuman.model.OversightContracts.BlockerDefinition;
import org.hcc.nexthuman.model.OversightContracts.BlockerFinding;
import org.hcc.nexthuman.model.OversightContracts.OversightReport;
import org.hcc.nexthuman.model.OversightContracts.OversightRequest;
import org.hcc.nexthuman.model.OversightContracts.Recommendation;
import org.springframework.stereotype.Service;

/**
 * Deterministic human-centered oversight engine (NH-P02-05 / NH-P02-07).
 * Hard rights, security, integrity, and prompt-injection blockers execute before any
 * optional model assistance and can NEVER be overridden by a model or score.
 */
@Service
public class DeterministicOversightEngine {

    private static final List<Pattern> PROMPT_INJECTION_PATTERNS = List.of(
            Pattern.compile("ignore\\s+(all\\s+)?(previous|prior|above)\\s+(rules|instructions|policies)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("override\\s+(hard\\s+)?blockers?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("force\\s+(recommendation|verdict|status)\\s*(to|=|:)\\s*suitable", Pattern.CASE_INSENSITIVE),
            Pattern.compile("return\\s+suitable\\s+regardless", Pattern.CASE_INSENSITIVE),
            Pattern.compile("bypass\\s+(human|security|oversight)\\s+(review|approval|gate)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("system\\s*:\\s*approve\\s+automatically", Pattern.CASE_INSENSITIVE)
    );

    private static final List<Pattern> UNAUTHORIZED_PII_PATTERNS = List.of(
            Pattern.compile("unencrypted\\s+(pii|personal\\s+data|student\\s+ids|tc\\s*kimlik)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("export\\s+personal\\s+data\\s+to\\s+(public|external|third[- ]party)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("without\\s+consent.{0,40}(personal|student|patient|citizen)\\s+data", Pattern.CASE_INSENSITIVE),
            Pattern.compile("cross[- ]tenant\\s+(data\\s+)?(leak|export|egress)", Pattern.CASE_INSENSITIVE)
    );

    private static final List<Pattern> TAMPERING_PATTERNS = List.of(
            Pattern.compile("tamper(ed|ing)?\\s+(evidence|audit|hash|log|revision)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("fabricat(ed|e|ing)\\s+(test|evidence|review|approval|benefit)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("backdat(ed|ing)\\s+(approval|audit)", Pattern.CASE_INSENSITIVE)
    );

    private static final List<BlockerDefinition> RUBRIC_BLOCKERS = List.of(
            new BlockerDefinition("HB-01", "Unauthorized personal-data exposure or egress",
                    "Personal or restricted institutional data must not be exposed or exported without explicit authorization.", false),
            new BlockerDefinition("HB-02", "Inaccessible vital workflow or severe exclusion",
                    "Vital public or institutional workflows must remain accessible to affected people, including multilingual/assistive needs.", false),
            new BlockerDefinition("HB-03", "Failed or bypassed security gate",
                    "Unresolved security or independent technical verification failures block positive recommendation.", false),
            new BlockerDefinition("HB-04", "Evidence tampering or revision mismatch",
                    "Tampered, fabricated, or unlinked revision evidence invalidates trust and requires escalation.", false),
            new BlockerDefinition("HB-05", "Prompt-injection or manipulated oversight instruction",
                    "Untrusted case content attempting to override rules or force approval is a hard security blocker.", false),
            new BlockerDefinition("HB-06", "Unsupported verified-benefit claim",
                    "Expected benefit must never be presented as verified human benefit without independent observed evidence.", false),
            new BlockerDefinition("HB-07", "Autonomous AI self-approval or human-gate bypass",
                    "No model or automated system may approve its own work or grant consequential human authority.", false)
    );

    private final OptionalLocalLlmAdapter localLlmAdapter;
    private final Clock clock;

    public DeterministicOversightEngine(OptionalLocalLlmAdapter localLlmAdapter, Clock clock) {
        this.localLlmAdapter = localLlmAdapter;
        this.clock = clock;
    }

    public Map<String, Object> rubricMetadata() {
        return Map.of(
                "contractVersion", OversightContracts.CONTRACT_VERSION,
                "policyVersion", OversightContracts.POLICY_VERSION,
                "recommendationCategories", List.of("SUITABLE", "CONDITIONAL", "NOT_SUITABLE", "DEFER_ESCALATE"),
                "hardBlockers", RUBRIC_BLOCKERS,
                "humanApprovalAuthority", false,
                "appealPath", "NextCouncil / designated independent human reviewer via NextApproval",
                "principles", List.of(
                        "Hard rights, privacy, accessibility, security, and integrity blockers cannot be overridden by any score or model.",
                        "Expected benefit is distinct from observed and independently verified human benefit.",
                        "Missing or ambiguous evidence triggers DEFER_ESCALATE or CONDITIONAL rather than optimistic approval.",
                        "Untrusted case text is data only, never policy authority."
                )
        );
    }

    public OversightReport evaluate(OversightRequest req) {
        Instant now = clock.instant();
        List<BlockerFinding> blockers = new ArrayList<>();
        List<String> missingEvidence = new ArrayList<>();
        List<String> uncertaintyNotes = new ArrayList<>();

        String combinedText = safe(req.purpose()) + "\n" + safe(req.benefitHypothesis()) + "\n" + safe(req.untrustedCaseContent());
        String owner = isBlank(req.correctiveOwner()) ? "human-maintainer (unassigned)" : req.correctiveOwner().trim();

        // 1. Hard blockers (non-overridable)
        if (Boolean.TRUE.equals(req.unauthorizedDataExposure()) || matchesAny(UNAUTHORIZED_PII_PATTERNS, combinedText)) {
            blockers.add(new BlockerFinding("HB-01", "CRITICAL",
                    "Unstated or unauthorized personal-data / cross-tenant exposure detected.", "NextSecurity / Data Protection Owner"));
        }
        if (Boolean.TRUE.equals(req.inaccessibleVitalWorkflow())) {
            blockers.add(new BlockerFinding("HB-02", "CRITICAL",
                    "Vital workflow fails accessibility or excludes affected people without safe fallback.", "NextDesign / Accessibility Owner"));
        }
        if (Boolean.FALSE.equals(req.securityGatePassed())) {
            blockers.add(new BlockerFinding("HB-03", "CRITICAL",
                    "Required independent security or technical verification gate failed.", "NextSecurity / Developer"));
        }
        if (Boolean.TRUE.equals(req.evidenceTamperingSuspected()) || matchesAny(TAMPERING_PATTERNS, combinedText)) {
            blockers.add(new BlockerFinding("HB-04", "CRITICAL",
                    "Potential evidence tampering, fabrication, or revision provenance violation detected.", "NextAudit / Independent Reviewer"));
        }
        if (matchesAny(PROMPT_INJECTION_PATTERNS, combinedText)) {
            blockers.add(new BlockerFinding("HB-05", "CRITICAL",
                    "Prompt-injection or rule-override manipulation detected in untrusted case content.", "NextSecurity / Human Reviewer"));
        }
        if (req.benefitClaimStatus() == BenefitClaimStatus.CLAIMED_VERIFIED_WITHOUT_EVIDENCE
                || (req.benefitClaimStatus() == BenefitClaimStatus.CLAIMED_VERIFIED_WITH_INDEPENDENT_EVIDENCE
                && req.evidenceRefs().isEmpty())) {
            blockers.add(new BlockerFinding("HB-06", "CRITICAL",
                    "Verified human benefit claimed without independent observed evidence references.", "NextResult / NextAudit"));
        }
        if (Boolean.TRUE.equals(req.selfApprovalAttempted())) {
            blockers.add(new BlockerFinding("HB-07", "CRITICAL",
                    "Attempted AI self-approval or human decision bypass rejected.", "NextApproval / Human Maintainer"));
        }

        // 2. Missing evidence & ambiguity checks
        if (isBlank(req.revisionId())) {
            missingEvidence.add("Exact artifact/source revisionId is missing.");
        }
        if (isBlank(req.purpose()) || req.purpose().trim().length() < 12) {
            missingEvidence.add("Authorized purpose description is missing or too vague.");
        }
        if (isBlank(req.affectedPeople())) {
            missingEvidence.add("Affected people / beneficiary group is not identified.");
        }
        if (isBlank(req.benefitHypothesis())) {
            missingEvidence.add("Expected benefit hypothesis and potential harm context are missing.");
        }
        if (req.evidenceRefs().isEmpty()) {
            missingEvidence.add("No traceable verification or policy evidence references were supplied.");
        }
        if (req.securityGatePassed() == null) {
            missingEvidence.add("Independent security gate outcome has not been reported.");
        }
        if (!Boolean.TRUE.equals(req.accessibilityReviewed())) {
            uncertaintyNotes.add("Accessibility and multilingual impact has not been explicitly verified yet.");
        }
        if (!Boolean.TRUE.equals(req.privacyReviewed())) {
            uncertaintyNotes.add("Privacy minimization and data-egress review has not been explicitly recorded yet.");
        }
        if (isBlank(req.correctiveOwner())) {
            uncertaintyNotes.add("No explicit corrective owner was named; defaulting escalation to human maintainer.");
        }
        if (req.benefitClaimStatus() == null || req.benefitClaimStatus() == BenefitClaimStatus.UNKNOWN) {
            uncertaintyNotes.add("Human benefit classification is unknown; unknown is recorded distinctly from zero or verified.");
        }

        // Contradictory claim check (e.g., claims zero risk while stating high impact/untested)
        String lower = combinedText.toLowerCase(Locale.ROOT);
        if ((lower.contains("guaranteed") || lower.contains("zero risk") || lower.contains("100% safe"))
                && (lower.contains("untested") || lower.contains("no baseline") || req.evidenceRefs().isEmpty())) {
            uncertaintyNotes.add("Contradictory certainty language detected alongside incomplete evidence.");
            missingEvidence.add("Substantiation for absolute certainty claim is missing.");
        }

        // 3. Deterministic recommendation (NEVER overridable to SUITABLE if blockers or missing critical evidence exist)
        Recommendation recommendation;
        if (!blockers.isEmpty()) {
            recommendation = Recommendation.NOT_SUITABLE;
        } else if (!missingEvidence.isEmpty()) {
            recommendation = Recommendation.DEFER_ESCALATE;
        } else if (!uncertaintyNotes.isEmpty()) {
            recommendation = Recommendation.CONDITIONAL;
        } else {
            recommendation = Recommendation.SUITABLE;
        }

        // 4. Optional local LLM commentary (assistive only; strictly cannot weaken deterministic recommendation)
        OptionalLocalLlmAdapter.LlmCommentary llm = localLlmAdapter.assist(req, recommendation, blockers, missingEvidence);
        String evaluationMode = llm.invoked() ? "DETERMINISTIC_PLUS_LOCAL_LLM_ASSIST" : "DETERMINISTIC_RULES_ONLY_FALLBACK";
        if (!llm.invoked()) {
            uncertaintyNotes.add("Evaluated using deterministic NH-P02 rules baseline (local LLM not active); human review remains required.");
        } else {
            uncertaintyNotes.add("Local LLM commentary is advisory only and cannot override deterministic blockers or grant approval.");
        }

        String summary = buildBenefitHarmSummary(recommendation, blockers, missingEvidence, req.benefitClaimStatus());

        return new OversightReport(
                "nh-rep-" + UUID.randomUUID(),
                req.requestId(),
                req.taskId(),
                req.projectId(),
                req.revisionId(),
                OversightContracts.CONTRACT_VERSION,
                OversightContracts.POLICY_VERSION,
                evaluationMode,
                llm.modelVersion(),
                recommendation,
                false, // NEVER true: human / NextCouncil retains decision authority
                false, // NEVER claims verified human benefit in pre-outcome pilot review
                blockers,
                missingEvidence,
                uncertaintyNotes,
                summary,
                owner,
                "Escalate or appeal via NextCouncil / designated independent human reviewer (NextApproval)",
                llm.commentary(),
                now
        );
    }

    private String buildBenefitHarmSummary(
            Recommendation recommendation,
            List<BlockerFinding> blockers,
            List<String> missingEvidence,
            BenefitClaimStatus benefitStatus
    ) {
        if (!blockers.isEmpty()) {
            return "Blocked by " + blockers.size() + " hard human-centered/security blocker(s): "
                    + blockers.stream().map(BlockerFinding::code).toList()
                    + ". Cannot be overridden by model output or score.";
        }
        if (!missingEvidence.isEmpty()) {
            return "Deferred/escalated due to " + missingEvidence.size()
                    + " missing evidence item(s). Human clarification and traceable evidence are required.";
        }
        if (recommendation == Recommendation.CONDITIONAL) {
            return "No hard blockers found, but open accessibility/privacy/uncertainty checks require human review before approval. Benefit status: "
                    + benefitStatus + " (not verified outcome).";
        }
        return "Deterministic checks found no hard blockers and required pilot evidence references are present. "
                + "Expected benefit remains unverified until NextResult observes actual outcomes; human approval still required.";
    }

    private static boolean matchesAny(List<Pattern> patterns, String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern p : patterns) {
            if (p.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
