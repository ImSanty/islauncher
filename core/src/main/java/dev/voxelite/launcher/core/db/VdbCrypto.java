package dev.voxelite.launcher.core.db;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Criptografía .vdb (T1.3): AES-256-CBC, key = SHA256("VoxeliteLauncher"),
 * formato `iv_hex:cipher_hex` — compatible byte-a-byte con el launcher Electron.
 * decrypt() devuelve null si el input es inválido (como el original).
 */
public final class VdbCrypto {

    private static final String ALGORITHM = "AES/CBC/PKCS5Padding"; // PKCS7 = padding de Node
    private static final int IV_LENGTH = 16;
    private static final byte[] SECRET_KEY = sha256("VoxeliteLauncher");

    private VdbCrypto() {
    }

    private static byte[] sha256(String s) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String encrypt(String text) {
        try {
            byte[] iv = new byte[IV_LENGTH];
            java.security.SecureRandom.getInstanceStrong().nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(SECRET_KEY, "AES"), new IvParameterSpec(iv));
            byte[] encrypted = cipher.doFinal(text.getBytes(StandardCharsets.UTF_8));
            return toHex(iv) + ":" + toHex(encrypted);
        } catch (Exception e) {
            throw new IllegalStateException("encrypt failed", e);
        }
    }

    public static String decrypt(String text) {
        try {
            String[] parts = text.split(":");
            byte[] iv = fromHex(parts[0]);
            byte[] encrypted = fromHex(parts.length > 1 ? String.join(":", java.util.Arrays.copyOfRange(parts, 1, parts.length)) : "");
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(SECRET_KEY, "AES"), new IvParameterSpec(iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
