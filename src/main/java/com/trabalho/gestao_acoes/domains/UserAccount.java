package com.trabalho.gestao_acoes.domains;

import com.trabalho.gestao_acoes.domains.enums.AccountRole;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

@Entity
@Table(name = "user_account")
public class UserAccount {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(nullable = false, unique = true, length = 64)
    private String username;

    @Column(nullable = false, unique = true, length = 255)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(name = "role_user", nullable = false)
    private boolean userRole = true;

    @Column(name = "role_admin", nullable = false)
    private boolean adminRole;

    @Column(name = "auth_version", nullable = false)
    private long authVersion;

    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    @Column(name = "failure_window_started_at")
    private Instant failureWindowStartedAt;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    public UserAccount() {}
    public void setId(Long id) { this.id = id; }

    public UserAccount(String username, String email, String passwordHash, Instant now) {
        this.username = username;
        this.email = email;
        this.passwordHash = passwordHash;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash, Instant now) {
        this.passwordHash = passwordHash;
        this.updatedAt = now;
    }
    public boolean isEnabled() { return enabled; }
    public long getAuthVersion() { return authVersion; }

    public Set<AccountRole> roles() {
        EnumSet<AccountRole> roles = EnumSet.noneOf(AccountRole.class);
        if (userRole) roles.add(AccountRole.USER);
        if (adminRole) roles.add(AccountRole.ADMIN);
        return roles;
    }

    public void assignBootstrapRole() {
        userRole = false;
        adminRole = true;
    }

    public void changeAccess(boolean enabled, Set<AccountRole> roles, Instant now) {
        if (this.enabled && !enabled) authVersion++;
        this.enabled = enabled;
        this.userRole = roles.contains(AccountRole.USER);
        this.adminRole = roles.contains(AccountRole.ADMIN);
        this.updatedAt = now;
    }
    
    public int getFailedAttempts() { return failedAttempts; }
    public Instant getFailureWindowStartedAt() { return failureWindowStartedAt; }
    public Instant getLockedUntil() { return lockedUntil; }
    public long getVersion() { return version; }
    
    public boolean isLocked(Instant now) { return lockedUntil != null && lockedUntil.isAfter(now); }
    
    public void registerFailure(Instant now, int limit, java.time.Duration window, java.time.Duration lockDuration) {
        if (failureWindowStartedAt == null || !failureWindowStartedAt.plus(window).isAfter(now)) {
            failureWindowStartedAt = now; failedAttempts = 0;
        }
        failedAttempts++;
        if (failedAttempts >= limit) lockedUntil = now.plus(lockDuration);
        updatedAt = now;
    }
    
    public void clearFailures(Instant now) {
        failedAttempts = 0; failureWindowStartedAt = null; lockedUntil = null; updatedAt = now;
    }
}
