package wallet.nfc;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Offline verifier for the documented NTAG 424 DNA SUN profile where
 * SDMMACInputOffset == SDMMACOffset (zero-length SDM MAC input).
 *
 * This deliberately does not infer file offsets from a rendered URI. Other SDM layouts need
 * the NDEF-file offsets and configuration settings from the personalized tag.
 */
final class Ntag424SdmVerifier {
    private static final byte[] ZERO_IV = new byte[16];
    private static final int MAX_ENCRYPTED_PICC_DATA_BYTES = 64;

    static final class Result {
        final boolean valid;
        final String error;
        final String uidHex;
        final int readCounter;
        final int piccDataTag;
        final String expectedMacHex;
        final String suppliedMacHex;

        Result(boolean valid, String error, String uidHex, int readCounter, int piccDataTag,
               String expectedMacHex, String suppliedMacHex) {
            this.valid = valid;
            this.error = error;
            this.uidHex = uidHex;
            this.readCounter = readCounter;
            this.piccDataTag = piccDataTag;
            this.expectedMacHex = expectedMacHex;
            this.suppliedMacHex = suppliedMacHex;
        }
    }

    private Ntag424SdmVerifier() { }

    static Result verifyZeroLengthMacInput(String url, byte[] sdmMetaReadKey,
                                           byte[] sdmFileReadKey) {
        if (sdmMetaReadKey == null || sdmMetaReadKey.length != 16
                || sdmFileReadKey == null || sdmFileReadKey.length != 16) {
            return failure("Both SDM keys must be 16-byte AES-128 keys");
        }
        byte[] encryptedPiccData = null;
        byte[] suppliedMac = null;
        byte[] piccData = null;
        byte[] sessionVector = null;
        byte[] sessionMacKey = null;
        byte[] fullMac = null;
        byte[] expectedMac = null;
        try {
            String encodedData = queryParameter(url, "e");
            String encodedMac = queryParameter(url, "c");
            encryptedPiccData = parseHex(encodedData);
            suppliedMac = parseHex(encodedMac);
            if (encryptedPiccData.length < 16 || encryptedPiccData.length > MAX_ENCRYPTED_PICC_DATA_BYTES
                    || (encryptedPiccData.length & 15) != 0) {
                return failure("Encrypted PICC data must contain 1 to 4 AES blocks");
            }
            if (suppliedMac.length != 8) return failure("SDM MAC must be 8 bytes");

            piccData = aesCbc(false, sdmMetaReadKey, encryptedPiccData);
            if (piccData.length < 11) return failure("Decrypted PICC data is truncated");
            int tag = piccData[0] & 0xFF;
            boolean uidMirrored = (tag & 0x80) != 0;
            boolean counterMirrored = (tag & 0x40) != 0;
            int uidLength = tag & 0x0F;
            if (!uidMirrored || !counterMirrored || uidLength != 7) {
                return failure("This verifier requires mirrored 7-byte UID and 3-byte read counter");
            }
            int required = 1 + uidLength + 3;
            if (piccData.length < required) return failure("Decrypted UID/counter is incomplete");
            byte[] uid = Arrays.copyOfRange(piccData, 1, 1 + uidLength);
            int counterOffset = 1 + uidLength;
            int counter = (piccData[counterOffset] & 0xFF)
                    | ((piccData[counterOffset + 1] & 0xFF) << 8)
                    | ((piccData[counterOffset + 2] & 0xFF) << 16);

            // NXP AN12196 SV2 for a mirrored 7-byte UID and 3-byte SDMReadCtr.
            sessionVector = new byte[16];
            byte[] prefix = hex("3CC300010080");
            System.arraycopy(prefix, 0, sessionVector, 0, prefix.length);
            System.arraycopy(uid, 0, sessionVector, 6, uid.length);
            System.arraycopy(piccData, counterOffset, sessionVector, 13, 3);
            Arrays.fill(prefix, (byte) 0);

            sessionMacKey = aesCmac(sdmFileReadKey, sessionVector);
            // This specific documented profile has an empty MAC input.
            fullMac = aesCmac(sessionMacKey, new byte[0]);
            expectedMac = oddByteTruncation(fullMac);
            boolean valid = constantTimeEquals(expectedMac, suppliedMac);
            String uidHex = toHex(uid);
            String expectedHex = toHex(expectedMac);
            String suppliedHex = toHex(suppliedMac);
            Arrays.fill(uid, (byte) 0);
            return new Result(valid, valid ? null : "SDM MAC verification failed",
                    uidHex, counter, tag, expectedHex, suppliedHex);
        } catch (IllegalArgumentException | GeneralSecurityException error) {
            return failure(error.getMessage() == null ? "SDM verification failed" : error.getMessage());
        } finally {
            wipe(encryptedPiccData);
            wipe(suppliedMac);
            wipe(piccData);
            wipe(sessionVector);
            wipe(sessionMacKey);
            wipe(fullMac);
            wipe(expectedMac);
        }
    }

    private static String queryParameter(String url, String name) {
        if (url == null || url.trim().isEmpty()) throw new IllegalArgumentException("SUN URL is empty");
        String normalized = url.trim().replace("&amp;", "&");
        int question = normalized.indexOf('?');
        if (question < 0) throw new IllegalArgumentException("SUN URL has no query string");
        String[] pairs = normalized.substring(question + 1).split("&");
        for (String pair : pairs) {
            int equals = pair.indexOf('=');
            if (equals <= 0) continue;
            String key = pair.substring(0, equals);
            if (name.equalsIgnoreCase(key)) {
                String value = pair.substring(equals + 1);
                if (value.isEmpty()) throw new IllegalArgumentException("SUN URL parameter " + name + " is empty");
                return value;
            }
        }
        throw new IllegalArgumentException("SUN URL is missing parameter " + name);
    }

    private static byte[] parseHex(String value) {
        String normalized = value.replaceAll("\\s+", "");
        if ((normalized.length() & 1) != 0 || !normalized.matches("(?i)[0-9a-f]+")) {
            throw new IllegalArgumentException("SUN URL contains invalid hexadecimal data");
        }
        byte[] result = new byte[normalized.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(normalized.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    private static byte[] aesCbc(boolean encrypt, byte[] key, byte[] input)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(ZERO_IV));
        return cipher.doFinal(input);
    }

    /** NIST SP 800-38B AES-CMAC, including the empty-message case. */
    private static byte[] aesCmac(byte[] key, byte[] message) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] l = aes.doFinal(new byte[16]);
        byte[] k1 = doubleBlock(l);
        byte[] k2 = doubleBlock(k1);
        int length = message == null ? 0 : message.length;
        int blocks = Math.max(1, (length + 15) / 16);
        boolean complete = length > 0 && (length & 15) == 0;
        byte[] last = new byte[16];
        int lastOffset = (blocks - 1) * 16;
        int lastLength = Math.max(0, length - lastOffset);
        if (lastLength > 0) System.arraycopy(message, lastOffset, last, 0, lastLength);
        if (complete) xorInPlace(last, k1);
        else {
            last[lastLength] = (byte) 0x80;
            xorInPlace(last, k2);
        }
        byte[] state = new byte[16];
        for (int block = 0; block < blocks - 1; block++) {
            byte[] current = Arrays.copyOfRange(message, block * 16, block * 16 + 16);
            xorInPlace(current, state);
            byte[] next = aes.doFinal(current);
            wipe(current);
            wipe(state);
            state = next;
        }
        xorInPlace(last, state);
        byte[] result = aes.doFinal(last);
        wipe(l); wipe(k1); wipe(k2); wipe(last); wipe(state);
        return result;
    }

    private static byte[] doubleBlock(byte[] input) {
        byte[] result = new byte[16];
        int carry = 0;
        for (int i = 15; i >= 0; i--) {
            int value = input[i] & 0xFF;
            result[i] = (byte) ((value << 1) | carry);
            carry = (value >>> 7) & 1;
        }
        if (carry != 0) result[15] ^= (byte) 0x87;
        return result;
    }

    private static byte[] oddByteTruncation(byte[] fullMac) {
        byte[] result = new byte[8];
        for (int i = 0; i < 8; i++) result[i] = fullMac[1 + i * 2];
        return result;
    }

    private static void xorInPlace(byte[] target, byte[] value) {
        for (int i = 0; i < 16; i++) target[i] ^= value[i];
    }

    private static boolean constantTimeEquals(byte[] left, byte[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        int difference = 0;
        for (int i = 0; i < left.length; i++) difference |= left[i] ^ right[i];
        return difference == 0;
    }

    private static Result failure(String message) {
        return new Result(false, message == null ? "SDM verification failed" : message,
                null, -1, -1, null, null);
    }

    private static byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    private static String toHex(byte[] value) {
        StringBuilder out = new StringBuilder(value.length * 2);
        for (byte item : value) out.append(String.format(Locale.ROOT, "%02X", item & 0xFF));
        return out.toString();
    }

    private static void wipe(byte[] value) { if (value != null) Arrays.fill(value, (byte) 0); }
}
