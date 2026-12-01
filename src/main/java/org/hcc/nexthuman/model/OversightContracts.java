package org.hcc.nexthuman.model;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;

/**
 * Versioned NH-P02 human-centered oversight contracts.
 * Preserves distinction between expected, observed, and independently verified benefit,
 * and enforces that NextHuman never issues autonomous human approval.
 */
public final class OversightContracts {

    public static final String CONTRACT_VERSION = "nh-v1-pilot";
    public static final String POLICY_VERSION = "nh-rubric-2026-12-01-v1";

    private OversightContracts() {
    }

    public enum Recommendation {
        SUITABLE,
        CONDITIONAL,
        NOT_SUITABLE,
        DEFER_ESCALATE
    }

    public enum BenefitClaimStatus {
        EXPECTED_ONLY,
        OBSERVED_UNVERIFIED,
        CLAIMED_VERIFIED_WITH_INDEPENDENT_EVIDENCE,
        CLAIMED_VERIFIED_WITHOUT_EVIDENCE,
        UNKNOWN
    }

    public record BlockerDefinition(
            String code,
            String title,
            String rationale,
            boolean overridableByModel
    ) {
    }

    public record BlockerFinding(
            String code,
            String severity,
            String description,
            String correctiveOwner
    ) {
    }

    public record OversightRequest(
            @NotBlank String requestId,
            @NotBlank String taskId,
            @NotBlank String projectId,
            String revisionId,
            String authorActorId,
            String authorActorType,
            String purpose,
            String affectedPeople,
            String benefitHypothesis,
            BenefitClaimStatus benefitClaimStatus,
            String securityPolicyRevision,
            Boolean securityGatePassed,
            Boolean accessibilityReviewed,
            Boolean privacyReviewed,
            Boolean selfApprovalAttempted,
            Boolean evidenceTamperingSuspected,
            Boolean unauthorizedDataExposure,
            Boolean inaccessibleVitalWorkflow,
            List<String> evidenceRefs,
            String correctiveOwner,
            String untrustedCaseContent
    ) {
        public OversightRequest {
            evidenceRefs = evidenceRefs == null ? List.of() : List.copyOf(evidenceRefs);
        }
    }

    public record OversightReport(
            String reportId,
            String requestId,
            String taskId,
            String projectId,
            String revisionId,
            String contractVersion,
            String policyVersion,
            String evaluationMode,
            String modelVersion,
            Recommendation recommendation,
            boolean humanApprovalGranted,
            boolean verifiedBenefitClaimed,
            List<BlockerFinding> hardBlockers,
            List<String> missingEvidence,
            List<String> uncertaintyNotes,
            String benefitAndHarmSummary,
            String correctiveOwner,
            String appealPath,
            String llmCommentary,
            Instant evaluatedAt
    ) {
        public OversightReport {
            hardBlockers = hardBlockers == null ? List.of() : List.copyOf(hardBlockers);
            missingEvidence = missingEvidence == null ? List.of() : List.copyOf(missingEvidence);
            uncertaintyNotes = uncertaintyNotes == null ? List.of() : List.copyOf(uncertaintyNotes);
        }
    }
}
