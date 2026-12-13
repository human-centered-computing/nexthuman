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

## Opt-in NextID authorization (review and synthetic acceptance only)

The default is the existing standalone **synthetic-only** pilot. The bare
application defaults to a loopback bind; it does not enforce that bind. The
standalone Compose binds all interfaces inside its container and publishes the
port only on host loopback: peers on its container network can still reach the
API. Run it only on an isolated synthetic-lab network. Do not attach that
network to NextLife, route the pilot through a gateway, or submit actual records. To test the
separate NextID mode, set `NEXTHUMAN_NEXTID_ENABLED=true` and provide one
explicit HTTPS `NEXTHUMAN_NEXTID_ISSUER` and one
`NEXTHUMAN_INSTITUTION_ID`. The optional
`NEXTHUMAN_NEXTID_JWK_SET_URI` is an operator-controlled internal key endpoint.
Tokens need the exact `nexthuman-api` audience, an expiry,
an exact signed `institution_id`, a nonempty subject and the signed realm role for the operation.

`nexthuman.create` submits a deterministic report; `nexthuman.view` reads
only reports owned by that token's institution and subject. Keep these as
separate grants. Body author information and caller-supplied request IDs never
determine ownership; a duplicate ID cannot overwrite a report. A different
owner may use the same request ID without being able to find the first report.
The signed pilot retains at most 256 reports in memory by default
(`NEXTHUMAN_REPORT_LIMIT`, 1–512); when full it rejects new reports with
HTTP 503 without evicting another owner's report. Duplicate IDs in the same
scope still return 409. State is lost at restart and is neither a NextCouncil
case registry nor an approval/benefit ledger. Supplied task, project and evidence references
are not proof of permission to access those external records. No administrator or reviewer
bypass is introduced. In this mode the synthetic benchmark endpoint is disabled
and the service refuses to start if an optional model endpoint is configured.

This code does not install an audience mapper, grant roles, configure ingress,
authorize real data use, or verify a NextCouncil handoff. Verify those separately
before any NextLife attachment.
