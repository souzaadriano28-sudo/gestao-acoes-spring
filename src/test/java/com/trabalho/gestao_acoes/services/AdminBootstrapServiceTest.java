package com.trabalho.gestao_acoes.services;

import com.trabalho.gestao_acoes.config.AuthProperties;
import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.domains.enums.AccountRole;
import com.trabalho.gestao_acoes.repositories.AccountAdministrationGuard;
import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import com.trabalho.gestao_acoes.repositories.PortfolioRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AdminBootstrapServiceTest {
    @Test
    void bootstrapsAdminUserWhenDatabaseIsEmpty() {
        UserAccountRepository repository = mock(UserAccountRepository.class);
        PortfolioRepository portfolioRepository = mock(PortfolioRepository.class);
        AccountAdministrationGuard guard = mock(AccountAdministrationGuard.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode("admin12345678")).thenReturn("{noop}admin123");
        when(repository.count()).thenReturn(0L);
        PlatformTransactionManager tx = transactionManager();

        AuthProperties props = new AuthProperties();
        props.setInitialUsername("atlas-admin");
        props.setInitialPassword("admin12345678");

        Clock clock = Clock.fixed(Instant.parse("2026-09-06T12:00:00Z"), ZoneOffset.UTC);
        AdminBootstrapService service = new AdminBootstrapService(repository, portfolioRepository, guard, encoder, props, clock, tx);

        service.bootstrap();

        var saved = org.mockito.ArgumentCaptor.forClass(UserAccount.class);
        verify(repository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().roles()).containsExactly(AccountRole.ADMIN);
        verify(portfolioRepository).saveAndFlush(any());
        verify(guard).markBootstrapComplete();
    }

    @Test
    void skipsBootstrapWhenDatabaseIsNotEmpty() {
        UserAccountRepository repository = mock(UserAccountRepository.class);
        PortfolioRepository portfolioRepository = mock(PortfolioRepository.class);
        AccountAdministrationGuard guard = mock(AccountAdministrationGuard.class);
        when(guard.lock()).thenReturn(true);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(repository.count()).thenReturn(1L);
        PlatformTransactionManager tx = transactionManager();

        AuthProperties props = new AuthProperties();
        props.setInitialUsername("atlas-admin");
        props.setInitialPassword("admin12345678");

        AdminBootstrapService service = new AdminBootstrapService(repository, portfolioRepository, guard, encoder, props, Clock.systemUTC(), tx);
        service.bootstrap();

        verify(repository, never()).save(any());
        verify(repository, never()).findForUpdateByUsername(any());
        verify(guard, never()).markBootstrapComplete();
    }

    @Test
    void assignsAdminToTheConfiguredExistingAccountWithoutResettingCredentialsOrPortfolio() {
        UserAccountRepository accounts = mock(UserAccountRepository.class);
        PortfolioRepository portfolios = mock(PortfolioRepository.class);
        AccountAdministrationGuard guard = mock(AccountAdministrationGuard.class);
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        AuthProperties properties = new AuthProperties();
        properties.setInitialUsername("atlas-admin");
        var existing = new UserAccount("atlas-admin", "existing@atlas.local", "existing-hash", Instant.EPOCH);
        when(accounts.count()).thenReturn(2L);
        when(accounts.findForUpdateByUsername("atlas-admin")).thenReturn(Optional.of(existing));

        new AdminBootstrapService(accounts, portfolios, guard, encoder, properties, Clock.systemUTC(), transactionManager()).bootstrap();

        assertThat(existing.roles()).containsExactly(AccountRole.ADMIN);
        assertThat(existing.getPasswordHash()).isEqualTo("existing-hash");
        assertThat(existing.getEmail()).isEqualTo("existing@atlas.local");
        assertThat(existing).extracting("updatedAt").isEqualTo(Instant.EPOCH);
        verifyNoInteractions(encoder, portfolios);
        verify(guard).markBootstrapComplete();
    }

    private static PlatformTransactionManager transactionManager() {
        PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
        TransactionStatus status = mock(TransactionStatus.class);
        when(tx.getTransaction(any())).thenReturn(status);
        return tx;
    }

    @Test
    void normalizesUsername() {
        assertThat(AdminBootstrapService.normalize("  AtLas-AdMiN  ")).isEqualTo("atlas-admin");
        assertThat(AdminBootstrapService.normalize("")).isEqualTo("");
        assertThat(AdminBootstrapService.normalize(null)).isEqualTo("");
    }
}
