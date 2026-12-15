package com.nexora.nexora_crypto_api;

import com.nexora.nexora_crypto_api.model.RefreshToken;
import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.repository.RefreshTokenRepository;
import com.nexora.nexora_crypto_api.repository.UserRepository;
import com.nexora.nexora_crypto_api.service.AuthenticationService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Parcours complet des tokens, à travers les vrais filtres de sécurité et une base H2. */
@SpringBootTest(properties = "application.security.jwt.refresh-token.expiration=604800000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RefreshTokenFlowTest {

    private static final String EMAIL = "flow@example.com";
    private static final String LOGIN_BODY = "{\"email\":\"" + EMAIL + "\",\"password\":\"Password123!\"}";
    private static final String ACCESS = "access_token";
    private static final String REFRESH = "refresh_token";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private AuthenticationService authenticationService;

    private User user;

    // Clé de signature jetable : aucune clé en dur dans le dépôt
    @DynamicPropertySource
    static void jwtKey(DynamicPropertyRegistry registry) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String encoded = Base64.getEncoder().encodeToString(key);
        registry.add("security.jwt.secret-key", () -> encoded);
    }

    @BeforeEach
    void createUser() {
        user = new User("flowUser", EMAIL, passwordEncoder.encode("Password123!"));
        user.setEnabled(true);
        user.setBalance(BigDecimal.TEN);
        user = userRepository.save(user);
    }

    @AfterEach
    void cleanUp() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteById(user.getId());
    }

    private MockHttpServletResponse login() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return response;
    }

    private MockHttpServletResponse refresh(String token) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh-token").servletPath("/api/auth/refresh-token")
                .cookie(new Cookie(REFRESH, token))).andReturn().getResponse();
    }

    private int callApiWith(String accessToken) throws Exception {
        return mockMvc.perform(get("/api/users/me").cookie(new Cookie(ACCESS, accessToken)))
                .andReturn().getResponse().getStatus();
    }

    private String value(MockHttpServletResponse response, String cookie) {
        return response.getCookie(cookie).getValue();
    }

    // Simule un échange ancien, hors de la tolérance entre onglets
    private void ageUsedTokens() {
        for (RefreshToken token : refreshTokenRepository.findAll()) {
            if (token.getUsedAt() != null) {
                token.setUsedAt(Instant.now().minusSeconds(60));
                refreshTokenRepository.save(token);
            }
        }
    }

    @Test
    void onlyAccessTokenShouldOpenTheApi() throws Exception {
        MockHttpServletResponse login = login();

        assertThat(callApiWith(value(login, ACCESS))).isEqualTo(200);
        assertThat(callApiWith(value(login, REFRESH))).isEqualTo(401);
        assertThat(refresh(value(login, ACCESS)).getStatus()).isEqualTo(401);
    }

    @Test
    void accessCookieShouldExpireWithItsToken() throws Exception {
        // 3 600 000 ms dans application-test.properties
        assertThat(login().getCookie(ACCESS).getMaxAge()).isEqualTo(3600);
    }

    @Test
    void tokenShouldNeverBeStoredInClear() throws Exception {
        String token = value(login(), REFRESH);

        assertThat(refreshTokenRepository.findAll()).singleElement()
                .satisfies(t -> assertThat(t.getTokenHash()).hasSize(64).isNotEqualTo(token));
    }

    @Test
    void refreshShouldRotateTheTokenWithoutExtendingTheSession() throws Exception {
        String first = value(login(), REFRESH);
        Instant end = refreshTokenRepository.findAll().get(0).getExpiresAt();

        MockHttpServletResponse response = refresh(first);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(value(response, REFRESH)).isNotEqualTo(first);
        assertThat(callApiWith(value(response, ACCESS))).isEqualTo(200);
        assertThat(refresh(value(response, REFRESH)).getStatus()).isEqualTo(200);
        assertThat(refreshTokenRepository.findAll()).hasSize(3)
                .allSatisfy(t -> assertThat(t.getExpiresAt()).isEqualTo(end));
    }

    @Test
    void twoTabsRefreshingTogetherShouldStayConnected() throws Exception {
        String first = value(login(), REFRESH);
        String second = value(refresh(first), REFRESH);

        MockHttpServletResponse otherTab = refresh(first);

        assertThat(otherTab.getStatus()).isEqualTo(200);
        assertThat(otherTab.getCookie(REFRESH)).isNull();
        assertThat(refresh(second).getStatus()).isEqualTo(200);
    }

    @Test
    void replayingAnOldTokenShouldCloseOnlyThatSession() throws Exception {
        String stolen = value(login(), REFRESH);
        String otherDevice = value(login(), REFRESH);
        String current = value(refresh(stolen), REFRESH);
        ageUsedTokens();

        MockHttpServletResponse replay = refresh(stolen);

        assertThat(replay.getStatus()).isEqualTo(401);
        assertThat(replay.getCookie(REFRESH).getMaxAge()).isZero();
        assertThat(refresh(current).getStatus()).isEqualTo(401);
        assertThat(refresh(otherDevice).getStatus()).isEqualTo(200);
    }

    @Test
    void logoutShouldRevokeTheTokenOnTheServer() throws Exception {
        String token = value(login(), REFRESH);

        MockHttpServletResponse logout = mockMvc.perform(post("/api/auth/logout").servletPath("/api/auth/logout")
                .cookie(new Cookie(REFRESH, token))).andReturn().getResponse();

        assertThat(logout.getStatus()).isEqualTo(200);
        assertThat(logout.getCookie(ACCESS).getMaxAge()).isZero();
        assertThat(logout.getCookie(REFRESH).getMaxAge()).isZero();
        assertThat(refresh(token).getStatus()).isEqualTo(401);
    }

    @Test
    void passwordResetShouldDisconnectEveryDevice() throws Exception {
        String laptop = value(login(), REFRESH);
        String phone = value(login(), REFRESH);
        user.setResetToken("reset-flow");
        user.setTokenExpiryDate(Instant.now().plusSeconds(600));
        userRepository.save(user);

        authenticationService.resetPassword("reset-flow", "NewPassword123!");

        assertThat(refresh(laptop).getStatus()).isEqualTo(401);
        assertThat(refresh(phone).getStatus()).isEqualTo(401);
    }

    @Test
    void expiredMissingOrInvalidTokenShouldGive401() throws Exception {
        String token = value(login(), REFRESH);
        RefreshToken stored = refreshTokenRepository.findAll().get(0);
        stored.setExpiresAt(Instant.now().minusSeconds(1));
        refreshTokenRepository.save(stored);

        assertThat(refresh(token).getStatus()).isEqualTo(401);
        assertThat(refresh("n-importe-quoi").getStatus()).isEqualTo(401);
        assertThat(mockMvc.perform(post("/api/auth/refresh-token")).andReturn().getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void staleAccessCookieShouldNotBlockLogin() throws Exception {
        int status = mockMvc.perform(post("/api/auth/login").servletPath("/api/auth/login")
                .cookie(new Cookie(ACCESS, "ancien-token"))
                .contentType(MediaType.APPLICATION_JSON).content(LOGIN_BODY)).andReturn().getResponse().getStatus();

        assertThat(status).isEqualTo(200);
    }
}
