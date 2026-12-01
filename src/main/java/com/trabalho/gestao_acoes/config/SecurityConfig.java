package com.trabalho.gestao_acoes.config;

import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.services.JwtTokenService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.time.Clock;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    @Bean PasswordEncoder passwordEncoder(){ return PasswordEncoderFactories.createDelegatingPasswordEncoder(); }
    @Bean Clock authClock(){ return Clock.systemUTC(); }
    @Bean HttpSessionCsrfTokenRepository csrfTokenRepository(){
        HttpSessionCsrfTokenRepository repository=new HttpSessionCsrfTokenRepository(); repository.setHeaderName("X-CSRF-TOKEN"); return repository;
    }
    @Bean HttpSessionSecurityContextRepository securityContextRepository(){ return new HttpSessionSecurityContextRepository(); }

    @Bean UserDetailsService userDetailsService(UserAccountRepository repository, Clock clock){
        return username -> {
            // Find by email or username (login can be email or username)
            return repository.findByEmail(username).or(() -> repository.findByUsername(username)).map(user -> User.withUsername(user.getId().toString())
                .password(user.getPasswordHash()).roles().disabled(!user.isEnabled()).accountLocked(user.isLocked(clock.instant())).build())
                .orElseThrow(() -> new org.springframework.security.core.userdetails.UsernameNotFoundException("Invalid credentials"));
        };
    }

    @Bean AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception { return configuration.getAuthenticationManager(); }

    @Bean @Order(1)
    SecurityFilterChain bearerSecurityFilterChain(HttpSecurity http, SecurityErrorWriter errors,
            UserAccountRepository accounts) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        RequestMatcher sessionLifecycle = new OrRequestMatcher(paths.matcher("/auth/login"), paths.matcher("/auth/register"),
                paths.matcher("/auth/csrf"), paths.matcher("/auth/logout"));
        http.securityMatcher(request -> usesBearer(request) && !sessionLifecycle.matches(request))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(AbstractHttpConfigurer::disable)
            .oauth2ResourceServer(resource -> resource
                .authenticationEntryPoint((req, res, cause) -> {
                    res.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                    errors.write(req, res, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Autenticação necessária.");
                })
                .jwt(jwt -> jwt.jwtAuthenticationConverter(token -> AccountPrincipal.authentication(currentBearerAccount(token, accounts)))));
        return commonRules(http, errors).build();
    }

    // Cookie authentication is temporary compatibility until the frontend adopts Bearer.
    @Bean @Order(2)
    SecurityFilterChain sessionSecurityFilterChain(HttpSecurity http, SecurityErrorWriter errors,
            HttpSessionCsrfTokenRepository csrfRepository, HttpSessionSecurityContextRepository contextRepository,
            UserAccountRepository accounts) throws Exception {
        CsrfTokenRequestAttributeHandler requestHandler=new CsrfTokenRequestAttributeHandler(); requestHandler.setCsrfRequestAttributeName("_csrf");
        http.csrf(csrf -> csrf.csrfTokenRepository(csrfRepository).csrfTokenRequestHandler(requestHandler))
            .sessionManagement(session -> session.sessionFixation(fix -> fix.changeSessionId()))
            .securityContext(context -> context.securityContextRepository(contextRepository).requireExplicitSave(true))
            .addFilterAfter(new CurrentSessionAccountFilter(accounts), SecurityContextHolderFilter.class);
        return commonRules(http, errors).build();
    }

    private HttpSecurity commonRules(HttpSecurity http, SecurityErrorWriter errors) throws Exception {
        return http.cors(Customizer.withDefaults())
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET,"/auth/csrf","/actuator/health","/actuator/health/**").permitAll()
                .requestMatchers(HttpMethod.POST,"/auth/login", "/auth/register").permitAll()
                .requestMatchers(HttpMethod.GET, "/auth/session").authenticated()
                .requestMatchers(HttpMethod.POST, "/auth/logout").authenticated()
                .requestMatchers("/admin", "/admin/**").hasRole("ADMIN")
                .anyRequest().hasRole("USER"))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((req,res,cause)->errors.write(req,res,HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Autenticação necessária."))
                .accessDeniedHandler((req,res,cause)->errors.write(req,res,HttpStatus.FORBIDDEN,"ACCESS_DENIED","Acesso não autorizado.")))
            .requestCache(cache -> cache.disable()).formLogin(form -> form.disable()).httpBasic(basic -> basic.disable()).logout(logout -> logout.disable());
    }

    private static boolean usesBearer(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.regionMatches(true, 0, "Bearer", 0, 6)
                && (header.length() == 6 || Character.isWhitespace(header.charAt(6)));
    }

    private static UserAccount currentBearerAccount(Jwt token, UserAccountRepository accounts) {
        long id;
        try {
            id = Long.parseLong(token.getSubject());
        } catch (NumberFormatException error) {
            throw new OAuth2AuthenticationException("invalid_token");
        }
        Object version = token.getClaims().get(JwtTokenService.AUTH_VERSION_CLAIM);
        return accounts.findById(id).filter(UserAccount::isEnabled)
                .filter(account -> version instanceof Number number && number.longValue() == account.getAuthVersion())
                .orElseThrow(() -> new OAuth2AuthenticationException("invalid_token"));
    }
}
