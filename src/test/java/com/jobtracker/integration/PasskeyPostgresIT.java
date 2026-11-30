package com.jobtracker.integration;

import com.jobtracker.dto.auth.AuthResponse;
import com.jobtracker.dto.auth.RegisterRequest;
import com.jobtracker.entity.WebAuthnChallenge;
import com.jobtracker.entity.WebAuthnCredential;
import com.jobtracker.entity.enums.WebAuthnChallengeType;
import com.jobtracker.repository.WebAuthnChallengeRepository;
import com.jobtracker.repository.WebAuthnCredentialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression for #116: passkey flows against a real PostgreSQL schema built by the production Flyway chain
 * (not Hibernate DDL), validated by Hibernate. Uses a software ES256 authenticator for full ceremonies.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.flyway.enabled=true",
                "spring.flyway.locations=classpath:db/migration/postgresql",
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.PostgreSQLDialect",
                "spring.jpa.defer-datasource-initialization=false",
                "spring.sql.init.mode=never"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasskeyPostgresIT {

    private static final String ORIGIN = "http://localhost:5173";
    private static final String RP_ID = "localhost";
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64URL_DECODER = Base64.getUrlDecoder();

    private static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg18").asCompatibleSubstituteFor("postgres"));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;
    @Autowired private WebAuthnCredentialRepository credentialRepository;
    @Autowired private WebAuthnChallengeRepository challengeRepository;

    @BeforeEach
    void cleanChallenges() {
        jdbc.update("DELETE FROM webauthn_challenges");
    }

    @Test
    void migratedSchema_storesPasskeyColumnsAsPlainText() {
        List<String> types = jdbc.queryForList("""
                SELECT table_name || '.' || column_name || ':' || data_type FROM information_schema.columns
                WHERE (table_name = 'webauthn_credentials' AND column_name = 'public_key_cose')
                   OR (table_name = 'webauthn_challenges' AND column_name = 'request_json')
                ORDER BY 1""", String.class);
        assertThat(types).containsExactly(
                "webauthn_challenges.request_json:text",
                "webauthn_credentials.public_key_cose:text");
    }

    @Test
    void textRowsInsertedLikeTheMigration_roundTripThroughJpa() throws Exception {
        TestUser user = registerUser();
        String cose = B64URL.encodeToString(coseKey((ECPublicKey) newKeyPair().getPublic()));
        String credentialId = B64URL.encodeToString(randomBytes(32));
        UUID credentialRowId = insertCredentialRow(user, credentialId, cose, 7);
        String requestJson = representativeChallengeJson();
        UUID challengeRowId = insertChallengeRow(user.id(), requestJson, LocalDateTime.now().plusMinutes(5));

        tx.executeWithoutResult(status -> {
            WebAuthnCredential credential = credentialRepository.findById(credentialRowId).orElseThrow();
            assertThat(credential.getPublicKeyCose()).isEqualTo(cose);
            assertThat(credential.getSignCount()).isEqualTo(7);
            WebAuthnChallenge challenge = challengeRepository.findById(challengeRowId).orElseThrow();
            assertThat(challenge.getRequestJson()).isEqualTo(requestJson);
        });

        WebAuthnChallenge saved = tx.execute(status -> {
            WebAuthnChallenge challenge = new WebAuthnChallenge();
            challenge.setType(WebAuthnChallengeType.AUTHENTICATION);
            challenge.setRequestJson(requestJson);
            challenge.setChallenge("c");
            challenge.setExpiresAt(LocalDateTime.now().plusMinutes(5));
            return challengeRepository.save(challenge);
        });
        assertThat(jdbc.queryForObject("SELECT request_json FROM webauthn_challenges WHERE id = ?", String.class, saved.getId()))
                .isEqualTo(requestJson);
    }

    @Test
    void registerOptions_withExistingCredential_excludesIt() throws Exception {
        TestUser user = registerUser();
        String credentialId = B64URL.encodeToString(randomBytes(32));
        insertCredentialRow(user, credentialId, B64URL.encodeToString(coseKey((ECPublicKey) newKeyPair().getPublic())), 0);

        mockMvc.perform(post("/api/v1/auth/passkey/register/options")
                        .header("Authorization", "Bearer " + user.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publicKey.excludeCredentials[0].id").value(credentialId));
    }

    @Test
    void loginOptions_withExpiredChallengesPersisted_succeedsAndPurgesOnlyExpired() throws Exception {
        TestUser user = registerUser();
        UUID expired = insertChallengeRow(user.id(), representativeChallengeJson(), LocalDateTime.now().minusMinutes(10));
        UUID expiredAnonymous = insertChallengeRow(null, representativeChallengeJson(), LocalDateTime.now().minusMinutes(10));
        UUID live = insertChallengeRow(user.id(), representativeChallengeJson(), LocalDateTime.now().plusMinutes(5));

        mockMvc.perform(post("/api/v1/auth/passkey/login/options")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challengeId").isNotEmpty());

        assertThat(challengeRepository.existsById(expired)).isFalse();
        assertThat(challengeRepository.existsById(expiredAnonymous)).isFalse();
        assertThat(challengeRepository.existsById(live)).isTrue();
    }

    @Test
    void fullCeremony_registerTwoPasskeysThenLoginWithTheFirst() throws Exception {
        TestUser user = registerUser();
        SoftwareAuthenticator first = new SoftwareAuthenticator();
        SoftwareAuthenticator second = new SoftwareAuthenticator();

        registerPasskey(user, first);
        registerPasskey(user, second);

        assertThat(credentialRepository.findByCredentialId(first.credentialIdB64())).isPresent();
        assertThat(credentialRepository.findByCredentialId(second.credentialIdB64())).isPresent();
        mockMvc.perform(get("/api/v1/auth/passkey/me").header("Authorization", "Bearer " + user.token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPasskeys").value(true));

        insertChallengeRow(user.id(), representativeChallengeJson(), LocalDateTime.now().minusMinutes(10));
        LoginOptions options = loginOptions();
        String assertion = first.assertion(options.challenge(), user.id(), 5);

        mockMvc.perform(post("/api/v1/auth/passkey/login/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(options.challengeId(), assertion)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());

        assertThat(signCount(first.credentialIdB64())).isEqualTo(5);

        mockMvc.perform(post("/api/v1/auth/passkey/login/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(options.challengeId(), assertion)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void loginVerify_rejectsExpiredChallengeInvalidSignatureAndCounterRegression() throws Exception {
        TestUser user = registerUser();
        SoftwareAuthenticator authenticator = new SoftwareAuthenticator();
        registerPasskey(user, authenticator);

        LoginOptions expired = loginOptions();
        jdbc.update("UPDATE webauthn_challenges SET expires_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.now().minusMinutes(1)), expired.challengeId());
        mockMvc.perform(post("/api/v1/auth/passkey/login/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(expired.challengeId(), authenticator.assertion(expired.challenge(), user.id(), 1))))
                .andExpect(status().isBadRequest());

        LoginOptions forged = loginOptions();
        SoftwareAuthenticator impostor = authenticator.withDifferentKey();
        mockMvc.perform(post("/api/v1/auth/passkey/login/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(forged.challengeId(), impostor.assertion(forged.challenge(), user.id(), 2))))
                .andExpect(status().isUnauthorized());

        LoginOptions ok = loginOptions();
        mockMvc.perform(post("/api/v1/auth/passkey/login/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(ok.challengeId(), authenticator.assertion(ok.challenge(), user.id(), 10))))
                .andExpect(status().isOk());

        LoginOptions cloned = loginOptions();
        mockMvc.perform(post("/api/v1/auth/passkey/login/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(cloned.challengeId(), authenticator.assertion(cloned.challenge(), user.id(), 3))))
                .andExpect(status().isUnauthorized());
        assertThat(signCount(authenticator.credentialIdB64())).isEqualTo(10);
    }

    @Test
    void registerVerify_rejectsChallengeOfAnotherUser() throws Exception {
        TestUser owner = registerUser();
        TestUser attacker = registerUser();
        JsonNode options = registerOptions(owner);

        String attestation = new SoftwareAuthenticator().attestation(options.at("/publicKey/challenge").asText());
        mockMvc.perform(post("/api/v1/auth/passkey/register/verify")
                        .header("Authorization", "Bearer " + attacker.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(UUID.fromString(options.get("challengeId").asText()), attestation)))
                .andExpect(status().isUnauthorized());
    }

    private void registerPasskey(TestUser user, SoftwareAuthenticator authenticator) throws Exception {
        JsonNode options = registerOptions(user);
        String attestation = authenticator.attestation(options.at("/publicKey/challenge").asText());
        mockMvc.perform(post("/api/v1/auth/passkey/register/verify")
                        .header("Authorization", "Bearer " + user.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(UUID.fromString(options.get("challengeId").asText()), attestation)))
                .andExpect(status().isOk());
    }

    private JsonNode registerOptions(TestUser user) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/passkey/register/options")
                        .header("Authorization", "Bearer " + user.token()))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private LoginOptions loginOptions() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/passkey/login/options")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return new LoginOptions(UUID.fromString(body.get("challengeId").asText()), body.at("/publicKey/challenge").asText());
    }

    private String verifyBody(UUID challengeId, String credentialJson) {
        return "{\"challengeId\":\"" + challengeId + "\",\"credential\":" + credentialJson + "}";
    }

    private long signCount(String credentialId) {
        return jdbc.queryForObject("SELECT sign_count FROM webauthn_credentials WHERE credential_id = ?", Long.class, credentialId);
    }

    private TestUser registerUser() throws Exception {
        String email = "passkey-" + UUID.randomUUID() + "@example.com";
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegisterRequest("Passkey User", email, "pass1234", "pass1234", true))))
                .andExpect(status().isCreated())
                .andReturn();
        AuthResponse auth = objectMapper.readValue(result.getResponse().getContentAsString(), AuthResponse.class);
        UUID id = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        return new TestUser(id, auth.accessToken());
    }

    private UUID insertCredentialRow(TestUser user, String credentialId, String cose, long signCount) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("""
                INSERT INTO webauthn_credentials (id, user_id, credential_id, public_key_cose, sign_count, transports, user_handle, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'internal,hybrid', ?, ?, ?)""",
                id, user.id(), credentialId, cose, signCount, B64URL.encodeToString(uuidBytes(user.id())), now, now);
        return id;
    }

    private UUID insertChallengeRow(UUID userId, String requestJson, LocalDateTime expiresAt) {
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        jdbc.update("""
                INSERT INTO webauthn_challenges (id, user_id, type, request_json, challenge, used, expires_at, created_at, updated_at)
                VALUES (?, ?, 'AUTHENTICATION', ?, ?, false, ?, ?, ?)""",
                id, userId, requestJson, B64URL.encodeToString(randomBytes(32)), Timestamp.valueOf(expiresAt), now, now);
        return id;
    }

    private String representativeChallengeJson() {
        StringBuilder allow = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            if (i > 0) allow.append(',');
            allow.append("{\"type\":\"public-key\",\"id\":\"").append(B64URL.encodeToString(randomBytes(64))).append("\",\"transports\":[\"internal\",\"hybrid\"]}");
        }
        return "{\"publicKeyCredentialRequestOptions\":{\"challenge\":\"" + B64URL.encodeToString(randomBytes(32))
                + "\",\"timeout\":300000,\"rpId\":\"localhost\",\"allowCredentials\":[" + allow
                + "],\"userVerification\":\"preferred\",\"extensions\":{}},\"username\":\"someone@example.com\"}";
    }

    private static byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static byte[] uuidBytes(UUID uuid) {
        return ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array();
    }

    private static KeyPair newKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static byte[] coseKey(ECPublicKey key) {
        Map<Object, Object> cose = new LinkedHashMap<>();
        cose.put(1, 2);
        cose.put(3, -7);
        cose.put(-1, 1);
        cose.put(-2, unsigned32(key.getW().getAffineX().toByteArray()));
        cose.put(-3, unsigned32(key.getW().getAffineY().toByteArray()));
        return Cbor.encode(cose);
    }

    private static byte[] unsigned32(byte[] value) {
        byte[] out = new byte[32];
        int copy = Math.min(32, value.length);
        System.arraycopy(value, value.length - copy, out, 32 - copy, copy);
        return out;
    }

    private record TestUser(UUID id, String token) {}

    private record LoginOptions(UUID challengeId, String challenge) {}

    /** Minimal platform authenticator: ES256, "none" attestation, UP+UV flags. */
    private static final class SoftwareAuthenticator {
        private final byte[] credentialId;
        private final KeyPair keyPair;

        SoftwareAuthenticator() throws Exception {
            this(randomBytes(32), newKeyPair());
        }

        private SoftwareAuthenticator(byte[] credentialId, KeyPair keyPair) {
            this.credentialId = credentialId;
            this.keyPair = keyPair;
        }

        SoftwareAuthenticator withDifferentKey() throws Exception {
            return new SoftwareAuthenticator(credentialId, newKeyPair());
        }

        String credentialIdB64() {
            return B64URL.encodeToString(credentialId);
        }

        String attestation(String challenge) throws Exception {
            byte[] clientData = clientData("webauthn.create", challenge);
            ByteArrayOutputStream authData = new ByteArrayOutputStream();
            authData.write(sha256(RP_ID.getBytes(StandardCharsets.UTF_8)));
            authData.write(0x45);
            authData.write(ByteBuffer.allocate(4).putInt(0).array());
            authData.write(new byte[16]);
            authData.write(ByteBuffer.allocate(2).putShort((short) credentialId.length).array());
            authData.write(credentialId);
            authData.write(coseKey((ECPublicKey) keyPair.getPublic()));

            Map<Object, Object> attestationObject = new LinkedHashMap<>();
            attestationObject.put("fmt", "none");
            attestationObject.put("attStmt", Map.of());
            attestationObject.put("authData", authData.toByteArray());

            return "{\"type\":\"public-key\",\"id\":\"" + credentialIdB64() + "\",\"rawId\":\"" + credentialIdB64()
                    + "\",\"response\":{\"clientDataJSON\":\"" + B64URL.encodeToString(clientData)
                    + "\",\"attestationObject\":\"" + B64URL.encodeToString(Cbor.encode(attestationObject))
                    + "\",\"transports\":[\"internal\"]},\"clientExtensionResults\":{}}";
        }

        String assertion(String challenge, UUID userId, int signCount) throws Exception {
            byte[] clientData = clientData("webauthn.get", challenge);
            byte[] authData = ByteBuffer.allocate(37)
                    .put(sha256(RP_ID.getBytes(StandardCharsets.UTF_8)))
                    .put((byte) 0x05)
                    .putInt(signCount)
                    .array();
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(keyPair.getPrivate());
            signer.update(authData);
            signer.update(sha256(clientData));

            return "{\"type\":\"public-key\",\"id\":\"" + credentialIdB64() + "\",\"rawId\":\"" + credentialIdB64()
                    + "\",\"response\":{\"clientDataJSON\":\"" + B64URL.encodeToString(clientData)
                    + "\",\"authenticatorData\":\"" + B64URL.encodeToString(authData)
                    + "\",\"signature\":\"" + B64URL.encodeToString(signer.sign())
                    + "\",\"userHandle\":\"" + B64URL.encodeToString(uuidBytes(userId))
                    + "\"},\"clientExtensionResults\":{}}";
        }

        private static byte[] clientData(String type, String challenge) {
            B64URL_DECODER.decode(challenge);
            return ("{\"type\":\"" + type + "\",\"challenge\":\"" + challenge + "\",\"origin\":\"" + ORIGIN
                    + "\",\"crossOrigin\":false}").getBytes(StandardCharsets.UTF_8);
        }

        private static byte[] sha256(byte[] input) throws Exception {
            return MessageDigest.getInstance("SHA-256").digest(input);
        }
    }

    /** Just enough CBOR (RFC 8949) for COSE keys and "none" attestation objects. */
    private static final class Cbor {
        static byte[] encode(Object value) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            write(out, value);
            return out.toByteArray();
        }

        private static void write(ByteArrayOutputStream out, Object value) {
            switch (value) {
                case Integer i when i >= 0 -> head(out, 0, i);
                case Integer i -> head(out, 1, -1L - i);
                case byte[] bytes -> {
                    head(out, 2, bytes.length);
                    out.writeBytes(bytes);
                }
                case String s -> {
                    byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
                    head(out, 3, utf8.length);
                    out.writeBytes(utf8);
                }
                case Map<?, ?> map -> {
                    head(out, 5, map.size());
                    map.forEach((k, v) -> {
                        write(out, k);
                        write(out, v);
                    });
                }
                default -> throw new IllegalArgumentException("Unsupported CBOR value " + value.getClass());
            }
        }

        private static void head(ByteArrayOutputStream out, int major, long length) {
            int prefix = major << 5;
            if (length < 24) {
                out.write(prefix | (int) length);
            } else if (length < 256) {
                out.write(prefix | 24);
                out.write((int) length);
            } else {
                out.write(prefix | 25);
                out.write((int) (length >> 8));
                out.write((int) length);
            }
        }
    }
}
