package com.jayakumar.ai_assistant_service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class CustomerIdentityServiceTest {

    private final CustomerIdentityService customerIdentityService =
            new CustomerIdentityService();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void extractsPositiveCustomerIdClaimFromAuthenticatedJwt() {
        setAuthenticatedJwt(Map.of("sub", "account-name", "customerId", 42L));

        assertEquals(42L, customerIdentityService.getAuthenticatedCustomerId());
    }

    @Test
    void neverUsesJwtSubjectWhenCustomerIdIsMissing() {
        setAuthenticatedJwt(Map.of("sub", "42"));

        assertThrows(
                IllegalArgumentException.class,
                customerIdentityService::getAuthenticatedCustomerId);
    }

    @Test
    void rejectsMissingOrNonJwtAuthentication() {
        assertThrows(
                IllegalStateException.class,
                customerIdentityService::getAuthenticatedCustomerId);

        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        "account-name",
                        "credentials",
                        java.util.List.of()));
        assertThrows(
                IllegalStateException.class,
                customerIdentityService::getAuthenticatedCustomerId);
    }

    @Test
    void acceptsNumericIntegralClaimRepresentations() {
        setAuthenticatedJwt(Map.of("customerId", Integer.valueOf(7)));
        assertEquals(7L, customerIdentityService.getAuthenticatedCustomerId());

        setAuthenticatedJwt(Map.of("customerId", new BigDecimal("9007199254740991")));
        assertEquals(9007199254740991L, customerIdentityService.getAuthenticatedCustomerId());
    }

    @Test
    void rejectsMissingNonNumericAndNonPositiveCustomerIds() {
        assertInvalidCustomerId(Map.of("sub", "account-name"));
        assertInvalidCustomerId(Map.of("customerId", "42"));
        assertInvalidCustomerId(Map.of("customerId", 0));
        assertInvalidCustomerId(Map.of("customerId", -1));
    }

    @Test
    void rejectsFractionalAndOutOfRangeCustomerIds() {
        assertInvalidCustomerId(Map.of("customerId", new BigDecimal("1.5")));
        assertInvalidCustomerId(Map.of("customerId", new BigDecimal("9223372036854775808")));
    }

    private static void assertInvalidCustomerId(Map<String, Object> claims) {
        setAuthenticatedJwt(claims);
        assertThrows(
                IllegalArgumentException.class,
                new CustomerIdentityService()::getAuthenticatedCustomerId);
    }

    private static void setAuthenticatedJwt(Map<String, Object> claims) {
        Map<String, Object> completeClaims = new HashMap<>();
        completeClaims.put("sub", "account-name");
        completeClaims.putAll(claims);
        Jwt jwt = Jwt.withTokenValue("test-token")
                .header("alg", "HS256")
                .claims(jwtClaims -> jwtClaims.putAll(completeClaims))
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
    }
}
