package com.trabalho.gestao_acoes.services;

import com.trabalho.gestao_acoes.config.AccountPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;

@Service
public class JwtTokenService {
    public static final String AUTH_VERSION_CLAIM = "ver";
    private final JwtEncoder encoder;
    private final Clock clock;
    private final String issuer;
    private final Duration lifetime;

    public JwtTokenService(JwtEncoder encoder, Clock clock, @Value("${app.auth.jwt-issuer}") String issuer,
            @Value("${app.auth.jwt-lifetime}") Duration lifetime) {
        if (lifetime.getSeconds() < 1) throw new IllegalStateException("AUTH_JWT_LIFETIME must be at least one second");
        this.encoder = encoder;
        this.clock = clock;
        this.issuer = issuer;
        this.lifetime = lifetime;
    }

    public String issue(Authentication authentication) {
        AccountPrincipal account = (AccountPrincipal) authentication.getPrincipal();
        var now = clock.instant();
        var roles = authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .map(authority -> authority.substring("ROLE_".length())).toList();
        var claims = JwtClaimsSet.builder().subject(account.getName()).issuer(issuer)
                .issuedAt(now).expiresAt(now.plus(lifetime)).claim("roles", roles)
                .claim(AUTH_VERSION_CLAIM, account.authVersion()).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
