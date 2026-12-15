package com.nexora.nexora_crypto_api.event;

/**
 * Demande d'envoi du lien de réinitialisation, traitée après le commit de la transaction.
 */
public record PasswordResetEmailEvent(String email, String token) {

    @Override
    public String toString() {
        // Ne jamais exposer le jeton
        return "PasswordResetEmailEvent[token=***]";
    }
}
