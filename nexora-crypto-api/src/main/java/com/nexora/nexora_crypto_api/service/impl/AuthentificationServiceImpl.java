package com.nexora.nexora_crypto_api.service.impl;

import com.nexora.nexora_crypto_api.model.dto.LoginUserDto;
import com.nexora.nexora_crypto_api.model.dto.RegisterUserDto;
import com.nexora.nexora_crypto_api.model.dto.VerifyUserDto;
import com.nexora.nexora_crypto_api.event.PasswordResetEmailEvent;
import com.nexora.nexora_crypto_api.event.VerificationEmailEvent;
import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.repository.UserRepository;
import com.nexora.nexora_crypto_api.service.AuthenticationService;
import com.nexora.nexora_crypto_api.service.RefreshTokenService;
import com.nexora.nexora_crypto_api.utils.CookieUtil;
import com.nexora.nexora_crypto_api.security.JwtService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
public class AuthentificationServiceImpl implements AuthenticationService {

    public static final String INVALID_CREDENTIALS = "Email ou mot de passe incorrect";
    public static final String ACCOUNT_NOT_VERIFIED = "Compte non vérifié";
    public static final String PSEUDONYM_TAKEN = "Pseudo indisponible";

    // Au-dela, le code est invalide et il faut en redemander un
    static final int MAX_VERIFICATION_ATTEMPTS = 5;

    private static final Logger logger = LoggerFactory.getLogger(AuthentificationServiceImpl.class);

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private ApplicationEventPublisher eventPublisher;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private RefreshTokenService refreshTokenService;

    private volatile String dummyPasswordHash;

    private String dummyPasswordHash() {
        if (dummyPasswordHash == null) {
            dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        }
        return dummyPasswordHash;
    }

    // ------------------- SIGNUP -------------------
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void signup(RegisterUserDto input) throws Exception {
        // Hachage calculé
        String encodedPassword = passwordEncoder.encode(input.getPassword());

        // Email déjà inscrit
        if (userRepository.existsByEmail(input.getEmail())) {
            logger.info("Signup ignored: email already registered");
            return;
        }
        // Le pseudo est public dans l'app
        if (userRepository.existsByPseudonym(input.getPseudonym())) {
            throw new IllegalArgumentException(PSEUDONYM_TAKEN);
        }

        User user = new User();
        user.setEmail(input.getEmail());
        user.setPseudonym(input.getPseudonym());
        user.setPassword(encodedPassword);
        user.setEnabled(false);
        user.setBalance(BigDecimal.valueOf(1000));
        user.setDateCreation(LocalDateTime.now());

        // Générer code de vérification
        String code = String.valueOf(new SecureRandom().nextInt(900000) + 100000);
        user.setVerificationCode(code);
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(15));
        user.setVerificationAttempts(0);

        userRepository.save(user);
        // Envoyé après le commit, en arrière-plan (AuthEmailListener)
        eventPublisher.publishEvent(new VerificationEmailEvent(user));
    }

    // ------------------- LOGIN -------------------
    @Override
    public User authenticate(LoginUserDto input) throws Exception {
        User user = userRepository.findByEmail(input.getEmail()).orElse(null);

        if (user == null) {
            passwordEncoder.matches(input.getPassword(), dummyPasswordHash());
            throw new BadCredentialsException(INVALID_CREDENTIALS);
        }

        if (!passwordEncoder.matches(input.getPassword(), user.getPassword())) {
            throw new BadCredentialsException(INVALID_CREDENTIALS);
        }

        // Révélé uniquement à qui connaît déjà le bon mot de passe
        if (!user.isEnabled()) {
            throw new DisabledException(ACCOUNT_NOT_VERIFIED);
        }
        return user;
    }

    // ------------------- VERIFY ACCOUNT -------------------
    @Override
    public void verifyUser(VerifyUserDto input) throws Exception {
        User user = userRepository.findByEmail(input.getEmail())
                .orElseThrow(() -> new Exception("Utilisateur non trouvé"));

        if (user.getVerificationCode() == null || user.getVerificationCodeExpiresAt() == null) {
            throw new Exception("Code invalide");
        }

        if (user.getVerificationCodeExpiresAt().isBefore(LocalDateTime.now())) {
            throw new Exception("Code expiré");
        }

        if (!user.getVerificationCode().equals(input.getVerificationCode())) {
            int attempts = (user.getVerificationAttempts() == null ? 0 : user.getVerificationAttempts()) + 1;
            user.setVerificationAttempts(attempts);
            // Trop d'essais : le code devient inutilisable, meme s'il etait correct
            if (attempts >= MAX_VERIFICATION_ATTEMPTS) {
                user.setVerificationCode(null);
                user.setVerificationCodeExpiresAt(null);
            }
            userRepository.save(user);
            throw new Exception("Code invalide");
        }

        user.setEnabled(true);
        user.setVerificationCode(null);
        user.setVerificationCodeExpiresAt(null);
        user.setVerificationAttempts(0);
        userRepository.save(user);
    }

    // ------------------- RESEND VERIFICATION CODE -------------------
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resendVerificationCode(String email) throws Exception {
        User user = userRepository.findByEmail(email).orElse(null);

        // Compte inconnu ou déjà vérifié : rien à envoyer, et on ne le signale pas
        if (user == null || user.isEnabled()) {
            logger.info("Resend ignored: no pending account for this email");
            return;
        }

        String code = String.valueOf(new SecureRandom().nextInt(900000) + 100000);
        user.setVerificationCode(code);
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusHours(1));
        user.setVerificationAttempts(0);
        userRepository.save(user);

        eventPublisher.publishEvent(new VerificationEmailEvent(user));
    }

    // ------------------- REFRESH TOKEN -------------------
    @Override
    public void refreshToken(HttpServletRequest request, HttpServletResponse response) throws IOException {
        RefreshTokenService.Rotation rotation = CookieUtil.read(request, CookieUtil.REFRESH_TOKEN)
                .flatMap(refreshTokenService::rotate)
                .orElse(null);

        if (rotation == null) {
            response.addHeader(HttpHeaders.SET_COOKIE, CookieUtil.deleteCookie(CookieUtil.ACCESS_TOKEN).toString());
            response.addHeader(HttpHeaders.SET_COOKIE, CookieUtil.deleteCookie(CookieUtil.REFRESH_TOKEN).toString());
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        String accessToken = jwtService.generateToken(rotation.user());
        response.addHeader(HttpHeaders.SET_COOKIE,
                CookieUtil.createAccessTokenCookie(accessToken, jwtService.getExpirationTime()).toString());
        if (rotation.newToken() != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, CookieUtil.createRefreshTokenCookie(rotation.newToken()).toString());
        }
    }

    // ------------------- FORGOT PASSWORD -------------------
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void generateResetToken(String email) throws Exception {
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            logger.info("Password reset ignored: unknown email");
            return;
        }

        String token = UUID.randomUUID().toString();
        user.setResetToken(token);
        user.setTokenExpiryDate(Instant.now().plus(1, ChronoUnit.HOURS));
        userRepository.save(user);

        eventPublisher.publishEvent(new PasswordResetEmailEvent(user.getEmail(), token));
    }

    // ------------------- RESET PASSWORD -------------------
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(String token, String newPassword) throws Exception {
        User user = userRepository.findByResetToken(token).orElseThrow(() -> new Exception("Token invalide"));

        if (user.getTokenExpiryDate().isBefore(Instant.now())) {
            throw new Exception("Token expiré");
        }
        user.setPassword(passwordEncoder.encode(newPassword));
        user.setResetToken(null);
        user.setTokenExpiryDate(null);
        userRepository.save(user);
        // Déconnecte tous les appareils
        refreshTokenService.revokeAllSessions(user.getId());
    }


    private String generateVerificationCode() {
        SecureRandom secureRandom = new SecureRandom();
        int code = secureRandom.nextInt(900000) + 100000;
        return String.valueOf(code);
    }
}
