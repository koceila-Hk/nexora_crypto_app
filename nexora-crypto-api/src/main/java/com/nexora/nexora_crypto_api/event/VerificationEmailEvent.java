package com.nexora.nexora_crypto_api.event;

import com.nexora.nexora_crypto_api.model.User;

/**
 * Demande d'envoi du code de vérification, traitée après le commit de la transaction.
 */
public record VerificationEmailEvent(User user) {
}
