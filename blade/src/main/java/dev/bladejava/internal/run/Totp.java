package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Crypto;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** RFC 6238 TOTP (HMAC-SHA1, 6 digits, 30-second steps) and recovery codes. */
public final class Totp {
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String RECOVERY_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final long STEP_SECONDS = 30;
    private static final int DIGITS = 6;
    private static final int MODULO = 1_000_000;

    private Totp() {}

    public static String generateSecret() {
        return encodeBase32(Crypto.randomBytes(20));
    }

    public static List<String> generateRecoveryCodes(int count) {
        var codes = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            byte[] bytes = Crypto.randomBytes(8);
            var sb = new StringBuilder(9);
            for (int j = 0; j < 8; j++) {
                if (j == 4) sb.append('-');
                sb.append(RECOVERY_CHARS.charAt(Byte.toUnsignedInt(bytes[j]) % RECOVERY_CHARS.length()));
            }
            codes.add(sb.toString());
        }
        return codes;
    }

    public static String otpauthUri(String issuer, String account, String secret) {
        var encIssuer = URLEncoder.encode(issuer, StandardCharsets.UTF_8).replace("+", "%20");
        var encAccount = URLEncoder.encode(account, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/" + encIssuer + ":" + encAccount + "?secret=" + secret + "&issuer=" + encIssuer + "&algorithm=SHA1&digits=6&period=30";
    }

    public static String codeAt(String base32Secret, Instant time) {
        return codeForStep(decodeBase32(base32Secret), time.getEpochSecond() / STEP_SECONDS);
    }

    /**
     * Checks a 6-digit TOTP code within ±1 time step, refusing any step {@code <= lastStep} to prevent replay.
     * Returns the matched time step when valid.
     */
    public static OptionalLong verify(String base32Secret, String code, Instant now, OptionalLong lastStep) {
        if (code == null) return OptionalLong.empty();
        var clean = code.replaceAll("[\\s-]", "");
        if (clean.length() != DIGITS || !clean.chars().allMatch(Character::isDigit)) return OptionalLong.empty();
        byte[] key = decodeBase32(base32Secret);
        long currentStep = now.getEpochSecond() / STEP_SECONDS;
        for (long delta = -1; delta <= 1; delta++) {
            long step = currentStep + delta;
            if (step < 0) continue;
            if (lastStep.isPresent() && step <= lastStep.getAsLong()) continue;
            var expected = codeForStep(key, step);
            if (java.security.MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), clean.getBytes(StandardCharsets.US_ASCII))) {
                return OptionalLong.of(step);
            }
        }
        return OptionalLong.empty();
    }

    private static String codeForStep(byte[] key, long step) {
        try {
            var mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24)
                    | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8)
                    | (hash[offset + 3] & 0xff);
            return String.format(Locale.ROOT, "%06d", binary % MODULO);
        } catch (GeneralSecurityException e) {
            throw new AssertionError("Every Java has HmacSHA1", e);
        }
    }

    public static String encodeBase32(byte[] data) {
        var out = new StringBuilder((data.length * 8 + 4) / 5);
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                out.append(BASE32.charAt((buffer >> bits) & 0x1f));
            }
        }
        if (bits > 0) out.append(BASE32.charAt((buffer << (5 - bits)) & 0x1f));
        return out.toString();
    }

    public static byte[] decodeBase32(String text) {
        var clean = text.toUpperCase(Locale.ROOT).replaceAll("[=\\s-]", "");
        byte[] out = new byte[clean.length() * 5 / 8];
        int buffer = 0;
        int bits = 0;
        int pos = 0;
        for (int i = 0; i < clean.length(); i++) {
            int val = BASE32.indexOf(clean.charAt(i));
            if (val < 0) throw new IllegalArgumentException("Invalid Base32 character: " + clean.charAt(i));
            buffer = (buffer << 5) | val;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                out[pos++] = (byte) ((buffer >> bits) & 0xff);
            }
        }
        return out;
    }
}
