package com.nexora.nexora_crypto_api;

import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.model.dto.VerifyUserDto;
import com.nexora.nexora_crypto_api.repository.RefreshTokenRepository;
import com.nexora.nexora_crypto_api.repository.UserRepository;
import com.nexora.nexora_crypto_api.service.AuthenticationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "security.ratelimit.sensitive.capacity=3",
        "security.ratelimit.email.capacity=3"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BruteForceFlowTest {

    private static final String EMAIL = "brute@example.com";
    // nginx place la vraie IP dans X-Real-IP ; c'est la seule source à laquelle le filtre se fie
    private static final String REAL_IP = "X-Real-IP";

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

    // Clé de signature jetable
    @DynamicPropertySource
    static void jwtKey(DynamicPropertyRegistry registry) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        registry.add("security.jwt.secret-key", () -> Base64.getEncoder().encodeToString(key));
    }

    @BeforeEach
    void createUser() {
        user = new User("bruteUser", EMAIL, passwordEncoder.encode("Password123!"));
        user.setEnabled(true);
        user.setBalance(BigDecimal.TEN);
        user = userRepository.save(user);
    }

    @AfterEach
    void cleanUp() {
        refreshTokenRepository.deleteAll();
        userRepository.deleteById(user.getId());
    }

    private int login(String ip, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                        .header(REAL_IP, ip)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + EMAIL + "\",\"password\":\"" + password + "\"}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void loginShouldReturn429AfterTooManyAttemptsFromOneIp() throws Exception {
        // 3 tentatives autorisées
        for (int i = 0; i < 3; i++) {
            assertThat(login("10.0.0.1", "wrong")).isEqualTo(401);
        }
        assertThat(login("10.0.0.1", "wrong")).isEqualTo(429);
        assertThat(login("10.0.0.1", "Password123!")).isEqualTo(429);
    }

    @Test
    void anotherIpShouldNotBeBlocked() throws Exception {
        for (int i = 0; i < 4; i++) {
            login("10.0.0.2", "wrong");
        }
        // Une IP différente garde son propre quota
        assertThat(login("10.0.0.3", "Password123!")).isEqualTo(200);
    }

    @Test
    void spoofedForwardedForShouldNotBypassTheLimit() throws Exception {
        // Même IP réelle, mais un X-Forwarded-For différent à chaque requête : ne doit rien changer
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/auth/login")
                    .header(REAL_IP, "9.9.9.9")
                    .header("X-Forwarded-For", "1.2.3." + i)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"email\":\"" + EMAIL + "\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized());
        }
        mockMvc.perform(post("/api/auth/login")
                .header(REAL_IP, "9.9.9.9")
                .header("X-Forwarded-For", "1.2.3.99")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + EMAIL + "\",\"password\":\"wrong\"}")).andExpect(status().isTooManyRequests());
    }

    @Test
    void forgotPasswordShouldBeRateLimited() throws Exception {
        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/api/auth/forgot-password")
                    .header(REAL_IP, "10.0.0.4").param("email", EMAIL)).andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/auth/forgot-password")
                .header(REAL_IP, "10.0.0.4").param("email", EMAIL)).andExpect(status().isTooManyRequests());
    }

    @Test
    void signupShouldBeRateLimited() throws Exception {
        String body = "{\"pseudonym\":\"bruteNew\",\"email\":\"brutenew@example.com\",\"password\":\"Password123!\"}";
        try {
            for (int i = 0; i < 3; i++) {
                mockMvc.perform(post("/api/auth/signup")
                        .header(REAL_IP, "10.0.0.5")
                        .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated());
            }
            // 4e inscription depuis la même IP : bloquée, l'email de vérification n'est pas envoyé
            mockMvc.perform(post("/api/auth/signup")
                    .header(REAL_IP, "10.0.0.5")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isTooManyRequests());
        } finally {
            userRepository.findByEmail("brutenew@example.com")
                    .ifPresent(u -> userRepository.deleteById(u.getId()));
        }
    }

    @Test
    void verificationCodeShouldBeInvalidatedAfterFiveWrongAttempts() {
        User pending = new User("pendingUser", "pending@example.com", passwordEncoder.encode("Password123!"));
        pending.setEnabled(false);
        pending.setBalance(BigDecimal.TEN);
        pending.setVerificationCode("123456");
        pending.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(15));
        pending = userRepository.save(pending);
        Long pendingId = pending.getId();

        VerifyUserDto wrong = new VerifyUserDto();
        wrong.setEmail("pending@example.com");
        wrong.setVerificationCode("000000");

        try {
            // 5 essais directement sur le service, sans passer par le limiteur HTTP
            for (int i = 0; i < 5; i++) {
                assertThrows(Exception.class, () -> authenticationService.verifyUser(wrong));
            }

            User reloaded = userRepository.findById(pendingId).orElseThrow();
            assertThat(reloaded.getVerificationCode()).isNull();
            assertThat(reloaded.isEnabled()).isFalse();

            // Même le bon code ne fonctionne plus : il faut en redemander un
            VerifyUserDto good = new VerifyUserDto();
            good.setEmail("pending@example.com");
            good.setVerificationCode("123456");
            assertThrows(Exception.class, () -> authenticationService.verifyUser(good));
            assertThat(userRepository.findById(pendingId).orElseThrow().isEnabled()).isFalse();
        } finally {
            userRepository.deleteById(pendingId);
        }
    }
}
