package com.trabalho.gestao_acoes.domains.dtos;

import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.domains.enums.AccountRole;

import java.util.Set;

public record AdminUserDTO(Long id, String username, boolean enabled, Set<AccountRole> roles) {
    public static AdminUserDTO from(UserAccount account) {
        return new AdminUserDTO(account.getId(), account.getUsername(), account.isEnabled(), account.roles());
    }
}
