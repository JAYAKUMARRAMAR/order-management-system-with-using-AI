package com.jayakumar.ai_assistant_service.service;

import java.math.BigDecimal;

import com.jayakumar.ai_assistant_service.exception.CustomerIdentityException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

@Service
public class CustomerIdentityService {

    public long getAuthenticatedCustomerId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)
                || !authentication.isAuthenticated()) {
            throw new IllegalStateException("An authenticated JWT principal is required");
        }

        Object claim = jwtAuthentication.getToken().getClaims().get("customerId");
        if (!(claim instanceof Number)) {
            throw new CustomerIdentityException(
                    "The customerId claim must be a positive integer");
        }

        try {
            long customerId = new BigDecimal(claim.toString()).longValueExact();
            if (customerId > 0) {
                return customerId;
            }
        } catch (NumberFormatException | ArithmeticException exception) {
            throw new CustomerIdentityException(
                    "The customerId claim must be a positive integer",
                    exception);
        }

        throw new CustomerIdentityException("The customerId claim must be a positive integer");
    }
}
