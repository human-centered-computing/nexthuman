package org.hcc.nexthuman;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1",
        "nexthuman.security.nextid-enabled=true",
        "nexthuman.security.issuer=https://id.example.invalid/realms/fresh-fixture",
        "nexthuman.security.institution-id=fixture-institution",
        "nexthuman.security.report-limit=2",
        "nexthuman.llm.url="
})
@AutoConfigureMockMvc
class NextIdScopedOversightTests {
    private static final String ISSUER = "https://id.example.invalid/realms/fresh-fixture";
    private static final String ORG = "fixture-institution";
    private static final RSAKey KEY;
    private static final HttpServer JWKS;

    static {
        try {
            KEY = new RSAKeyGenerator(2048).keyID("ephemeral-test-key").generate();
            JWKS = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            JWKS.createContext("/keys", exchange -> {
                byte[] bytes = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
                try (exchange) {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            });
            JWKS.start();
        } catch (JOSEException | IOException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("nexthuman.security.jwk-set-uri", () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void stopJwks() {
        JWKS.stop(0);
    }

    @Autowired
    MockMvc http;

    @org.springframework.boot.test.web.server.LocalServerPort
    int port;

    private java.net.http.HttpResponse<String> exchange(String path, String token, String body) throws Exception {
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", "application/json");
        if (token != null) request.header("Authorization", token);
        if (body != null) request.header("Content-Type", "application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString(body));
        return java.net.http.HttpClient.newHttpClient().send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    private String bearer(String issuer, String actor, String institution, List<String> audiences,
                          Instant expiration, String... roles) throws Exception {
        var builder = new JWTClaimsSet.Builder()
                .issuer(issuer).issueTime(Date.from(Instant.now().minusSeconds(1200)))
                .claim("institution_id", institution).claim("realm_access", Map.of("roles", List.of(roles)));
        if (expiration != null) {
            builder.expirationTime(Date.from(expiration));
        }
        if (actor != null) {
            builder.subject(actor);
        }
        if (audiences != null) {
            builder.audience(audiences);
        }
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(), builder.build());
        token.sign(new RSASSASigner(KEY));
        return "Bearer " + token.serialize();
    }

    private String bearerFor(String subject, String... roles) throws Exception {
        return bearer(ISSUER, subject, ORG, List.of("nexthuman-api"), Instant.now().plusSeconds(120), roles);
    }

    private ResultActions submit(String bearer, String request, String task) throws Exception {
        return http.perform(post("/api/v1/oversight/evaluate")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"requestId":"%s","taskId":"%s","projectId":"fixture-project",
                        "authorActorId":"client-supplied-fixture-author"}
                        """.formatted(request, task)));
    }

    @Test
    void signedIdentityOwnershipSeparatesEqualIdsAndReportBoundDoesNotEvict() throws Exception {
        String a = bearerFor("fixture-a", "nexthuman.view", "nexthuman.create");
        String b = bearerFor("fixture-b", "nexthuman.view", "nexthuman.create");
        String request = "fixture-shared-id";
        String route = "/api/v1/oversight/evaluate";
        String body = "{\"requestId\":\"fixture-shared-id\",\"taskId\":\"first-task\",\"projectId\":\"fixture-project\"}";
        org.junit.jupiter.api.Assertions.assertEquals(200, exchange(route, a, body).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(404, exchange("/api/v1/oversight/reports/" + request, b, null).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(200, exchange(route, b, body.replace("first-task", "other-task")).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(409, exchange(route, a, body).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(503, exchange(route, a, body.replace(request, "fixture-new-id")).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(404, exchange("/api/v1/oversight/reports/fixture-new-id", a, null).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(401, exchange("/error", null, null).statusCode());
        org.junit.jupiter.api.Assertions.assertEquals(403, exchange("/error", a, null).statusCode());
        http.perform(get("/api/v1/oversight/reports").header(HttpHeaders.AUTHORIZATION, a))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].taskId").value("first-task"));
        http.perform(get("/api/v1/oversight/reports/" + request).header(HttpHeaders.AUTHORIZATION, b))
                .andExpect(status().isOk()).andExpect(jsonPath("$.taskId").value("other-task"));
    }

    @Test
    void missingWrongScopeAndMissingOperationsRemainDenied() throws Exception {
        String reports = "/api/v1/oversight/reports";
        http.perform(get(reports)).andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/status")).andExpect(status().isOk())
                .andExpect(jsonPath("$.productionDeploymentAuthorized").value(false));
        Instant fresh = Instant.now().plusSeconds(120);
        String role = "nexthuman.view";
        String[] denied = {
                bearer(ISSUER, "fixture", ORG, null, fresh, role),
                bearer(ISSUER, "fixture", ORG, List.of("nextid-account"), fresh, role),
                bearer(ISSUER, "fixture", ORG, List.of("nexthuman-api"), null, role),
                bearer(ISSUER, "fixture", "different-institution", List.of("nexthuman-api"), fresh, role),
                bearer(ISSUER, null, ORG, List.of("nexthuman-api"), fresh, role),
                bearer("https://id.example.invalid/realms/other", "fixture", ORG, List.of("nexthuman-api"), fresh, role),
                bearer(ISSUER, "fixture", ORG, List.of("nexthuman-api"), Instant.now().minusSeconds(180), role)
        };
        for (String token : denied) {
            http.perform(get(reports).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isUnauthorized());
        }
        http.perform(get(reports).header(HttpHeaders.AUTHORIZATION, bearerFor("fixture-create", "nexthuman.create")))
                .andExpect(status().isForbidden());
        submit(bearerFor("fixture-view", role), "not-allowed", "task").andExpect(status().isForbidden());
        http.perform(post("/api/v1/benchmark/run").header(HttpHeaders.AUTHORIZATION,
                        bearerFor("fixture-full", role, "nexthuman.create")))
                .andExpect(status().isForbidden());
    }
}
