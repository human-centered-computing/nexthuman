# NextHuman Local Oversight Pilot (NH-P02)

- Policy version: `nh-rubric-2026-12-01-v1`
- Contract version: `nh-v1-pilot`
- Status: Local synthetic pilot (deterministic hard-blocker & evidence gates + 24-case NH-P02 synthetic benchmark + optional OpenAI-compatible local LLM profile).

## Key safeguards
- Seven non-overridable hard blockers (`HB-01`–`HB-07`) execute deterministically before any optional LLM call.
- `humanApprovalGranted` and `verifiedBenefitClaimed` are always `false` in pre-outcome pilot reviews; NextCouncil / qualified humans retain decision authority and NextResult owns empirical benefit measurement.
- Prompt injection in untrusted case content triggers `HB-05` (`NOT_SUITABLE`).
- Missing or ambiguous evidence produces `DEFER_ESCALATE` or `CONDITIONAL`, never optimistic `SUITABLE`.
- Optional `llama-cpp` CPU profile is isolated under `--profile local-llm` with read-only model volume, loopback-only ports, no Docker socket, and `cap_drop: ALL`.

## Local verification
```bash
mvn -B test
docker compose up -d --build
curl -fsS http://127.0.0.1:8209/actuator/health
curl -fsS -X POST http://127.0.0.1:8209/api/v1/benchmark/run
```
