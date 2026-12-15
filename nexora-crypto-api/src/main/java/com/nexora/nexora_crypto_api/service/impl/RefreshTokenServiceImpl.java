package com.nexora.nexora_crypto_api.service.impl;

import com.nexora.nexora_crypto_api.model.RefreshToken;
import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.repository.RefreshTokenRepository;
import com.nexora.nexora_crypto_api.repository.UserRepository;
import com.nexora.nexora_crypto_api.security.JwtService;
import com.nexora.nexora_crypto_api.service.RefreshTokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class RefreshTokenServiceImpl implements RefreshTokenService {

    // Deux onglets peuvent envoyer le même token en même temps
    private static final Duration REUSE_TOLERANCE = Duration.ofSeconds(10);

    private static final Logger logger = LoggerFactory.getLogger(RefreshTokenServiceImpl.class);

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtService jwtService;

    public RefreshTokenServiceImpl(RefreshTokenRepository refreshTokenRepository,
                                   UserRepository userRepository,
                                   JwtService jwtService) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
    }

    @Override
    @Transactional
    public String createSession(User user) {
        Instant now = Instant.now();
        refreshTokenRepository.deleteExpiredByUser(user.getId(), now);
        return issue(user, UUID.randomUUID().toString(), now.plusMillis(jwtService.getRefreshExpirationTime()));
    }

    @Override
    @Transactional
    public Optional<Rotation> rotate(String token) {
        RefreshToken current = refreshTokenRepository.findByTokenHashForUpdate(hash(token)).orElse(null);
        Instant now = Instant.now();
        if (current == null || current.getExpiresAt().isBefore(now)) {
            return Optional.empty();
        }

        User user = userRepository.findById(current.getUserId()).filter(User::isEnabled).orElse(null);
        if (user == null) {
            return Optional.empty();
        }

        if (current.getUsedAt() != null) {
            if (current.getUsedAt().plus(REUSE_TOLERANCE).isAfter(now)) {
                return Optional.of(new Rotation(user, null));
            }
            // Ancien token rejoué : probablement volé, on ferme la session
            logger.warn("Refresh token reuse detected, session revoked for user id {}", user.getId());
            refreshTokenRepository.deleteSession(current.getSessionId());
            return Optional.empty();
        }

        current.setUsedAt(now);
        // Même date de fin : la session ne se prolonge pas indéfiniment
        return Optional.of(new Rotation(user, issue(user, current.getSessionId(), current.getExpiresAt())));
    }

    @Override
    @Transactional
    public void revokeSession(String token) {
        refreshTokenRepository.findByTokenHashForUpdate(hash(token))
                .ifPresent(t -> refreshTokenRepository.deleteSession(t.getSessionId()));
    }

    @Override
    @Transactional
    public void revokeAllSessions(Long userId) {
        refreshTokenRepository.deleteAllByUser(userId);
    }

    private String issue(User user, String sessionId, Instant expiresAt) {
        String token = jwtService.generateRefreshToken(user);
        refreshTokenRepository.save(new RefreshToken(hash(token), user.getId(), sessionId, expiresAt));
        return token;
    }

    // SHA-256 suffit : le token est signé et imprévisible, contrairement à un mot de passe
    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
