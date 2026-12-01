package app.resourcehub.platform.business.utils;

import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PlatformJwtUtils {

    private static final String HEADER_JSON = "{\"alg\":\"EdDSA\",\"typ\":\"JWT\"}";
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private PlatformJwtUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static KeyPair generateEd25519KeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            return generator.generateKeyPair();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Ed25519 algorithm not available", ex);
        }
    }

    public static String signAccessToken(
        ActorContext actor,
        Instant issuedAt,
        Instant expiresAt,
        PrivateKey privateKey
    ) {
        if (actor == null || issuedAt == null || expiresAt == null || privateKey == null) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "JWT signing parameters must not be null"
            );
        }
        StringBuilder payload = new StringBuilder("{");
        appendJsonStringField(payload, "sub", actor.userId().toString(), false);
        appendJsonStringField(payload, "type", actor.actorType().name(), true);
        appendJsonStringField(payload, "role", actor.actorRole(), true);
        appendJsonStringField(payload, "scope", actor.operationalScope().name(), true);
        appendJsonNumberField(payload, "iat", issuedAt.getEpochSecond(), true);
        appendJsonNumberField(payload, "exp", expiresAt.getEpochSecond(), true);
        appendJsonStringField(payload, "jti", UuidV7Utils.generate().toString(), true);
        payload.append("}");

        String encodedHeader = URL_ENCODER.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
        String encodedPayload = URL_ENCODER.encodeToString(payload.toString().getBytes(StandardCharsets.UTF_8));
        String signingInput = encodedHeader + "." + encodedPayload;
        try {
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(signingInput.getBytes(StandardCharsets.UTF_8));
            String signature = URL_ENCODER.encodeToString(signer.sign());
            return signingInput + "." + signature;
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to sign EdDSA JWT", ex);
        }
    }

    public static ActorContext verifyAndParse(String accessToken, PublicKey publicKey, Instant now) {
        if (accessToken == null || accessToken.isBlank() || publicKey == null || now == null) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Missing or blank access token");
        }
        String[] parts = accessToken.split("\\.");
        if (parts.length != 3) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Malformed JWT structure");
        }
        String signingInput = parts[0] + "." + parts[1];
        try {
            byte[] sigBytes = URL_DECODER.decode(parts[2]);
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(signingInput.getBytes(StandardCharsets.UTF_8));
            if (!verifier.verify(sigBytes)) {
                throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Invalid JWT signature");
            }
        } catch (IllegalArgumentException | GeneralSecurityException ex) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Invalid JWT signature");
        }

        try {
            String headerJson = new String(URL_DECODER.decode(parts[0]), StandardCharsets.UTF_8);
            Map<String, String> header = parseFlatJson(headerJson);
            if (!"EdDSA".equals(header.get("alg"))) {
                throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Unsupported JWT algorithm");
            }
            String payloadJson = new String(URL_DECODER.decode(parts[1]), StandardCharsets.UTF_8);
            Map<String, String> claims = parseFlatJson(payloadJson);

            long expEpoch = Long.parseLong(requireClaim(claims, "exp"));
            if (!Instant.ofEpochSecond(expEpoch).isAfter(now)) {
                throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "JWT expired");
            }

            UUID userId = UUID.fromString(requireClaim(claims, "sub"));
            ActorType actorType = ActorType.valueOf(requireClaim(claims, "type"));
            String actorRole = requireClaim(claims, "role");
            OperationalScope scope = OperationalScope.valueOf(requireClaim(claims, "scope"));
            return new ActorContext(userId, null, actorType, actorRole, scope, null, Set.of());
        } catch (PlatformBusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Invalid JWT claims");
        }
    }

    private static String requireClaim(Map<String, String> claims, String key) {
        String value = claims.get(key);
        if (value == null || value.isBlank()) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Missing JWT claim " + key);
        }
        return value;
    }

    private static Map<String, String> parseFlatJson(String json) {
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new IllegalArgumentException("Not a JSON object");
        }
        String body = trimmed.substring(1, trimmed.length() - 1).trim();
        Map<String, String> map = new LinkedHashMap<>();
        if (body.isEmpty()) {
            return map;
        }
        int idx = 0;
        while (idx < body.length()) {
            while (idx < body.length() && (body.charAt(idx) == ' ' || body.charAt(idx) == ',')) {
                idx++;
            }
            if (idx >= body.length() || body.charAt(idx) != '"') {
                throw new IllegalArgumentException("Expected key quote");
            }
            int keyEnd = body.indexOf('"', idx + 1);
            String key = body.substring(idx + 1, keyEnd);
            int colon = body.indexOf(':', keyEnd + 1);
            int valStart = colon + 1;
            while (valStart < body.length() && body.charAt(valStart) == ' ') {
                valStart++;
            }
            if (body.charAt(valStart) == '"') {
                int valEnd = body.indexOf('"', valStart + 1);
                map.put(key, body.substring(valStart + 1, valEnd));
                idx = valEnd + 1;
            } else {
                int valEnd = valStart;
                while (valEnd < body.length() && body.charAt(valEnd) != ',') {
                    valEnd++;
                }
                map.put(key, body.substring(valStart, valEnd).trim());
                idx = valEnd;
            }
        }
        return map;
    }

    private static void appendJsonStringField(StringBuilder sb, String key, String value, boolean comma) {
        if (comma) {
            sb.append(',');
        }
        sb.append('"').append(key).append("\":\"").append(value).append('"');
    }

    private static void appendJsonNumberField(StringBuilder sb, String key, long value, boolean comma) {
        if (comma) {
            sb.append(',');
        }
        sb.append('"').append(key).append("\":").append(value);
    }
}
