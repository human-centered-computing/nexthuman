package org.hcc.nexthuman.security;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hcc.nexthuman.engine.OptionalLocalLlmAdapter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class NextIdAccess {
    static final String VIEW = "nexthuman.view";
    static final String CREATE = "nexthuman.create";
    static final String AUDIENCE = "nexthuman-api";

    @Bean
    SecurityFilterChain oversightSecurity(
            HttpSecurity http, OptionalLocalLlmAdapter llm,
            @Value("${nexthuman.security.nextid-enabled:false}") boolean nextIdEnabled,
            @Value("${nexthuman.security.issuer:}") String issuer,
            @Value("${nexthuman.security.jwk-set-uri:}") String jwkSetUri,
            @Value("${nexthuman.security.institution-id:}") String institution
    ) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        if (!nextIdEnabled) {
            // The existing isolated, synthetic-only pilot is not an identity-aware deployment.
            http.authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        } else {
            if (llm.isConfigured()) {
                throw new IllegalStateException("Model calls are not allowed in the NextID oversight pilot");
            }
            http.authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.GET, "/actuator/health", "/api/v1/status").permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/v1/rubric", "/api/v1/oversight/reports",
                            "/api/v1/oversight/reports/{requestId}").hasAuthority(VIEW)
                    .requestMatchers(HttpMethod.POST, "/api/v1/oversight/evaluate").hasAuthority(CREATE)
                    .anyRequest().denyAll());
            http.oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder(issuer, jwkSetUri, institution))
                    .jwtAuthenticationConverter(NextIdAccess::authentication)));
        }
        return http.build();
    }

    static JwtAuthenticationToken authentication(Jwt jwt) {
        var granted = new ArrayList<SimpleGrantedAuthority>();
        if (jwt.getClaims().get("realm_access") instanceof Map<?, ?> realm
                && realm.get("roles") instanceof List<?> roles) {
            for (String role : List.of(VIEW, CREATE)) {
                if (roles.contains(role)) {
                    granted.add(new SimpleGrantedAuthority(role));
                }
            }
        }
        return new JwtAuthenticationToken(jwt, granted);
    }

    private static JwtDecoder decoder(String issuer, String jwkSetUri, String institution) {
        requireIssuer(issuer);
        if (institution.isBlank()) {
            throw new IllegalStateException("NextHuman requires one configured institution identifier");
        }
        String url = jwkSetUri.isBlank()
                ? issuer.replaceAll("/+$", "") + "/protocol/openid-connect/certs" : jwkSetUri;
        var jwks = URI.create(url);
        if (!("https".equals(jwks.getScheme()) || "http".equals(jwks.getScheme()))
                || jwks.getHost() == null || jwks.getUserInfo() != null
                || jwks.getQuery() != null || jwks.getFragment() != null) {
            throw new IllegalStateException("NextHuman requires an operator-controlled HTTP(S) JWK set URI");
        }
        var decoder = NimbusJwtDecoder.withJwkSetUri(url).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(issuer),
                jwt -> identityScope(jwt, institution)));
        return decoder;
    }

    private static void requireIssuer(String value) {
        var issuer = URI.create(value);
        if (!"https".equals(issuer.getScheme()) || issuer.getHost() == null || issuer.getUserInfo() != null
                || issuer.getQuery() != null || issuer.getFragment() != null) {
            throw new IllegalStateException("NextHuman requires one explicit HTTPS NextID issuer");
        }
    }

    static OAuth2TokenValidatorResult identityScope(Jwt jwt, String institution) {
        if (jwt.getExpiresAt() != null && jwt.getAudience() != null && jwt.getAudience().contains(AUDIENCE)
                && institution.equals(jwt.getClaims().get("institution_id"))
                && jwt.getClaims().get("sub") instanceof String subject && !subject.isBlank()) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "NextHuman identity scope invalid", null));
    }
}
