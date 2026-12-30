package com.securepay.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.config.DemoAccounts;
import com.securepay.config.SecurePayProperties;
import com.securepay.dto.AuthDtos.AuthResponse;
import com.securepay.dto.AuthDtos.ClientInfo;
import com.securepay.dto.AuthDtos.PasskeyDto;
import com.securepay.dto.AuthDtos.PasskeyOptions;
import com.securepay.exception.ApiException;
import com.securepay.model.Alert;
import com.securepay.model.Passkey;
import com.securepay.model.User;
import com.securepay.repository.PasskeyRepository;
import com.securepay.repository.UserRepository;
import com.yubico.webauthn.AssertionRequest;
import com.yubico.webauthn.AssertionResult;
import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.FinishAssertionOptions;
import com.yubico.webauthn.FinishRegistrationOptions;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.RegistrationResult;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.StartAssertionOptions;
import com.yubico.webauthn.StartRegistrationOptions;
import com.yubico.webauthn.data.AuthenticatorSelectionCriteria;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import com.yubico.webauthn.data.ResidentKeyRequirement;
import com.yubico.webauthn.data.UserIdentity;
import com.yubico.webauthn.data.UserVerificationRequirement;
import com.yubico.webauthn.data.exception.Base64UrlException;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Passkeys (WebAuthn), next to password and two-step sign-in.
 * <ul>
 *   <li>The device must check the person (fingerprint, face or device PIN), so a passkey is two factors by itself and
 *       needs no code afterwards. The browser only uses it on this site's own address, so it cannot be phished.</li>
 *   <li>Adding one needs the account password: a stolen session cannot plant a key. The owner gets an alert.</li>
 *   <li>Every challenge is stored in the database, works once and lasts five minutes.</li>
 *   <li>Password lock-out does not apply: it stops guessing, and a key cannot be guessed.</li>
 * </ul>
 */
@Service
public class PasskeyService {

    private static final Logger log = LoggerFactory.getLogger(PasskeyService.class);
    private static final Duration TTL = Duration.ofMinutes(5);
    private static final int MAX_PER_USER = 10;

    private final PasskeyRepository passkeys;
    private final UserRepository users;
    private final AuthService auth;
    private final PasswordGuard guard;
    private final DemoAccounts demoAccounts;
    private final AlertService alerts;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SecureRandom random;
    private final Clock clock;
    private final RelyingParty site;

    public PasskeyService(PasskeyRepository passkeys, UserRepository users, AuthService auth, PasswordGuard guard,
                          DemoAccounts demoAccounts, AlertService alerts, AuditService audit, JdbcTemplate jdbc,
                          ObjectMapper json, SecureRandom random, Clock clock, SecurePayProperties props) {
        this.passkeys = passkeys;
        this.users = users;
        this.auth = auth;
        this.guard = guard;
        this.demoAccounts = demoAccounts;
        this.alerts = alerts;
        this.audit = audit;
        this.jdbc = jdbc;
        this.json = json;
        this.random = random;
        this.clock = clock;
        String url = props.appUrl().trim().replaceAll("/+$", "");
        String host = URI.create(url).getHost();
        if (host == null) throw new IllegalStateException("APP_URL must be the full address of the site, such as https://pay.example.com");
        this.site = RelyingParty.builder()
                .identity(RelyingPartyIdentity.builder().id(host).name("SecurePay").build())
                .credentialRepository(new Keys())
                .origins(Set.of(url))
                .allowOriginPort("localhost".equals(host)) // 5173 in development, 8080 for the all-in-one server
                .build();
    }

    // ------------------------------------------------------------------ managing passkeys (signed in)

    @Transactional(readOnly = true)
    public List<PasskeyDto> list(Long userId) {
        return passkeys.findByUserIdOrderByIdAsc(userId).stream().map(PasskeyDto::of).toList();
    }

    /** Step 1 of adding: checks the password and returns the options for navigator.credentials.create(). */
    @Transactional(noRollbackFor = ApiException.class)
    public PasskeyOptions startAdding(Long userId, String password) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        demoAccounts.guard(user, "add a passkey");
        guard.confirm(user, password, "Your password is incorrect");
        List<Passkey> existing = passkeys.findByUserIdOrderByIdAsc(userId);
        if (existing.size() >= MAX_PER_USER) throw ApiException.badRequest("You have " + MAX_PER_USER + " passkeys. Remove one first.");
        var options = site.startRegistration(StartRegistrationOptions.builder()
                .user(UserIdentity.builder().name(user.getEmail()).displayName(user.getFullName())
                        .id(existing.isEmpty() ? randomBytes(32) : bytes(existing.getFirst().getUserHandle())).build())
                .authenticatorSelection(AuthenticatorSelectionCriteria.builder()
                        .residentKey(ResidentKeyRequirement.REQUIRED) // the browser can offer it without an email being typed
                        .userVerification(UserVerificationRequirement.REQUIRED).build())
                .timeout(TTL.toMillis()).build());
        try {
            return new PasskeyOptions(remember(userId, options.toJson()), publicKey(options.toCredentialsCreateJson()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Step 2 of adding: checks the browser's answer and stores the public key. */
    @Transactional(noRollbackFor = ApiException.class)
    public PasskeyDto finishAdding(Long userId, String ceremony, String label, JsonNode credential) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        demoAccounts.guard(user, "add a passkey");
        RegistrationResult result;
        String handle;
        try {
            var options = PublicKeyCredentialCreationOptions.fromJson(recall(ceremony, userId)
                    .orElseThrow(() -> ApiException.badRequest("This took too long. Please try again.")));
            handle = options.getUser().getId().getBase64Url();
            result = site.finishRegistration(FinishRegistrationOptions.builder().request(options)
                    .response(PublicKeyCredential.parseRegistrationResponseJson(credential.toString())).build());
        } catch (RegistrationFailedException | IOException | IllegalArgumentException e) {
            log.info("Passkey not added for user {}: {}", userId, e.getMessage());
            throw ApiException.badRequest("Your device's answer could not be verified. Please try again.");
        }
        String name = label == null || label.isBlank() ? "Passkey" : label.trim();
        Passkey saved = passkeys.save(new Passkey(userId, handle, result.getKeyId().getId().getBase64Url(),
                result.getPublicKeyCose().getBase64Url(), result.getSignatureCount(), name, clock.instant()));
        alerts.notify(user, "PASSKEY_ADDED", Alert.Severity.WARNING, "A passkey named \"" + name
                + "\" can now sign in to your account. If this was not you, remove it under Security and change your password.", null);
        audit.log(user.getEmail(), "PASSKEY_ADDED", "user:" + userId, name);
        return PasskeyDto.of(saved);
    }

    @Transactional
    public void remove(Long userId, Long id) {
        Passkey key = passkeys.findById(id).filter(k -> k.getUserId().equals(userId))
                .orElseThrow(() -> ApiException.notFound("Passkey not found"));
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        passkeys.delete(key);
        alerts.notify(user, "PASSKEY_REMOVED", Alert.Severity.INFO, "The passkey \"" + key.getLabel() + "\" was removed.", null);
        audit.log(user.getEmail(), "PASSKEY_REMOVED", "user:" + userId, key.getLabel());
    }

    // ------------------------------------------------------------------ signing in

    /** Step 1: a challenge for navigator.credentials.get(). Names no account, so it reveals nothing about any. */
    @Transactional
    public PasskeyOptions startSignIn() {
        AssertionRequest request = site.startAssertion(StartAssertionOptions.builder()
                .userVerification(UserVerificationRequirement.REQUIRED).timeout(TTL.toMillis()).build());
        try {
            return new PasskeyOptions(remember(null, request.toJson()), publicKey(request.toCredentialsGetJson()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Step 2: checks the signature and opens a session. */
    @Transactional(noRollbackFor = ApiException.class)
    public AuthResponse finishSignIn(String ceremony, JsonNode credential, ClientInfo client) {
        AssertionResult result;
        try {
            AssertionRequest request = AssertionRequest.fromJson(recall(ceremony, null).orElseThrow(PasskeyService::refused));
            result = site.finishAssertion(FinishAssertionOptions.builder().request(request)
                    .response(PublicKeyCredential.parseAssertionResponseJson(credential.toString())).build());
        } catch (AssertionFailedException | IOException | IllegalArgumentException e) {
            log.info("Passkey sign-in refused: {}", e.getMessage());
            audit.log("anonymous", "PASSKEY_LOGIN_FAILED", null, null);
            throw refused();
        }
        Passkey key = passkeys.findByCredentialId(result.getCredential().getCredentialId().getBase64Url()).orElseThrow(PasskeyService::refused);
        User user = users.findById(key.getUserId()).orElseThrow(PasskeyService::refused);
        key.used(result.getSignatureCount(), clock.instant());
        return auth.passkeyLogin(user, client);
    }

    private static ApiException refused() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "That passkey was not accepted. Try again, or sign in with your password.");
    }

    // ------------------------------------------------------------------ challenges

    private String remember(Long userId, String request) {
        jdbc.update("DELETE FROM passkey_ceremonies WHERE expires_at < ?", clock.instant().atOffset(ZoneOffset.UTC));
        String id = randomBytes(32).getHex();
        jdbc.update("INSERT INTO passkey_ceremonies (id, user_id, request_json, expires_at) VALUES (?, ?, ?, ?)",
                id, userId, request, clock.instant().plus(TTL).atOffset(ZoneOffset.UTC));
        return id;
    }

    /** The request behind a challenge, once: of two simultaneous answers only the one that deletes the row gets it. */
    private Optional<String> recall(String id, Long userId) {
        Instant now = clock.instant();
        List<String> found = jdbc.queryForList("SELECT request_json FROM passkey_ceremonies WHERE id = ? AND expires_at > ? AND "
                        + (userId == null ? "user_id IS NULL" : "user_id = " + userId.longValue()),
                String.class, id, now.atOffset(ZoneOffset.UTC));
        if (found.isEmpty() || jdbc.update("DELETE FROM passkey_ceremonies WHERE id = ?", id) != 1) return Optional.empty();
        return Optional.of(found.getFirst());
    }

    private JsonNode publicKey(String options) throws JsonProcessingException {
        return json.readTree(options).path("publicKey");
    }

    private ByteArray randomBytes(int n) {
        byte[] b = new byte[n];
        random.nextBytes(b);
        return new ByteArray(b);
    }

    private static ByteArray bytes(String base64Url) {
        try {
            return ByteArray.fromBase64Url(base64Url);
        } catch (Base64UrlException e) {
            throw new IllegalStateException("Damaged passkey row", e);
        }
    }

    /** The library's view of the passkeys table. Its "username" is the email address. */
    private final class Keys implements CredentialRepository {

        @Override
        public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
            return users.findByEmailIgnoreCase(username).map(u -> passkeys.findByUserIdOrderByIdAsc(u.getId())).orElse(List.of()).stream()
                    .map(k -> PublicKeyCredentialDescriptor.builder().id(bytes(k.getCredentialId())).build()).collect(Collectors.toSet());
        }

        @Override
        public Optional<ByteArray> getUserHandleForUsername(String username) {
            return users.findByEmailIgnoreCase(username).map(u -> passkeys.findByUserIdOrderByIdAsc(u.getId()))
                    .filter(l -> !l.isEmpty()).map(l -> bytes(l.getFirst().getUserHandle()));
        }

        @Override
        public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
            return passkeys.findFirstByUserHandle(userHandle.getBase64Url()).flatMap(k -> users.findById(k.getUserId())).map(User::getEmail);
        }

        @Override
        public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
            return find(credentialId).filter(k -> k.getUserHandle().equals(userHandle));
        }

        @Override
        public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
            return find(credentialId).map(Set::of).orElse(Set.of());
        }

        private Optional<RegisteredCredential> find(ByteArray credentialId) {
            return passkeys.findByCredentialId(credentialId.getBase64Url()).map(k -> RegisteredCredential.builder()
                    .credentialId(credentialId).userHandle(bytes(k.getUserHandle())).publicKeyCose(bytes(k.getPublicKey()))
                    .signatureCount(k.getSignatureCount()).build());
        }
    }
}
