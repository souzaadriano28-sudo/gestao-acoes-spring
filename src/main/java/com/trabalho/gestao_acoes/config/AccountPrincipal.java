package com.trabalho.gestao_acoes.config;

import com.trabalho.gestao_acoes.domains.UserAccount;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticatedPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.Serializable;

public record AccountPrincipal(Long id, String username, long authVersion) implements AuthenticatedPrincipal, Serializable {
    @Override
    public String getName() {
        return id.toString();
    }

    public static UsernamePasswordAuthenticationToken authentication(UserAccount account) {
        var principal = new AccountPrincipal(account.getId(), account.getUsername(), account.getAuthVersion());
        var authorities = account.roles().stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList();
        return UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
    }
}
