package app.resourcehub.platform.business.utils;

import java.nio.CharBuffer;
import java.util.Arrays;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

public final class PlatformPasswordUtils {

    private static final int SALT_LENGTH_BYTES = 16;
    private static final int HASH_LENGTH_BYTES = 32;
    private static final int PARALLELISM = 1;
    private static final int MEMORY_KIB = 19456;
    private static final int ITERATIONS = 2;

    private static final Argon2PasswordEncoder ENCODER = new Argon2PasswordEncoder(
        SALT_LENGTH_BYTES,
        HASH_LENGTH_BYTES,
        PARALLELISM,
        MEMORY_KIB,
        ITERATIONS
    );

    private PlatformPasswordUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static String hash(char[] rawSecret) {
        if (rawSecret == null || rawSecret.length == 0) {
            throw new IllegalArgumentException("rawSecret must not be empty");
        }
        CharBuffer buffer = CharBuffer.wrap(rawSecret);
        try {
            return ENCODER.encode(buffer);
        } finally {
            Arrays.fill(rawSecret, '\0');
        }
    }

    public static boolean matches(char[] rawSecret, String encodedDigest) {
        if (rawSecret == null || encodedDigest == null || encodedDigest.isBlank()) {
            return false;
        }
        CharBuffer buffer = CharBuffer.wrap(rawSecret);
        try {
            return ENCODER.matches(buffer, encodedDigest);
        } finally {
            Arrays.fill(rawSecret, '\0');
        }
    }
}
