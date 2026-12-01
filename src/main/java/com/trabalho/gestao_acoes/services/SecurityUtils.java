package com.trabalho.gestao_acoes.services;

import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.config.AccountPrincipal;
import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import com.trabalho.gestao_acoes.services.exceptions.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class SecurityUtils {
    private final UserAccountRepository userRepository;

    public SecurityUtils(UserAccountRepository userRepository) {
        this.userRepository = userRepository;
    }

    public UserAccount currentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AccountPrincipal account)) {
            throw authenticationRequired();
        }
        return userRepository.findById(account.id()).filter(UserAccount::isEnabled)
                .filter(user -> user.getAuthVersion() == account.authVersion())
                .orElseThrow(SecurityUtils::authenticationRequired);
    }

    private static ApiException authenticationRequired() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Autenticação necessária.");
    }
    
    public Long currentOwnerId() {
        return currentUser().getId();
    }
}
