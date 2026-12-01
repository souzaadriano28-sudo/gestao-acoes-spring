package com.trabalho.gestao_acoes.security;

import com.trabalho.gestao_acoes.domains.Acao;
import com.trabalho.gestao_acoes.domains.Corretora;
import com.trabalho.gestao_acoes.domains.UserAccount;
import com.trabalho.gestao_acoes.domains.enums.AccountRole;
import com.trabalho.gestao_acoes.domains.enums.RegulatoryStatus;
import com.trabalho.gestao_acoes.repositories.AcaoRepository;
import com.trabalho.gestao_acoes.repositories.CorretoraRepository;
import com.trabalho.gestao_acoes.repositories.UserAccountRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:jwt-authorization;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class JwtAuthorizationIntegrationTest {
    private static final String ADMIN = "atlas-test-admin";
    private static final String PASSWORD = "Academic-test-password-123!";
    private static final String ACCOUNTS = "/admin/usuarios";

    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper mapper;
    @Autowired JwtDecoder decoder;
    @Autowired JwtEncoder encoder;
    @Autowired Clock clock;
    @Autowired UserAccountRepository accounts;
    @Autowired AcaoRepository assets;
    @Autowired CorretoraRepository brokers;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void authenticatesBearerTokensAndRejectsMissingInvalidExpiredAndWrongIssuerTokens() throws Exception {
        var account = register("token-user");
        var login = login(account.getUsername());
        var token = decoder.decode(login.token());
        assertThat(token.getSubject()).isEqualTo(account.getId().toString());
        assertThat(token.getClaimAsStringList("roles")).containsExactly("USER");
        assertThat(token.getExpiresAt()).isAfter(clock.instant());

        mvc.perform(get("/auth/session").header(HttpHeaders.AUTHORIZATION, bearer(login.token())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(account.getUsername()));
        mvc.perform(get(ACCOUNTS)).andExpect(status().isUnauthorized());
        mvc.perform(get(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, bearer(login.token())))
                .andExpect(status().isForbidden());

        String[] segments = login.token().split("\\.");
        char replacement = segments[2].charAt(0) == 'A' ? 'B' : 'A';
        String invalidSignature = segments[0] + "." + segments[1] + "." + replacement + segments[2].substring(1);
        for (String rejected : List.of("malformed", invalidSignature,
                signedToken(account, token.getIssuer().toString(), -1), signedToken(account, "https://wrong-issuer.local", 60))) {
            // A bad Bearer credential never falls back to a valid compatibility session.
            mvc.perform(get("/carteira/dashboard").session(login.session())
                            .header(HttpHeaders.AUTHORIZATION, bearer(rejected)))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void permitsOwnerWritesOverBearerAndKeepsSessionCsrfAndForeignResourceChecks() throws Exception {
        var owner = register("operation-owner");
        var ownerLogin = login(owner.getUsername());
        var other = register("operation-other");
        var otherLogin = login(other.getUsername());
        var asset = new Acao();
        asset.setOwner(owner);
        asset.setTicker("PETR4");
        asset.setMercado("BRASIL");
        asset.setMoeda("BRL");
        asset.setCotacaoAtual(BigDecimal.TEN);
        asset.setDataHoraCotacao(LocalDateTime.of(2026, 1, 1, 12, 0));
        asset = assets.save(asset);
        var broker = new Corretora();
        broker.setOwner(owner);
        broker.setCnpj("11222333000181");
        broker.setRazaoSocial("Corretora de teste");
        broker.setCep("01001000");
        broker.setRegulatoryStatus(RegulatoryStatus.VERIFIED);
        broker = brokers.save(broker);

        String purchase = operation("COMPRA", asset.getId(), broker.getId(), 2);
        mvc.perform(post("/operacoes").session(ownerLogin.session()).contentType(MediaType.APPLICATION_JSON).content(purchase))
                .andExpect(status().isForbidden());
        MvcResult created = mvc.perform(post("/operacoes").header(HttpHeaders.AUTHORIZATION, bearer(ownerLogin.token()))
                        .contentType(MediaType.APPLICATION_JSON).content(purchase))
                .andExpect(status().isCreated()).andReturn();
        long operationId = json(created).get("id").asLong();
        mvc.perform(post("/operacoes").header(HttpHeaders.AUTHORIZATION, bearer(ownerLogin.token()))
                        .contentType(MediaType.APPLICATION_JSON).content(operation("VENDA", asset.getId(), broker.getId(), 1)))
                .andExpect(status().isCreated());
        mvc.perform(get("/carteira/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(ownerLogin.token())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.positionCount").value(1));
        mvc.perform(get("/carteira/dashboard").session(ownerLogin.session())).andExpect(status().isOk());
        mvc.perform(delete("/operacoes/{id}", operationId).session(ownerLogin.session())
                        .header(HttpHeaders.AUTHORIZATION, bearer(otherLogin.token())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/acoes/{id}", asset.getId()).header(HttpHeaders.AUTHORIZATION, bearer(otherLogin.token())))
                .andExpect(status().isNotFound());
        mvc.perform(post("/auth/logout").session(ownerLogin.session())
                        .header(HttpHeaders.AUTHORIZATION, bearer(otherLogin.token())))
                .andExpect(status().isForbidden());
    }

    @Test
    void appliesCurrentRolesAndRevokesTokensAndSessionsOnDeactivation() throws Exception {
        var admin = login(ADMIN);
        var member = register("role-member");
        var memberLogin = login(member.getUsername());
        mvc.perform(get(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, bearer(admin.token()))).andExpect(status().isOk());
        mvc.perform(get(ACCOUNTS + "/{id}", member.getId()).header(HttpHeaders.AUTHORIZATION, bearer(admin.token())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("USER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist()).andExpect(jsonPath("$.lockedUntil").doesNotExist())
                .andExpect(jsonPath("$.failedAttempts").doesNotExist());
        mvc.perform(get("/carteira/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(admin.token())))
                .andExpect(status().isForbidden());

        setRoles(admin.token(), member.getId(), "[\"USER\",\"ADMIN\"]");
        mvc.perform(get(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, bearer(memberLogin.token()))).andExpect(status().isOk());
        mvc.perform(get("/carteira/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(memberLogin.token())))
                .andExpect(status().isOk());
        var promoted = login(member.getUsername());
        assertThat(decoder.decode(promoted.token()).getClaimAsStringList("roles")).containsExactlyInAnyOrder("USER", "ADMIN");
        setRoles(admin.token(), member.getId(), "[\"USER\"]");
        mvc.perform(get(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, bearer(promoted.token()))).andExpect(status().isForbidden());
        mvc.perform(get(ACCOUNTS).session(promoted.session())).andExpect(status().isForbidden());

        setEnabled(admin.token(), member.getId(), false);
        assertRevoked(promoted);
        var csrf = csrf();
        mvc.perform(post("/auth/login").session(csrf.session()).header("X-CSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(credentials(member.getUsername())))
                .andExpect(status().isUnauthorized());
        setEnabled(admin.token(), member.getId(), true);
        assertRevoked(promoted);
        mvc.perform(get("/carteira/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(login(member.getUsername()).token())))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsRemovingOrDisablingTheLastActiveAdmin() throws Exception {
        var admin = login(ADMIN);
        Long id = accounts.findByUsername(ADMIN).orElseThrow().getId();
        mvc.perform(put(ACCOUNTS + "/{id}/papeis", id).header(HttpHeaders.AUTHORIZATION, bearer(admin.token()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"USER\"]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_ACTIVE_ADMIN"));
        mvc.perform(patch(ACCOUNTS + "/{id}/status", id).header(HttpHeaders.AUTHORIZATION, bearer(admin.token()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LAST_ACTIVE_ADMIN"));
        var current = accounts.findById(id).orElseThrow();
        assertThat(current.isEnabled()).isTrue();
        assertThat(current.roles()).containsExactly(AccountRole.ADMIN);
    }

    private void assertRevoked(Login login) throws Exception {
        mvc.perform(get("/carteira/dashboard").header(HttpHeaders.AUTHORIZATION, bearer(login.token())))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/carteira/dashboard").session(login.session())).andExpect(status().isUnauthorized());
    }

    private void setRoles(String adminToken, Long id, String roles) throws Exception {
        mvc.perform(put(ACCOUNTS + "/{id}/papeis", id).header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":" + roles + "}"))
                .andExpect(status().isOk());
    }

    private void setEnabled(String adminToken, Long id, boolean enabled) throws Exception {
        mvc.perform(patch(ACCOUNTS + "/{id}/status", id).header(HttpHeaders.AUTHORIZATION, bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":" + enabled + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(enabled));
    }

    private UserAccount register(String username) throws Exception {
        var csrf = csrf();
        String body = """
                {"username":"%s","email":"%s@t.test","password":"%s","passwordConfirmation":"%s",
                 "termsAccepted":true,"roles":["ADMIN"]}
                """.formatted(username, username, PASSWORD, PASSWORD);
        mvc.perform(post("/auth/register").session(csrf.session()).header("X-CSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.username").value(username)).andExpect(jsonPath("$.accessToken").doesNotExist());
        var account = accounts.findByUsername(username).orElseThrow();
        assertThat(account.roles()).containsExactly(AccountRole.USER);
        return account;
    }

    private Login login(String username) throws Exception {
        var csrf = csrf();
        MvcResult result = mvc.perform(post("/auth/login").session(csrf.session()).header("X-CSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON).content(credentials(username)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.username").value(username)).andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn();
        return new Login((MockHttpSession) result.getRequest().getSession(false), json(result).get("accessToken").asText());
    }

    private Login csrf() throws Exception {
        MvcResult result = mvc.perform(get("/auth/csrf")).andExpect(status().isOk()).andReturn();
        return new Login((MockHttpSession) result.getRequest().getSession(false), json(result).get("token").asText());
    }

    private String signedToken(UserAccount account, String issuer, long expiryOffset) {
        var now = clock.instant();
        var claims = JwtClaimsSet.builder().subject(account.getId().toString()).issuer(issuer)
                .issuedAt(now.minusSeconds(90)).expiresAt(now.plusSeconds(expiryOffset))
                .claim("roles", List.of("USER")).claim("ver", account.getAuthVersion()).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsString());
    }

    private static String operation(String type, Long assetId, Long brokerId, int quantity) {
        String date = type.equals("COMPRA") ? "2026-01-02T10:00:00" : "2026-01-02T11:00:00";
        return """
                {"tipo":"%s","ativoId":%d,"corretoraId":%d,"dataHora":"%s","quantidade":%d,
                 "moeda":"BRL","precoUnitario":10}
                """.formatted(type, assetId, brokerId, date, quantity);
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private static String credentials(String username) {
        return "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, PASSWORD);
    }

    private record Login(MockHttpSession session, String token) {}
}
