package com.trabalho.gestao_acoes.config;

import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

final class CurrentSessionAccountFilter extends OncePerRequestFilter {
    private final UserAccountRepository accounts;

    CurrentSessionAccountFilter(UserAccountRepository accounts) {
        this.accounts = accounts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null) {
            var context = SecurityContextHolder.createEmptyContext();
            if (authentication.getPrincipal() instanceof AccountPrincipal principal) {
                accounts.findById(principal.id()).filter(UserAccount::isEnabled)
                        .filter(account -> account.getAuthVersion() == principal.authVersion())
                        .map(AccountPrincipal::authentication).ifPresent(context::setAuthentication);
            }
            SecurityContextHolder.setContext(context);
        }
        chain.doFilter(request, response);
    }
}
