package dev.bladejava.internal.model;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM encryption for secrets and 2FA keys, plus PBKDF2-HMAC-SHA256 password hashing (600,000 rounds).
 * Supports key rotation via comma-separated {@code BLADE_SECRET=new,old}.
 */
public final class Crypto {
    public static final int PBKDF2_ROUNDS = 600_000;
    private static final int MIN_ONLINE_SECRET_LENGTH = 32;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final String PREFIX = "enc:v1:";
    private static final String TEST_SECRET = "blade-test-secret-0123456789abcdef0123456789abcdef";
    private static final SecureRandom RANDOM = new SecureRandom();
    /** A hash holds its carrier thread for its whole run, so one carrier always stays free for /health and the rest. */
    public static final int PASSWORDS_AT_ONCE = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
    private static final Semaphore PASSWORDS = new Semaphore(PASSWORDS_AT_ONCE, true);
    private static final long PASSWORD_WAIT_SECONDS = 10;

    /** Stored secret could not be decrypted with the current BLADE_SECRET. Never treat as empty. */
    public static final class Unreadable extends RuntimeException {
        public Unreadable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public record Decrypted(String plaintext, boolean needsReencrypt) {}

    private final List<SecretKey> keys;

    private Crypto(List<SecretKey> keys) {
        this.keys = keys;
    }

    /**
     * Resolves encryption keys. Online mode requires a BLADE_SECRET of at least 32 characters;
     * local mode generates and saves one in {@code data/blade.secret}; tests use a deterministic key unless overridden.
     */
    public static Crypto configure(Optional<String> rawSecret, boolean online, boolean test, Path dataDir) {
        String raw = rawSecret.filter(s -> !s.isBlank()).orElse(null);
        if (raw == null) {
            if (online) {
                throw new IllegalStateException("BLADE_SECRET must be set and at least " + MIN_ONLINE_SECRET_LENGTH
                        + " characters when running online (BLADE_URL is set).");
            }
            raw = test ? TEST_SECRET : localSecret(dataDir, "blade.secret");
        }
        var parts = Arrays.stream(raw.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        if (parts.isEmpty()) {
            throw new IllegalStateException("BLADE_SECRET must not be blank.");
        }
        if (online && parts.getFirst().length() < MIN_ONLINE_SECRET_LENGTH) {
            throw new IllegalStateException("BLADE_SECRET must be at least " + MIN_ONLINE_SECRET_LENGTH
                    + " characters when running online (got " + parts.getFirst().length() + ").");
        }
        var keys = new ArrayList<SecretKey>(parts.size());
        for (var part : parts) keys.add(deriveKey(part));
        return new Crypto(List.copyOf(keys));
    }

    /** The text of this file, which is made when it is not there. */
    public static String localSecret(Path dataDir, String name) {
        try {
            Path file = dataDir.resolve(name);
            if (Files.isRegularFile(file)) {
                var existing = Files.readString(file, StandardCharsets.UTF_8).strip();
                if (!existing.isEmpty()) return existing;
            }
            Files.createDirectories(dataDir);
            var generated = randomToken(36);
            Files.writeString(file, generated + "\n", StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException | IOException ignored) {
                // Non-POSIX filesystems.
            }
            return generated;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read or create " + dataDir.resolve(name) + ": " + e.getMessage(), e);
        }
    }

    private static SecretKey deriveKey(String secret) {
        try {
            byte[] keyBytes = MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(keyBytes, "AES");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every Java has SHA-256", e);
        }
    }

    public boolean hasFallbackKeys() {
        return keys.size() > 1;
    }

    public String encrypt(String plaintext) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            RANDOM.nextBytes(iv);
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keys.getFirst(), new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-256-GCM encryption failed", e);
        }
    }

    public Decrypted decrypt(String ciphertext) {
        if (ciphertext == null || !ciphertext.startsWith(PREFIX)) {
            throw new Unreadable("Encrypted value has an unknown format; BLADE_SECRET may be wrong or data corrupted", null);
        }
        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(ciphertext.substring(PREFIX.length()));
        } catch (IllegalArgumentException e) {
            throw new Unreadable("Encrypted value is not valid Base64", e);
        }
        if (combined.length < GCM_IV_BYTES + 16) {
            throw new Unreadable("Encrypted value is truncated", null);
        }
        byte[] iv = Arrays.copyOfRange(combined, 0, GCM_IV_BYTES);
        byte[] ct = Arrays.copyOfRange(combined, GCM_IV_BYTES, combined.length);
        GeneralSecurityException lastError = null;
        for (int i = 0; i < keys.size(); i++) {
            try {
                var cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, keys.get(i), new GCMParameterSpec(GCM_TAG_BITS, iv));
                byte[] plain = cipher.doFinal(ct);
                return new Decrypted(new String(plain, StandardCharsets.UTF_8), i > 0);
            } catch (AEADBadTagException e) {
                lastError = e;
            } catch (GeneralSecurityException e) {
                throw new Unreadable("Cannot decrypt secret with current BLADE_SECRET", e);
            }
        }
        throw new Unreadable("Cannot decrypt secret with current BLADE_SECRET. Restore the right BLADE_SECRET or re-enter the secret.", lastError);
    }

    /** Hashes a password with PBKDF2-HMAC-SHA256 and 600,000 rounds. */
    public static String hashPassword(String password) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        byte[] hash = pbkdf2(password, salt, PBKDF2_ROUNDS);
        return "pbkdf2$" + PBKDF2_ROUNDS + "$" + Base64.getEncoder().encodeToString(salt) + "$" + Base64.getEncoder().encodeToString(hash);
    }

    /** Verifies a password in constant time against a stored PBKDF2 hash. */
    public static boolean verifyPassword(String password, String stored) {
        if (stored == null || password == null) return false;
        var parts = stored.split("\\$");
        if (parts.length != 4 || !parts[0].equals("pbkdf2")) return false;
        try {
            int rounds = Integer.parseInt(parts[1]);
            if (rounds < 10_000 || rounds > 5_000_000) return false;
            byte[] salt = Base64.getDecoder().decode(parts[2]);
            byte[] expected = Base64.getDecoder().decode(parts[3]);
            byte[] actual = pbkdf2(password, salt, rounds);
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] pbkdf2(String password, byte[] salt, int rounds) {
        boolean turn;
        try {
            turn = PASSWORDS.tryAcquire(PASSWORD_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            turn = false;
        }
        if (!turn) throw new Limit.Reached("Too many passwords are being checked right now. Try again in a moment.");
        try {
            var spec = new PBEKeySpec(password.toCharArray(), salt, rounds, 256);
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            } finally {
                spec.clearPassword();
            }
        } catch (GeneralSecurityException e) {
            throw new AssertionError("Every Java has PBKDF2WithHmacSHA256", e);
        } finally {
            PASSWORDS.release();
        }
    }

    /** In constant time. */
    public static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    public static String randomToken(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    public static String randomDigits(int digits) {
        var sb = new StringBuilder(digits);
        for (int i = 0; i < digits; i++) sb.append(RANDOM.nextInt(10));
        return sb.toString();
    }

    public static byte[] randomBytes(int bytes) {
        byte[] raw = new byte[bytes];
        RANDOM.nextBytes(raw);
        return raw;
    }

    /** Signs a message with HMAC-SHA256 using the primary key. */
    public String sign(String message) {
        return hmacHex(keys.getFirst(), message);
    }

    /** Verifies an HMAC-SHA256 hex signature in constant time against current or rotated keys. */
    public boolean verifySignature(String message, String signature) {
        if (signature == null || signature.length() != 64) return false;
        byte[] provided;
        try {
            provided = HexFormat.of().parseHex(signature);
        } catch (IllegalArgumentException e) {
            return false;
        }
        for (var key : keys) {
            byte[] expected = hmacBytes(key, message);
            if (MessageDigest.isEqual(expected, provided)) return true;
        }
        return false;
    }

    private static String hmacHex(SecretKey key, String message) {
        return HexFormat.of().formatHex(hmacBytes(key, message));
    }

    private static byte[] hmacBytes(SecretKey key, String message) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getEncoded(), "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new AssertionError("Every Java has HmacSHA256", e);
        }
    }
}
