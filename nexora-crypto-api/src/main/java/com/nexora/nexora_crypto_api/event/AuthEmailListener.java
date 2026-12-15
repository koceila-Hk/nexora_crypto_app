package com.nexora.nexora_crypto_api.event;

import com.nexora.nexora_crypto_api.utils.EmailService;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Envoie les emails d'authentification en arrière-plan, une fois les données enregistrées :
 * - un email n'est jamais envoyé pour une transaction annulée ;
 * - un SMTP lent ou en panne ne bloque pas la requête HTTP ;
 * - le temps de réponse ne révèle plus si un compte existe.
 */
@Component
public class AuthEmailListener {

    private final EmailService emailService;

    public AuthEmailListener(EmailService emailService) {
        this.emailService = emailService;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onVerificationEmail(VerificationEmailEvent event) {
        emailService.sendVerificationEmail(event.user());
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPasswordResetEmail(PasswordResetEmailEvent event) {
        emailService.sendResetPasswordEmail(event.email(), event.token());
    }
}
