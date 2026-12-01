package com.trabalho.gestao_acoes.services;

import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.domains.dtos.AdminUserDTO;
import com.trabalho.gestao_acoes.domains.enums.AccountRole;
import com.trabalho.gestao_acoes.repositories.AccountAdministrationGuard;
import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import com.trabalho.gestao_acoes.services.exceptions.ConflictException;
import com.trabalho.gestao_acoes.services.exceptions.NotFoundException;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Set;

@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminUserService {
    private final UserAccountRepository accounts;
    private final AccountAdministrationGuard guard;
    private final SecurityUtils security;
    private final Clock clock;

    public AdminUserService(UserAccountRepository accounts, AccountAdministrationGuard guard, SecurityUtils security, Clock clock) {
        this.accounts = accounts;
        this.guard = guard;
        this.security = security;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<AdminUserDTO> list() {
        return accounts.findAll(Sort.by("id")).stream().map(AdminUserDTO::from).toList();
    }

    @Transactional(readOnly = true)
    public AdminUserDTO get(Long id) {
        return accounts.findById(id).map(AdminUserDTO::from).orElseThrow(AdminUserService::notFound);
    }

    @Transactional
    public AdminUserDTO setEnabled(Long id, boolean enabled) {
        UserAccount account = lockForChange(id);
        return changeAccess(account, enabled, account.roles());
    }

    @Transactional
    public AdminUserDTO setRoles(Long id, Set<AccountRole> roles) {
        UserAccount account = lockForChange(id);
        return changeAccess(account, account.isEnabled(), roles);
    }

    private UserAccount lockForChange(Long id) {
        guard.lock();
        if (!security.currentUser().roles().contains(AccountRole.ADMIN)) {
            throw new AccessDeniedException("Acesso não autorizado.");
        }
        return accounts.lockById(id).orElseThrow(AdminUserService::notFound);
    }

    private AdminUserDTO changeAccess(UserAccount account, boolean enabled, Set<AccountRole> roles) {
        boolean removesActiveAdmin = account.isEnabled() && account.roles().contains(AccountRole.ADMIN)
                && (!enabled || !roles.contains(AccountRole.ADMIN));
        if (removesActiveAdmin && !accounts.existsByEnabledTrueAndAdminRoleTrueAndIdNot(account.getId())) {
            throw new ConflictException("LAST_ACTIVE_ADMIN", "Mantenha pelo menos um administrador ativo.");
        }
        account.changeAccess(enabled, roles, clock.instant());
        return AdminUserDTO.from(account);
    }

    private static NotFoundException notFound() {
        return new NotFoundException("Conta não encontrada.");
    }
}
