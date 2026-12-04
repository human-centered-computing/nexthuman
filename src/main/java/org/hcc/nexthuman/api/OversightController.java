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
import org.springframework.http.HttpStatus;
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
    private final Map<String, OversightReport> recentReports = new ConcurrentHashMap<>();

    public OversightController(
            DeterministicOversightEngine engine,
            OptionalLocalLlmAdapter localLlmAdapter,
            SyntheticBenchmarkSuite benchmarkSuite
    ) {
        this.engine = engine;
        this.localLlmAdapter = localLlmAdapter;
        this.benchmarkSuite = benchmarkSuite;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("module", "nexthuman");
        body.put("status", "AVAILABLE_LOCAL_PILOT");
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
    public OversightReport evaluate(@Valid @RequestBody OversightRequest request) {
        OversightReport report = engine.evaluate(request);
        recentReports.put(report.requestId(), report);
        return report;
    }

    @GetMapping("/oversight/reports")
    public Collection<OversightReport> listReports() {
        return recentReports.values();
    }

    @GetMapping("/oversight/reports/{requestId}")
    public OversightReport getReport(@PathVariable String requestId) {
        OversightReport report = recentReports.get(requestId);
        if (report == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Oversight report not found: " + requestId);
        }
        return report;
    }

    @PostMapping("/benchmark/run")
    public BenchmarkResult runBenchmark() {
        return benchmarkSuite.run();
    }
}
