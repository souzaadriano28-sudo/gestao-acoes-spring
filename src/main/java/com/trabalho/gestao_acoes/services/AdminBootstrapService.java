package com.trabalho.gestao_acoes.services;

import com.trabalho.gestao_acoes.config.AuthProperties;
import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.domains.Portfolio;
import com.trabalho.gestao_acoes.repositories.AccountAdministrationGuard;
import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import com.trabalho.gestao_acoes.repositories.PortfolioRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.Locale;

@Service
public class AdminBootstrapService {
    private final UserAccountRepository userRepository;
    private final PortfolioRepository portfolioRepository;
    private final AccountAdministrationGuard guard;
    private final PasswordEncoder encoder;
    private final AuthProperties properties;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public AdminBootstrapService(UserAccountRepository userRepository, PortfolioRepository portfolioRepository,
            AccountAdministrationGuard guard, PasswordEncoder encoder, AuthProperties properties, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.portfolioRepository = portfolioRepository;
        this.guard = guard;
        this.encoder = encoder;
        this.properties = properties;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
    }

    public void bootstrap() {
        transactionTemplate.executeWithoutResult(status -> {
            boolean bootstrapped = guard.lock();
            if (userRepository.count() == 0) {
                createAdmin(configuredUsername());
            } else if (!bootstrapped) {
                UserAccount admin = userRepository.findForUpdateByUsername(configuredUsername())
                        .filter(UserAccount::isEnabled)
                        .orElseThrow(() -> new IllegalStateException("ADMIN_INITIAL_USERNAME must identify an existing enabled account"));
                admin.assignBootstrapRole();
            } else {
                return;
            }
            guard.markBootstrapComplete();
        });
    }

    private String configuredUsername() {
        String username = normalize(properties.getInitialUsername());
        if (username.length() < 3 || username.length() > 64) throw new IllegalStateException("ADMIN_INITIAL_USERNAME is missing or invalid");
        return username;
    }

    private void createAdmin(String username) {
        String password = properties.getInitialPassword();
        if (password == null || password.length() < 12 || password.length() > 128 || password.equalsIgnoreCase(username))
            throw new IllegalStateException("ADMIN_INITIAL_PASSWORD is missing or invalid");
        var now = clock.instant();
        UserAccount admin = new UserAccount(username, "admin@atlas.local", encoder.encode(password), now);
        admin.assignBootstrapRole();
        admin = userRepository.saveAndFlush(admin);
        portfolioRepository.saveAndFlush(new Portfolio("Principal", admin, now));
    }

    public static String normalize(String value) { return value == null ? "" : value.strip().toLowerCase(Locale.ROOT); }
}
