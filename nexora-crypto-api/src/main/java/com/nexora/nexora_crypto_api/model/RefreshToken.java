package com.nexora.nexora_crypto_api.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "refresh_tokens", indexes = {
        @Index(name = "idx_refresh_tokens_user", columnList = "user_id"),
        @Index(name = "idx_refresh_tokens_session", columnList = "session_id")
})
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "refresh_token_id")
    private Long id;

    @Column(name = "token_hash", length = 64, nullable = false, unique = true)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    // Commun à tous les tokens issus d'une même connexion
    @Column(name = "session_id", length = 36, nullable = false)
    private String sessionId;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    // Null tant que le token n'a pas été échangé
    @Column(name = "used_at")
    private Instant usedAt;

    public RefreshToken(String tokenHash, Long userId, String sessionId, Instant expiresAt) {
        this.tokenHash = tokenHash;
        this.userId = userId;
        this.sessionId = sessionId;
        this.expiresAt = expiresAt;
    }
}
