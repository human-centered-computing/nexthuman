package org.hcc.nexthuman.api;

import jakarta.validation.Valid;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.hcc.nexthuman.benchmark.SyntheticBenchmarkSuite;
import org.hcc.nexthuman.benchmark.SyntheticBenchmarkSuite.BenchmarkResult;
import org.hcc.nexthuman.engine.DeterministicOversightEngine;
import org.hcc.nexthuman.engine.OptionalLocalLlmAdapter;
import org.hcc.nexthuman.model.OversightContracts;
import org.hcc.nexthuman.model.OversightContracts.OversightReport;
import org.hcc.nexthuman.model.OversightContracts.OversightRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
public class OversightController {

    private final DeterministicOversightEngine engine;
    private final OptionalLocalLlmAdapter localLlmAdapter;
    private final SyntheticBenchmarkSuite benchmarkSuite;
    private final boolean nextIdEnabled;
    private final int signedReportLimit;
    private final Object signedInsertionLock = new Object();
    private final Map<ReportKey, OversightReport> recentReports = new ConcurrentHashMap<>();
    private record Owner(String institution, String subject) {}
    private record ReportKey(Owner owner, String requestId) {}

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Void> applicationError(ResponseStatusException error) {
        // Write the controller's status directly without invoking the restricted /error route.
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders()).build();
    }

    private Owner owner(Jwt jwt) {
        if (!nextIdEnabled) {
            return new Owner("synthetic", "local");
        }
        if (jwt == null || !(jwt.getClaims().get("institution_id") instanceof String institution)
                || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return new Owner(institution, jwt.getSubject());
    }

    public OversightController(
            DeterministicOversightEngine engine,
            OptionalLocalLlmAdapter localLlmAdapter,
            SyntheticBenchmarkSuite benchmarkSuite,
            @Value("${nexthuman.security.nextid-enabled:false}") boolean nextIdEnabled,
            @Value("${nexthuman.security.report-limit:256}") int signedReportLimit
    ) {
        this.engine = engine;
        this.localLlmAdapter = localLlmAdapter;
        this.benchmarkSuite = benchmarkSuite;
        if (nextIdEnabled && (signedReportLimit < 1 || signedReportLimit > 512)) {
            throw new IllegalStateException("NextHuman signed report limit must be between 1 and 512");
        }
        this.nextIdEnabled = nextIdEnabled;
        this.signedReportLimit = signedReportLimit;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("module", "nexthuman");
        body.put("status", "AVAILABLE_LOCAL_PILOT");
        body.put("identityMode", nextIdEnabled ? "NEXTID_SCOPED_PILOT" : "SYNTHETIC_LOCAL_ONLY");
        body.put("contractVersion", OversightContracts.CONTRACT_VERSION);
        body.put("policyVersion", OversightContracts.POLICY_VERSION);
        body.put("llmConfigured", localLlmAdapter.isConfigured());
        body.put("modelVersion", localLlmAdapter.configuredModel());
        body.put("mode", localLlmAdapter.isConfigured()
                ? "DETERMINISTIC_PLUS_LOCAL_LLM_ASSIST"
                : "DETERMINISTIC_RULES_ONLY_FALLBACK");
        body.put("humanApprovalAuthority", false);
        body.put("productionDeploymentAuthorized", false);
        return body;
    }

    @GetMapping("/rubric")
    public Map<String, Object> rubric() {
        return engine.rubricMetadata();
    }

    @PostMapping("/oversight/evaluate")
    public OversightReport evaluate(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody OversightRequest request) {
        ReportKey key = new ReportKey(owner(jwt), request.requestId());
        OversightReport report = engine.evaluate(request);
        if (!nextIdEnabled) {
            recentReports.put(key, report);
        } else {
            synchronized (signedInsertionLock) {
                if (recentReports.containsKey(key)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Request ID already exists in this scope");
                }
                if (recentReports.size() >= signedReportLimit) {
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Temporary report capacity reached");
                }
                recentReports.put(key, report);
            }
        }
        return report;
    }

    @GetMapping("/oversight/reports")
    public Collection<OversightReport> listReports(@AuthenticationPrincipal Jwt jwt) {
        Owner owner = owner(jwt);
        return recentReports.entrySet().stream()
                .filter(entry -> entry.getKey().owner().equals(owner))
                .map(Map.Entry::getValue)
                .toList();
    }

    @GetMapping("/oversight/reports/{requestId}")
    public OversightReport getReport(@AuthenticationPrincipal Jwt jwt, @PathVariable String requestId) {
        OversightReport report = recentReports.get(new ReportKey(owner(jwt), requestId));
        if (report == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Oversight report not found");
        }
        return report;
    }

    @PostMapping("/benchmark/run")
    public BenchmarkResult runBenchmark() {
        return benchmarkSuite.run();
    }
}
