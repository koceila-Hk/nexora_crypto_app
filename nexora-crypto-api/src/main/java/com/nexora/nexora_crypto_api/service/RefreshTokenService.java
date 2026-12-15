package com.nexora.nexora_crypto_api.service;

import com.nexora.nexora_crypto_api.model.User;

import java.util.Optional;

public interface RefreshTokenService {

    String createSession(User user);

//   Échange un refresh token contre un nouveau vide si le token est refusé
    Optional<Rotation> rotate(String token);

    void revokeSession(String token);

    void revokeAllSessions(Long userId);

//    newToken est null si un échange vient d'avoir lieu : le navigateur a déjà reçu le nouveau token
    record Rotation(User user, String newToken) {
        @Override
        public String toString() {
            return "Rotation[userId=" + user.getId() + "]";
        }
    }
}
