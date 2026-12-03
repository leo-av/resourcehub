package app.resourcehub.events.business.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

public final class PayloadHashUtils {

    private static final Pattern PROHIBITED_PII_JSON_KEY = Pattern.compile(
        "\"(email|fullname|full_name|phone|dni|taxid|tax_id|passwordhash|password_hash)\"\\s*:",
        Pattern.CASE_INSENSITIVE
    );

    private PayloadHashUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static String sha256Hex(String canonicalPayload) {
        String safe = canonicalPayload != null ? canonicalPayload : "";
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(safe.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public static boolean containsProhibitedPiiKeys(String jsonPayload) {
        if (jsonPayload == null || jsonPayload.isBlank()) {
            return false;
        }
        return PROHIBITED_PII_JSON_KEY.matcher(jsonPayload).find();
    }
}
