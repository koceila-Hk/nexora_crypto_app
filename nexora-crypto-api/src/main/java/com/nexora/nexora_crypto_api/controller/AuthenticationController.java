package com.nexora.nexora_crypto_api.controller;



import com.nexora.nexora_crypto_api.model.dto.LoginUserDto;
import com.nexora.nexora_crypto_api.model.dto.RegisterUserDto;
import com.nexora.nexora_crypto_api.model.dto.VerifyUserDto;
import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.security.JwtService;
import com.nexora.nexora_crypto_api.service.AuthenticationService;
import com.nexora.nexora_crypto_api.service.RefreshTokenService;
import com.nexora.nexora_crypto_api.service.impl.AuthentificationServiceImpl;
import com.nexora.nexora_crypto_api.utils.CookieUtil;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

@RequestMapping("/api/auth")
@RestController
public class AuthenticationController {

    @Autowired
    private JwtService jwtService;
    @Autowired
    private AuthenticationService authenticationService;
    @Autowired
    private RefreshTokenService refreshTokenService;

    private static final String MESSAGE = "message";
    private static final String ERROR = "error";
    static final String RESET_REQUEST_MESSAGE = "Si un compte existe pour cette adresse, un email de réinitialisation a été envoyé";

    private static final Logger logger = LoggerFactory.getLogger(AuthenticationController.class);

    /**
     * Register a new user account
     * @return success message if registration is ok
     */
    @PostMapping("/signup")
    public ResponseEntity<Map<String, String>> register(@RequestBody RegisterUserDto registerUserDto) {
        try {
            authenticationService.signup(registerUserDto);

            logger.info("Signup processed");

            // Même réponse que l'email soit nouveau ou déjà inscrit
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(MESSAGE, "Registration successfully"));
        } catch (IllegalArgumentException e) {
            logger.info("Signup refused: pseudonym already taken");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(ERROR, e.getMessage()));
        } catch (Exception e) {
            logger.error("Signup failed", e);
            return ResponseEntity.badRequest().body(Map.of(ERROR, "Inscription impossible pour le moment"));
        }
    }

    /**
     *  Auth a user and return jwt and refreshToken as cookies
     * @return success message with token in cookies
     */
    @PostMapping("/login")
    public ResponseEntity<Map<String, String>> authenticate(@RequestBody LoginUserDto loginUserDto) {
        try {
            User authenticatedUser = authenticationService.authenticate(loginUserDto);
            String accessToken = jwtService.generateToken(authenticatedUser);
            String refreshToken = refreshTokenService.createSession(authenticatedUser);

            ResponseCookie accessCookie = CookieUtil.createAccessTokenCookie(accessToken, jwtService.getExpirationTime());
            ResponseCookie refreshCookie = CookieUtil.createRefreshTokenCookie(refreshToken);

            logger.info("Login successful for user id {}", authenticatedUser.getId());

            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, accessCookie.toString(), refreshCookie.toString())
                    .body(Map.of(MESSAGE, "Connexion réussie"));
        } catch (DisabledException e) {
            // Mot de passe correct mais compte non vérifié
            logger.info("Login refused: account not verified");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(ERROR, AuthentificationServiceImpl.ACCOUNT_NOT_VERIFIED));
        } catch (BadCredentialsException e) {
            logger.warn("Login failed: invalid credentials");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of(ERROR, AuthentificationServiceImpl.INVALID_CREDENTIALS));
        } catch (Exception e) {
            // Panne du serveur
            logger.error("Login failed: internal error", e);
            return ResponseEntity.internalServerError().body(Map.of(ERROR, "Connexion impossible pour le moment"));
        }
    }

    // Verify user's account with verification code
    @PostMapping("/verify")
    public ResponseEntity<Map<String, String>> verifyUser(@RequestBody VerifyUserDto verifyUserDto) {
        try {
            authenticationService.verifyUser(verifyUserDto);
            logger.info("Account verification successful");
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(MESSAGE,"Account verified successfully"));
        } catch (Exception e) {
            logger.warn("Account verification failed");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(ERROR, "Not authenticate"));
        }
    }

    // Resend email verification code to the user
    @PostMapping("/resend")
    public ResponseEntity<Map<String, String>> resendVerificationCode(@RequestParam String email) {
        // Toujours la même réponse : ne révèle pas si le compte existe ou est déjà vérifié
        try {
            authenticationService.resendVerificationCode(email);
            logger.info("Resend verification code processed");
        } catch (Exception e) {
            logger.warn("Resend verification code failed", e);
        }
        return ResponseEntity.ok(Map.of(MESSAGE, "Verification code sent"));
    }

    // Refresh accessToken useing refreshToken cookie
    @PostMapping("/refresh-token")
    public void refreshToken(HttpServletRequest request, HttpServletResponse response) throws IOException {
        authenticationService.refreshToken(request, response);
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String, String>> forgotPassword(@RequestParam String email) {
        // Toujours la même réponse : ne révèle pas si l'email a un compte
        try {
            authenticationService.generateResetToken(email);
            logger.info("Reset password request processed");
        } catch (Exception e) {
            logger.warn("Reset password request failed", e);
        }
        return ResponseEntity.ok(Map.of(MESSAGE, RESET_REQUEST_MESSAGE));
    }

    // reset password using reset token
    @PostMapping("/reset-password")
    public ResponseEntity<Map<String, String>> resetPassword(@RequestBody Map<String, String> body) {
        try {
            String token = body.get("token");
            String newPassword = body.get("newPassword");
            authenticationService.resetPassword(token, newPassword);
            logger.info("Password reset successful");
            return ResponseEntity.ok(Map.of(MESSAGE, "Mot de passe réinitialisé avec succès"));
        } catch (Exception e) {
            logger.warn("password reset failed: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of(ERROR, e.getMessage()));
        }
    }

}