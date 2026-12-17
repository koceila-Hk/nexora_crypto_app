package com.nexora.nexora_crypto_api.service.impl;

import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.model.dto.LoginUserDto;
import com.nexora.nexora_crypto_api.model.dto.RegisterUserDto;
import com.nexora.nexora_crypto_api.model.dto.VerifyUserDto;
import com.nexora.nexora_crypto_api.repository.UserRepository;
import com.nexora.nexora_crypto_api.service.RefreshTokenService;
import com.nexora.nexora_crypto_api.event.PasswordResetEmailEvent;
import com.nexora.nexora_crypto_api.event.VerificationEmailEvent;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthentificationServiceImplTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock // sert à créer un faux objet
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private RefreshTokenService refreshTokenService;

    @InjectMocks // sert à créer une instance réelle de la classe à tester
    private AuthentificationServiceImpl authenticationService;

    private AutoCloseable mocks;

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
    }

    @AfterEach
    void tearDown() throws Exception {
        mocks.close();
    }

    @Test
    void signup_shouldRegisterUserAndSendVerificationEmail() throws Exception {
        RegisterUserDto dto = new RegisterUserDto();
        dto.setEmail("test@example.com");
        dto.setPseudonym("testUser");
        dto.setPassword("Password123!");

        when(userRepository.existsByEmail(dto.getEmail())).thenReturn(false);
        when(userRepository.existsByPseudonym(dto.getPseudonym())).thenReturn(false);
        when(passwordEncoder.encode(dto.getPassword())).thenReturn("encodedPassword");

        authenticationService.signup(dto);

        verify(userRepository).save(any(User.class));
        verify(eventPublisher).publishEvent(any(VerificationEmailEvent.class));
    }

    @Test
    void signup_shouldSilentlyIgnoreExistingEmail() {
        RegisterUserDto dto = new RegisterUserDto();
        dto.setEmail("test@example.com");
        dto.setPseudonym("testUser");

        when(userRepository.existsByEmail(dto.getEmail())).thenReturn(true);

        assertDoesNotThrow(() -> authenticationService.signup(dto));
        // Hachage quand même calculé : même temps de réponse qu'une vraie inscription
        verify(passwordEncoder).encode(dto.getPassword());
        verify(userRepository, never()).save(any(User.class));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void signup_shouldRejectTakenPseudonym() {
        RegisterUserDto dto = new RegisterUserDto();
        dto.setEmail("new@example.com");
        dto.setPseudonym("takenPseudo");

        when(userRepository.existsByEmail(dto.getEmail())).thenReturn(false);
        when(userRepository.existsByPseudonym(dto.getPseudonym())).thenReturn(true);

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> authenticationService.signup(dto));
        assertEquals(AuthentificationServiceImpl.PSEUDONYM_TAKEN, exception.getMessage());
        verify(userRepository, never()).save(any(User.class));
    }

    private User userWithPassword(String email, boolean enabled) {
        User user = new User();
        user.setEmail(email);
        user.setPassword("hashed");
        user.setEnabled(enabled);
        return user;
    }

    private LoginUserDto login(String email, String password) {
        LoginUserDto dto = new LoginUserDto();
        dto.setEmail(email);
        dto.setPassword(password);
        return dto;
    }

    @Test
    void authenticate_shouldReturnUserIfCorrectCredentials() throws Exception {
        LoginUserDto dto = login("user@example.com", "Password123!");
        User user = userWithPassword(dto.getEmail(), true);

        when(userRepository.findByEmail(dto.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Password123!", "hashed")).thenReturn(true);

        User result = authenticationService.authenticate(dto);

        assertEquals(user.getEmail(), result.getEmail());
    }

    @Test
    void authenticate_shouldGiveGenericErrorIfUserNotFound() {
        LoginUserDto dto = login("unknown@example.com", "Password123!");

        when(userRepository.findByEmail(dto.getEmail())).thenReturn(Optional.empty());

        Exception exception = assertThrows(BadCredentialsException.class, () -> authenticationService.authenticate(dto));
        assertEquals(AuthentificationServiceImpl.INVALID_CREDENTIALS, exception.getMessage());
        // Un hachage est quand même calculé, pour que le temps de réponse ne trahisse pas l'absence de compte
        verify(passwordEncoder).matches(eq("Password123!"), any());
    }

    @Test
    void authenticate_shouldGiveSameGenericErrorIfPasswordWrong() {
        LoginUserDto dto = login("user@example.com", "WrongPass!");
        User user = userWithPassword(dto.getEmail(), true);

        when(userRepository.findByEmail(dto.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass!", "hashed")).thenReturn(false);

        Exception exception = assertThrows(BadCredentialsException.class, () -> authenticationService.authenticate(dto));
        assertEquals(AuthentificationServiceImpl.INVALID_CREDENTIALS, exception.getMessage());
    }

    @Test
    void authenticate_shouldNotRevealUnverifiedAccountWithoutCorrectPassword() {
        LoginUserDto dto = login("user@example.com", "WrongPass!");
        User user = userWithPassword(dto.getEmail(), false);

        when(userRepository.findByEmail(dto.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("WrongPass!", "hashed")).thenReturn(false);

        Exception exception = assertThrows(BadCredentialsException.class, () -> authenticationService.authenticate(dto));
        assertEquals(AuthentificationServiceImpl.INVALID_CREDENTIALS, exception.getMessage());
    }

    @Test
    void authenticate_shouldSayAccountNotVerifiedOnlyWithCorrectPassword() {
        LoginUserDto dto = login("user@example.com", "Password123!");
        User user = userWithPassword(dto.getEmail(), false);

        when(userRepository.findByEmail(dto.getEmail())).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("Password123!", "hashed")).thenReturn(true);

        Exception exception = assertThrows(DisabledException.class, () -> authenticationService.authenticate(dto));
        assertEquals(AuthentificationServiceImpl.ACCOUNT_NOT_VERIFIED, exception.getMessage());
    }

    @Test
    void verifyUser_shouldEnableAccountIfCodeIsCorrectAndNotExpired() throws Exception {
        String email = "test@example.com";
        String code = "123456";

        User user = new User();
        user.setEmail(email);
        user.setVerificationCode(code);
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(10)); // Pas expiré

        VerifyUserDto dto = new VerifyUserDto();
        dto.setEmail(email);
        dto.setVerificationCode(code);

        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));

        authenticationService.verifyUser(dto);

        assertTrue(user.isEnabled());
        assertNull(user.getVerificationCode());
        verify(userRepository).save(user);
    }

    @Test
    void verifyUser_shouldThrowExceptionIfCodeExpired() {
        String email = "test@example.com";

        User user = new User();
        user.setEmail(email);
        user.setVerificationCode("123456");
        user.setVerificationCodeExpiresAt(LocalDateTime.now().minusMinutes(1)); // Expiré

        VerifyUserDto dto = new VerifyUserDto();
        dto.setEmail(email);
        dto.setVerificationCode("123456");

        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));

        Exception exception = assertThrows(Exception.class, () -> authenticationService.verifyUser(dto));
        assertEquals("Code expiré", exception.getMessage());
    }

    @Test
    void verifyUser_shouldThrowExceptionIfCodeIncorrect() {
        String email = "test@example.com";

        User user = new User();
        user.setEmail(email);
        user.setVerificationCode("123456");
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(10));

        VerifyUserDto dto = new VerifyUserDto();
        dto.setEmail(email);
        dto.setVerificationCode("654321");

        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));

        Exception exception = assertThrows(Exception.class, () -> authenticationService.verifyUser(dto));
        assertEquals("Code invalide", exception.getMessage());
    }

    @Test
    void verifyUser_shouldCountWrongAttemptWithoutInvalidatingCode() {
        User user = new User();
        user.setEmail("test@example.com");
        user.setVerificationCode("123456");
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(10));
        user.setVerificationAttempts(0);

        VerifyUserDto dto = new VerifyUserDto();
        dto.setEmail("test@example.com");
        dto.setVerificationCode("654321");

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));

        assertThrows(Exception.class, () -> authenticationService.verifyUser(dto));
        assertEquals(1, user.getVerificationAttempts());
        assertEquals("123456", user.getVerificationCode()); // code toujours valable
        verify(userRepository).save(user);
    }

    @Test
    void verifyUser_shouldInvalidateCodeAfterTooManyAttempts() {
        User user = new User();
        user.setEmail("test@example.com");
        user.setVerificationCode("123456");
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(10));
        user.setVerificationAttempts(4); // 5e essai imminent

        VerifyUserDto dto = new VerifyUserDto();
        dto.setEmail("test@example.com");
        dto.setVerificationCode("654321");

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));

        assertThrows(Exception.class, () -> authenticationService.verifyUser(dto));
        assertEquals(5, user.getVerificationAttempts());
        assertNull(user.getVerificationCode()); // code effacé : il faut en redemander un
        assertNull(user.getVerificationCodeExpiresAt());
        verify(userRepository).save(user);
    }

    @Test
    void verifyUser_shouldResetAttemptsOnSuccess() throws Exception {
        User user = new User();
        user.setEmail("test@example.com");
        user.setVerificationCode("123456");
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(10));
        user.setVerificationAttempts(3);

        VerifyUserDto dto = new VerifyUserDto();
        dto.setEmail("test@example.com");
        dto.setVerificationCode("123456");

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(user));

        authenticationService.verifyUser(dto);

        assertTrue(user.isEnabled());
        assertEquals(0, user.getVerificationAttempts());
        verify(userRepository).save(user);
    }

    @Test
    void resendVerificationCode_shouldResetAttempts() throws Exception {
        User user = new User();
        user.setEmail("resend@example.com");
        user.setEnabled(false);
        user.setVerificationAttempts(5);

        when(userRepository.findByEmail("resend@example.com")).thenReturn(Optional.of(user));

        authenticationService.resendVerificationCode("resend@example.com");

        assertEquals(0, user.getVerificationAttempts());
        verify(userRepository).save(user);
    }

    @Test
    void resendVerificationCode_shouldGenerateAndSendNewCode() throws Exception {
        String email = "resend@example.com";
        User user = new User();
        user.setEmail(email);
        user.setEnabled(false);

        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));

        authenticationService.resendVerificationCode(email);

        assertNotNull(user.getVerificationCode());
        assertNotNull(user.getVerificationCodeExpiresAt());
        verify(userRepository).save(user);
        verify(eventPublisher).publishEvent(new VerificationEmailEvent(user));
    }

    @Test
    void resendVerificationCode_shouldSilentlyIgnoreVerifiedAccount() {
        String email = "verified@example.com";
        User user = new User();
        user.setEmail(email);
        user.setEnabled(true); // déjà vérifié

        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));

        assertDoesNotThrow(() -> authenticationService.resendVerificationCode(email));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void resendVerificationCode_shouldSilentlyIgnoreUnknownEmail() {
        String email = "unknown@example.com";
        when(userRepository.findByEmail(email)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> authenticationService.resendVerificationCode(email));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void generateResetToken_shouldSilentlyIgnoreUnknownEmail() {
        String email = "unknown@example.com";
        when(userRepository.findByEmail(email)).thenReturn(Optional.empty());

        assertDoesNotThrow(() -> authenticationService.generateResetToken(email));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
        verify(userRepository, never()).save(any(User.class));
    }

    @Test
    void generateResetToken_shouldSendEmailForKnownUser() throws Exception {
        String email = "user@example.com";
        User user = new User();
        user.setEmail(email);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));

        authenticationService.generateResetToken(email);

        assertNotNull(user.getResetToken());
        verify(userRepository).save(user);
        verify(eventPublisher).publishEvent(argThat((Object e) ->
                e instanceof PasswordResetEmailEvent reset
                        && reset.email().equals(email)
                        && reset.token().equals(user.getResetToken())));
    }

    @Test
    void resetPassword_shouldUpdatePasswordIfTokenValidAndNotExpired() throws Exception {
        String token = "resettoken";
        User user = new User();
        user.setId(1L);
        user.setResetToken(token);
        user.setTokenExpiryDate(Instant.now().plusSeconds(3600));

        when(userRepository.findByResetToken(token)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("NewPass123!")).thenReturn("hashedPassword");

        authenticationService.resetPassword(token, "NewPass123!");

        assertNull(user.getResetToken());
        assertNull(user.getTokenExpiryDate());
        verify(userRepository).save(user);
        verify(refreshTokenService).revokeAllSessions(1L);
    }

    @Test
    void resetPassword_shouldThrowExceptionIfTokenExpired() {
        String token = "expiredtoken";
        User user = new User();
        user.setResetToken(token);
        user.setTokenExpiryDate(Instant.now().minusSeconds(1)); // expiré

        when(userRepository.findByResetToken(token)).thenReturn(Optional.of(user));

        Exception exception = assertThrows(Exception.class, () -> authenticationService.resetPassword(token, "NewPassword!"));
        assertEquals("Token expiré", exception.getMessage());
    }

}
