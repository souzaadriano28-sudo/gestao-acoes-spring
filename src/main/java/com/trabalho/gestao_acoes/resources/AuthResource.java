package com.trabalho.gestao_acoes.resources;

import com.trabalho.gestao_acoes.services.AuthService;
import com.trabalho.gestao_acoes.services.JwtTokenService;
import com.trabalho.gestao_acoes.config.AccountPrincipal;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;

@RestController
@RequestMapping("/auth")
public class AuthResource {
    private static final Logger log=LoggerFactory.getLogger(AuthResource.class);
    private final AuthService authService; private final HttpSessionSecurityContextRepository contextRepository; private final HttpSessionCsrfTokenRepository csrfRepository;
    private final JwtTokenService jwtTokens;
    public AuthResource(AuthService authService, HttpSessionSecurityContextRepository contextRepository,
            HttpSessionCsrfTokenRepository csrfRepository, JwtTokenService jwtTokens) {
        this.authService=authService;this.contextRepository=contextRepository;this.csrfRepository=csrfRepository;
        this.jwtTokens=jwtTokens;
    }
    @GetMapping("/csrf")
    public ResponseEntity<CsrfResponse> csrf(CsrfToken token){ return noStore(new CsrfResponse(token.getToken(),token.getHeaderName(),token.getParameterName())); }
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest body,HttpServletRequest request,HttpServletResponse response){
        Authentication authentication=authService.authenticate(body.username(),body.password(),request);
        String accessToken = jwtTokens.issue(authentication);
        startCompatibilitySession(authentication, request, response);
        return noStore(new LoginResponse(true, username(authentication), accessToken, "Bearer"));
    }
    @PostMapping("/register")
    public ResponseEntity<SessionResponse> register(@Valid @RequestBody RegisterRequest body,HttpServletRequest request,HttpServletResponse response){
        Authentication authentication=authService.register(body.username(),body.email(),body.password(),body.passwordConfirmation(),body.termsAccepted(),request);
        startCompatibilitySession(authentication, request, response);
        return noStore(new SessionResponse(true,username(authentication)));
    }

    private void startCompatibilitySession(Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        request.changeSessionId();
        SecurityContext context=SecurityContextHolder.createEmptyContext(); context.setAuthentication(authentication); SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context,request,response); csrfRepository.saveToken(null,request,response);
    }

    private static String username(Authentication authentication) {
        return ((AccountPrincipal) authentication.getPrincipal()).username();
    }

    @GetMapping("/session")
    public ResponseEntity<SessionResponse> session(Authentication authentication){ return noStore(new SessionResponse(true,username(authentication))); }
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request,HttpServletResponse response,Authentication authentication){
        new SecurityContextLogoutHandler().logout(request,response,authentication); expireCookie(response); log.info("Administrative logout completed");
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
    @ExceptionHandler(AuthService.AuthenticationRejectedException.class)
    public ResponseEntity<AuthFailure> rejected(){ return failure(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_FAILED","Não foi possível entrar. Verifique os dados ou tente novamente mais tarde."); }
    @ExceptionHandler(AuthService.AuthenticationLimitedException.class)
    public ResponseEntity<AuthFailure> limited(){ return failure(HttpStatus.TOO_MANY_REQUESTS,"AUTHENTICATION_TEMPORARILY_UNAVAILABLE","Não foi possível entrar. Verifique os dados ou tente novamente mais tarde."); }
    @ExceptionHandler(AuthService.RegistrationConflictException.class)
    public ResponseEntity<AuthFailure> conflict(){ return failure(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_FAILED","Não foi possível entrar. Verifique os dados ou tente novamente mais tarde."); }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<AuthFailure> invalidInput(){ return failure(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_FAILED","Não foi possível entrar. Verifique os dados ou tente novamente mais tarde."); }
    private ResponseEntity<AuthFailure> failure(HttpStatus status,String code,String msg){ return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(new AuthFailure(code,msg)); }
    private <T> ResponseEntity<T> noStore(T body){ return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }
    private void expireCookie(HttpServletResponse response){ Cookie cookie=new Cookie("ATLAS_SESSION",""); cookie.setHttpOnly(true); cookie.setPath("/"); cookie.setMaxAge(0); response.addCookie(cookie); }
    public record LoginRequest(@NotBlank @Size(max=64) String username,@NotBlank @Size(max=128) String password){}
    public record RegisterRequest(@NotBlank @Size(min=3, max=64) String username, @NotBlank @Size(max=255) @jakarta.validation.constraints.Email String email, @NotBlank @Size(min=12, max=128) String password, @NotBlank String passwordConfirmation, @jakarta.validation.constraints.AssertTrue boolean termsAccepted){}
    public record SessionResponse(boolean authenticated,String username){}
    public record LoginResponse(boolean authenticated, String username, String accessToken, String tokenType) {}
    public record CsrfResponse(String token,String headerName,String parameterName){}
    public record AuthFailure(String code,String message){}

}
