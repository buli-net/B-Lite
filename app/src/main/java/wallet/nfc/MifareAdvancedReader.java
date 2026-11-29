package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.NfcA;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Bounded MIFARE DESFire / MIFARE Plus discovery and DESFire AES key verification.
 *
 * Inventory requests only public version, application and file metadata. The separate
 * authenticateAes operation performs one caller-authorized AES mutual-authentication
 * exchange but deliberately closes the ISO-DEP connection immediately afterwards. This
 * class does not retain a session, read protected file contents, change keys, write data,
 * create/delete applications, or change file settings.
 */
final class MifareAdvancedReader {
    private static final int FAMILY_DESFIRE = 0x1;
    private static final int FAMILY_PLUS = 0x2;
    private static final int FAMILY_DESFIRE_LIGHT = 0x8;
    private static final int MAX_CHAIN_FRAMES = 8;
    private static final int MAX_APPLICATIONS = 32;
    private static final int MAX_FILES_PER_APPLICATION = 32;
    private static final long MAX_DISCOVERY_MILLIS = 8500L;
    private static final int ISO_DEP_TIMEOUT_MS = 1200;

    private static final int INS_GET_VERSION = 0x60;
    private static final int INS_ADDITIONAL_FRAME = 0xAF;
    private static final int INS_SELECT_APPLICATION = 0x5A;
    private static final int INS_GET_APPLICATION_IDS = 0x6A;
    private static final int INS_GET_KEY_SETTINGS = 0x45;
    private static final int INS_GET_FILE_IDS = 0x6F;
    private static final int INS_GET_FILE_SETTINGS = 0xF5;
    private static final int INS_AUTHENTICATE_AES = 0xAA;

    static final class Result {
        static final int FAMILY_DESFIRE = 1;
        static final int FAMILY_DESFIRE_LIGHT = 2;
        static final int FAMILY_PLUS = 3;

        final int family;
        final byte[] version;
        final List<Application> applications = new ArrayList<>();
        byte[] piccKeySettings;
        int piccKeySettingsStatus = -1;
        boolean versionConfirmed = true;
        boolean catalogSupported;
        boolean applicationListAvailable;
        boolean applicationListMalformed;
        boolean applicationsTruncated;
        boolean discoveryTimedOut;
        boolean discoveryInterrupted;
        int applicationListStatus = -1;
        int reportedApplicationCount;

        Result(int family, byte[] version) {
            this.family = family;
            this.version = version == null ? new byte[0] : version.clone();
        }
    }

    static final class Application {
        final byte[] aid;
        byte[] keySettings;
        int keySettingsStatus = -1;
        boolean fileListAvailable;
        boolean fileListMalformed;
        boolean filesTruncated;
        int fileListStatus = -1;
        int reportedFileCount;
        int fileSettingsUnavailableCount;
        int firstFileSettingsStatus = -1;
        final List<FileInfo> files = new ArrayList<>();

        Application(byte[] aid) { this.aid = aid.clone(); }
    }

    static final class FileInfo {
        final int fileId;
        final byte[] settings;
        final int fileType;
        final int communication;
        final int readWriteAccess;
        final int changeAccess;
        final int readAccess;
        final int writeAccess;
        final long dataSize;
        final long recordSize;
        final long maxRecords;
        final long currentRecords;
        final long lowerLimit;
        final long upperLimit;
        final long limitedCreditValue;
        final boolean limitedCreditEnabled;

        FileInfo(int fileId, byte[] settings) {
            this.fileId = fileId;
            this.settings = settings.clone();
            fileType = settings.length > 0 ? settings[0] & 0xFF : -1;
            communication = settings.length > 1 ? settings[1] & 0x03 : -1;
            readWriteAccess = settings.length > 2 ? (settings[2] >>> 4) & 0x0F : -1;
            changeAccess = settings.length > 2 ? settings[2] & 0x0F : -1;
            readAccess = settings.length > 3 ? (settings[3] >>> 4) & 0x0F : -1;
            writeAccess = settings.length > 3 ? settings[3] & 0x0F : -1;
            dataSize = fileType == 0 || fileType == 1
                    ? littleEndian24(settings, 4) : -1;
            recordSize = fileType == 3 || fileType == 4
                    ? littleEndian24(settings, 4) : -1;
            maxRecords = fileType == 3 || fileType == 4
                    ? littleEndian24(settings, 7) : -1;
            currentRecords = fileType == 3 || fileType == 4
                    ? littleEndian24(settings, 10) : -1;
            lowerLimit = fileType == 2 ? littleEndianSigned32(settings, 4) : Long.MIN_VALUE;
            upperLimit = fileType == 2 ? littleEndianSigned32(settings, 8) : Long.MIN_VALUE;
            limitedCreditValue = fileType == 2 ? littleEndianSigned32(settings, 12) : Long.MIN_VALUE;
            limitedCreditEnabled = fileType == 2 && settings.length > 16 && settings[16] != 0;
        }
    }

    static final class AuthenticationResult {
        static final int SUCCESS = 0;
        static final int UNSUPPORTED_TAG = 1;
        static final int APP_SELECT_FAILED = 2;
        static final int KEY_SETTINGS_UNAVAILABLE = 3;
        static final int UNSUPPORTED_KEY_TYPE = 4;
        static final int INVALID_KEY_NUMBER = 5;
        static final int AUTHENTICATION_REJECTED = 6;
        static final int CARD_RESPONSE_INVALID = 7;
        static final int COMMUNICATION_FAILED = 8;

        final int code;
        final int statusWord;
        final int hardwareVersion;

        AuthenticationResult(int code, int statusWord, int hardwareVersion) {
            this.code = code;
            this.statusWord = statusWord;
            this.hardwareVersion = hardwareVersion;
        }

        boolean isSuccess() { return code == SUCCESS; }
    }

    private static final class Response {
        final byte[] data;
        final int status;
        Response(byte[] data, int status) { this.data = data; this.status = status; }
    }

    private static final class Chained {
        final byte[] data;
        final int status;
        final boolean complete;
        Chained(byte[] data, int status, boolean complete) {
            this.data = data; this.status = status; this.complete = complete;
        }
    }

    private MifareAdvancedReader() { }

    /**
     * Discover a DESFire-family or MIFARE Plus product. ISO-DEP tags are queried only after
     * the caller has established that the standard EMV PPSE directory did not identify a
     * payment application. Native NFC-A GetVersion is used only when Android explicitly
     * reports MIFARE Plus, never for an arbitrary NFC-A tag.
     */
    static Result inspect(Tag tag, boolean hasEmvApplication) {
        if (tag == null || hasEmvApplication) return null;
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep != null) return inspectIsoDep(isoDep);

        MifareClassic classic = MifareClassic.get(tag);
        if (classic == null || classic.getType() != MifareClassic.TYPE_PLUS) return null;
        return inspectNativePlus(tag);
    }

    private static Result inspectIsoDep(IsoDep isoDep) {
        boolean connected = false;
        Result result = null;
        long deadlineNanos = System.nanoTime() + MAX_DISCOVERY_MILLIS * 1_000_000L;
        try {
            isoDep.setTimeout(remainingTimeoutMillis(deadlineNanos));
            isoDep.connect();
            connected = true;
            Chained versionFrames = exchangeChained(isoDep, INS_GET_VERSION, null, 3, deadlineNanos);
            if (!versionFrames.complete || versionFrames.data.length < 7) return null;
            int familyCode = versionFrames.data[1] & 0x0F;
            int family = mapFamily(familyCode);
            if (family == 0) return null;

            result = new Result(family, versionFrames.data);
            int hardwareMajor = versionFrames.data[3] & 0xFF;
            Arrays.fill(versionFrames.data, (byte) 0);
            if (family == Result.FAMILY_PLUS) return result;
            // Restrict the directory/file parser to explicitly identified DESFire EV1/EV2/EV3
            // revisions. Other members of the broad DESFire family (for example DUOX/Light)
            // are reported by version only until their product-specific profile is verified.
            result.catalogSupported = family == Result.FAMILY_DESFIRE
                    && (hardwareMajor == 0x11 || hardwareMajor == 0x22 || hardwareMajor == 0x33);
            if (!result.catalogSupported) return result;

            // Explicitly select the PICC master application before requesting its directory.
            Response selectPicc = exchange(isoDep, INS_SELECT_APPLICATION,
                    new byte[] {0x00, 0x00, 0x00}, deadlineNanos);
            if (!isSuccess(selectPicc.status)) {
                result.applicationListStatus = selectPicc.status;
                return result;
            }
            Response piccKeys = exchange(isoDep, INS_GET_KEY_SETTINGS, null, deadlineNanos);
            result.piccKeySettingsStatus = piccKeys.status;
            if (isSuccess(piccKeys.status) && piccKeys.data.length >= 2) {
                result.piccKeySettings = Arrays.copyOf(piccKeys.data, 2);
            }

            Chained appResponse = exchangeChained(isoDep, INS_GET_APPLICATION_IDS, null, MAX_CHAIN_FRAMES, deadlineNanos);
            result.applicationListStatus = appResponse.status;
            result.applicationListAvailable = appResponse.complete;
            if (!appResponse.complete) return result;
            if (appResponse.data.length % 3 != 0) result.applicationListMalformed = true;

            int applicationCount = appResponse.data.length / 3;
            result.reportedApplicationCount = applicationCount;
            int limit = Math.min(applicationCount, MAX_APPLICATIONS);
            result.applicationsTruncated = applicationCount > limit;
            for (int index = 0; index < limit; index++) {
                if (deadlineExpired(deadlineNanos)) {
                    result.discoveryTimedOut = true;
                    result.applicationsTruncated = true;
                    break;
                }
                byte[] aid = Arrays.copyOfRange(appResponse.data, index * 3, index * 3 + 3);
                try {
                    Application app = inspectApplication(isoDep, aid, deadlineNanos);
                    result.applications.add(app);
                } catch (SocketTimeoutException timeout) {
                    result.discoveryTimedOut = true;
                    result.applicationsTruncated = true;
                    break;
                } catch (IOException | RuntimeException interrupted) {
                    result.discoveryInterrupted = true;
                    result.applicationsTruncated = true;
                    break;
                }
            }
            // Leave the card at PICC level; no selected application is kept active.
            if (!deadlineExpired(deadlineNanos)) {
                try { exchange(isoDep, INS_SELECT_APPLICATION, new byte[] {0x00, 0x00, 0x00}, deadlineNanos); }
                catch (IOException ignored) { /* The inventory remains valid; leave the session to close. */ }
            }
            if (deadlineExpired(deadlineNanos)) result.discoveryTimedOut = true;
            return result;
        } catch (SocketTimeoutException timeout) {
            if (result != null) {
                result.discoveryTimedOut = true;
                return result;
            }
            return null;
        } catch (IOException | RuntimeException ignored) {
            if (result != null) result.discoveryInterrupted = true;
            return result;
        } finally {
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
        }
    }

    private static Application inspectApplication(IsoDep isoDep, byte[] aid, long deadlineNanos) throws IOException {
        Application app = new Application(aid);
        Response selected = exchange(isoDep, INS_SELECT_APPLICATION, aid, deadlineNanos);
        if (!isSuccess(selected.status)) {
            app.keySettingsStatus = selected.status;
            app.fileListStatus = selected.status;
            return app;
        }

        if (deadlineExpired(deadlineNanos)) return app;
        Response keySettings = exchange(isoDep, INS_GET_KEY_SETTINGS, null, deadlineNanos);
        app.keySettingsStatus = keySettings.status;
        if (isSuccess(keySettings.status) && keySettings.data.length >= 2) {
            app.keySettings = Arrays.copyOf(keySettings.data, 2);
        }

        if (deadlineExpired(deadlineNanos)) return app;
        Chained fileIds = exchangeChained(isoDep, INS_GET_FILE_IDS, null, MAX_CHAIN_FRAMES, deadlineNanos);
        app.fileListStatus = fileIds.status;
        app.fileListAvailable = fileIds.complete;
        if (!fileIds.complete) return app;
        app.reportedFileCount = fileIds.data.length;
        int count = Math.min(fileIds.data.length, MAX_FILES_PER_APPLICATION);
        app.filesTruncated = fileIds.data.length > count;
        for (int index = 0; index < count; index++) {
            if (deadlineExpired(deadlineNanos)) {
                app.filesTruncated = true;
                break;
            }
            int fileId = fileIds.data[index] & 0xFF;
            Response settings = exchange(isoDep, INS_GET_FILE_SETTINGS, new byte[] {(byte) fileId}, deadlineNanos);
            if (isSuccess(settings.status) && settings.data.length >= 4) {
                app.files.add(new FileInfo(fileId, settings.data));
            } else {
                app.fileSettingsUnavailableCount++;
                if (app.firstFileSettingsStatus < 0 && !isSuccess(settings.status)) {
                    app.firstFileSettingsStatus = settings.status;
                }
            }
        }
        if (deadlineExpired(deadlineNanos) && app.files.size() < app.reportedFileCount) {
            app.filesTruncated = true;
        }
        return app;
    }

    /**
     * Performs one DESFire AES (EV1-compatible) mutual-authentication exchange.
     * This method deliberately supports only caller-supplied AES-128 keys; it never
     * tries factory/default keys or performs automatic retries. EV2/EV3 cards support
     * this backward-compatible AES authentication mode, but this does not create an
     * EV2 secure-messaging session.
     *
     * The key and all challenge/session material are erased from temporary arrays before
     * returning. No key or session key is persisted or logged. Protected file operations
     * are intentionally not performed by this milestone.
     */
    static AuthenticationResult authenticateAes(Tag tag, byte[] aid, int keyNumber, byte[] suppliedKey) {
        if (tag == null || aid == null || aid.length != 3 || suppliedKey == null || suppliedKey.length != 16) {
            return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID, -1, -1);
        }
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) return new AuthenticationResult(AuthenticationResult.UNSUPPORTED_TAG, -1, -1);

        boolean connected = false;
        long deadlineNanos = System.nanoTime() + 12_000_000_000L;
        byte[] key = suppliedKey.clone();
        byte[] zeroIv = new byte[16];
        byte[] encryptedRndB = null;
        byte[] rndB = null;
        byte[] rndA = new byte[16];
        byte[] rotatedRndB = null;
        byte[] challenge = null;
        byte[] encryptedChallenge = null;
        byte[] encryptedRndA = null;
        byte[] verificationIv = null;
        byte[] rotatedRndA = null;
        byte[] sessionKey = null;
        byte[] keySettings = null;
        try {
            isoDep.setTimeout(remainingTimeoutMillis(deadlineNanos));
            isoDep.connect();
            connected = true;

            Chained version = exchangeChained(isoDep, INS_GET_VERSION, null, 3, deadlineNanos);
            if (!version.complete || version.data.length < 7
                    || mapFamily(version.data[1] & 0x0F) != Result.FAMILY_DESFIRE) {
                return new AuthenticationResult(AuthenticationResult.UNSUPPORTED_TAG, version.status, -1);
            }
            int hardwareMajor = version.data[3] & 0xFF;
            if (hardwareMajor != 0x11 && hardwareMajor != 0x22 && hardwareMajor != 0x33) {
                return new AuthenticationResult(AuthenticationResult.UNSUPPORTED_TAG, version.status, hardwareMajor);
            }
            Arrays.fill(version.data, (byte) 0);

            Response selected = exchange(isoDep, INS_SELECT_APPLICATION, aid, deadlineNanos);
            if (!isSuccess(selected.status)) {
                Arrays.fill(selected.data, (byte) 0);
                return new AuthenticationResult(AuthenticationResult.APP_SELECT_FAILED, selected.status, hardwareMajor);
            }
            Arrays.fill(selected.data, (byte) 0);

            Response settingsResponse = exchange(isoDep, INS_GET_KEY_SETTINGS, null, deadlineNanos);
            if (!isSuccess(settingsResponse.status) || settingsResponse.data.length < 2) {
                int status = settingsResponse.status;
                Arrays.fill(settingsResponse.data, (byte) 0);
                return new AuthenticationResult(AuthenticationResult.KEY_SETTINGS_UNAVAILABLE, status, hardwareMajor);
            }
            keySettings = settingsResponse.data;
            int algorithm = keyAlgorithmCode(keySettings[1] & 0xFF);
            int keyCount = applicationKeyCount(keySettings[1] & 0xFF);
            if (algorithm != 2) {
                return new AuthenticationResult(AuthenticationResult.UNSUPPORTED_KEY_TYPE, settingsResponse.status, hardwareMajor);
            }
            if (keyNumber < 0 || keyNumber >= keyCount || keyNumber > 13) {
                return new AuthenticationResult(AuthenticationResult.INVALID_KEY_NUMBER, settingsResponse.status, hardwareMajor);
            }

            Response first = exchange(isoDep, INS_AUTHENTICATE_AES,
                    new byte[] {(byte) keyNumber}, deadlineNanos);
            if (first.status != 0x91AF || first.data.length != 16) {
                int status = first.status;
                Arrays.fill(first.data, (byte) 0);
                return new AuthenticationResult(first.status == 0x91AE
                        ? AuthenticationResult.AUTHENTICATION_REJECTED
                        : AuthenticationResult.CARD_RESPONSE_INVALID, status, hardwareMajor);
            }
            encryptedRndB = first.data;
            rndB = aesCbc(false, key, zeroIv, encryptedRndB);
            new SecureRandom().nextBytes(rndA);
            rotatedRndB = rotateLeftOne(rndB);
            challenge = new byte[32];
            System.arraycopy(rndA, 0, challenge, 0, 16);
            System.arraycopy(rotatedRndB, 0, challenge, 16, 16);
            encryptedChallenge = aesCbc(true, key, encryptedRndB, challenge);

            Response second = exchange(isoDep, INS_ADDITIONAL_FRAME, encryptedChallenge, deadlineNanos);
            if (second.status != 0x9100 || second.data.length != 16) {
                int status = second.status;
                Arrays.fill(second.data, (byte) 0);
                return new AuthenticationResult(second.status == 0x91AE
                        ? AuthenticationResult.AUTHENTICATION_REJECTED
                        : AuthenticationResult.CARD_RESPONSE_INVALID, status, hardwareMajor);
            }
            encryptedRndA = second.data;
            verificationIv = Arrays.copyOfRange(encryptedChallenge, encryptedChallenge.length - 16,
                    encryptedChallenge.length);
            byte[] decryptedRndA = aesCbc(false, key, verificationIv, encryptedRndA);
            rotatedRndA = rotateLeftOne(rndA);
            boolean verified = constantTimeEquals(decryptedRndA, rotatedRndA);
            Arrays.fill(decryptedRndA, (byte) 0);
            if (!verified) {
                return new AuthenticationResult(AuthenticationResult.AUTHENTICATION_REJECTED,
                        second.status, hardwareMajor);
            }

            // DESFire AES EV1 session-key derivation. This key is intentionally not retained
            // by the UI; the next milestone will consume it in a same-field secure-messaging flow.
            sessionKey = new byte[16];
            System.arraycopy(rndA, 0, sessionKey, 0, 4);
            System.arraycopy(rndB, 0, sessionKey, 4, 4);
            System.arraycopy(rndA, 12, sessionKey, 8, 4);
            System.arraycopy(rndB, 12, sessionKey, 12, 4);
            return new AuthenticationResult(AuthenticationResult.SUCCESS, second.status, hardwareMajor);
        } catch (SocketTimeoutException timeout) {
            return new AuthenticationResult(AuthenticationResult.COMMUNICATION_FAILED, -1, -1);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new AuthenticationResult(AuthenticationResult.COMMUNICATION_FAILED, -1, -1);
        } finally {
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
            Arrays.fill(key, (byte) 0);
            Arrays.fill(zeroIv, (byte) 0);
            clear(encryptedRndB);
            clear(rndB);
            Arrays.fill(rndA, (byte) 0);
            clear(rotatedRndB);
            clear(challenge);
            clear(encryptedChallenge);
            clear(encryptedRndA);
            clear(verificationIv);
            clear(rotatedRndA);
            clear(sessionKey);
            clear(keySettings);
        }
    }

    private static byte[] aesCbc(boolean encrypt, byte[] key, byte[] iv, byte[] input)
            throws GeneralSecurityException {
        if (input == null || input.length == 0 || (input.length & 15) != 0 || iv == null || iv.length != 16) {
            throw new GeneralSecurityException("Invalid AES-CBC block input");
        }
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(input);
    }

    private static byte[] rotateLeftOne(byte[] source) {
        byte[] rotated = new byte[source.length];
        if (source.length > 1) System.arraycopy(source, 1, rotated, 0, source.length - 1);
        rotated[rotated.length - 1] = source[0];
        return rotated;
    }

    private static boolean constantTimeEquals(byte[] first, byte[] second) {
        if (first == null || second == null || first.length != second.length) return false;
        int diff = 0;
        for (int i = 0; i < first.length; i++) diff |= first[i] ^ second[i];
        return diff == 0;
    }

    private static void clear(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }

    private static Result inspectNativePlus(Tag tag) {
        NfcA nfcA = NfcA.get(tag);
        if (nfcA == null) {
            Result hinted = new Result(Result.FAMILY_PLUS, new byte[0]);
            hinted.versionConfirmed = false;
            return hinted;
        }
        boolean connected = false;
        long deadlineNanos = System.nanoTime() + MAX_DISCOVERY_MILLIS * 1_000_000L;
        try {
            nfcA.setTimeout(remainingTimeoutMillis(deadlineNanos));
            nfcA.connect();
            connected = true;
            List<byte[]> frames = new ArrayList<>();
            nfcA.setTimeout(remainingTimeoutMillis(deadlineNanos));
            byte[] response = nfcA.transceive(new byte[] {(byte) INS_GET_VERSION});
            for (int i = 0; i < MAX_CHAIN_FRAMES; i++) {
                if (response == null || response.length < 2) return null;
                int status = response[response.length - 1] & 0xFF;
                frames.add(Arrays.copyOf(response, response.length - 1));
                if (status == 0x00) break;
                if (status != 0xAF || i == MAX_CHAIN_FRAMES - 1) return null;
                nfcA.setTimeout(remainingTimeoutMillis(deadlineNanos));
                response = nfcA.transceive(new byte[] {(byte) INS_ADDITIONAL_FRAME});
            }
            int total = 0;
            for (byte[] frame : frames) total += frame.length;
            byte[] version = new byte[total];
            int position = 0;
            for (byte[] frame : frames) {
                System.arraycopy(frame, 0, version, position, frame.length);
                position += frame.length;
                Arrays.fill(frame, (byte) 0);
            }
            if (version.length < 7 || (version[1] & 0x0F) != FAMILY_PLUS) {
                Arrays.fill(version, (byte) 0);
                return null;
            }
            Result result = new Result(Result.FAMILY_PLUS, version);
            Arrays.fill(version, (byte) 0);
            return result;
        } catch (IOException | RuntimeException ignored) {
            Result hinted = new Result(Result.FAMILY_PLUS, new byte[0]);
            hinted.versionConfirmed = false;
            return hinted;
        } finally {
            if (connected) try { nfcA.close(); } catch (IOException ignored) { }
        }
    }

    private static Chained exchangeChained(IsoDep isoDep, int command, byte[] data, int maxFrames,
                                            long deadlineNanos) throws IOException {
        Response first = exchange(isoDep, command, data, deadlineNanos);
        if (first.status != 0x91AF && first.status != 0x9100) {
            return new Chained(first.data, first.status, false);
        }
        byte[] aggregate = first.data;
        int status = first.status;
        int frames = 1;
        while (status == 0x91AF && frames < maxFrames) {
            Response next = exchange(isoDep, INS_ADDITIONAL_FRAME, null, deadlineNanos);
            aggregate = concat(aggregate, next.data);
            status = next.status;
            frames++;
            if (status != 0x91AF && status != 0x9100) break;
        }
        boolean complete = status == 0x9100;
        return new Chained(aggregate, status, complete);
    }

    private static Response exchange(IsoDep isoDep, int command, byte[] data, long deadlineNanos) throws IOException {
        isoDep.setTimeout(remainingTimeoutMillis(deadlineNanos));
        int length = data == null ? 0 : data.length;
        // Case-2 wrapped APDU has a single Le byte; data commands have Lc + data + Le.
        byte[] apdu = length == 0 ? new byte[5] : new byte[6 + length];
        apdu[0] = (byte) 0x90;
        apdu[1] = (byte) command;
        apdu[2] = 0;
        apdu[3] = 0;
        if (length == 0) {
            apdu[4] = 0;
        } else {
            apdu[4] = (byte) length;
            System.arraycopy(data, 0, apdu, 5, length);
            apdu[5 + length] = 0;
        }
        byte[] raw = isoDep.transceive(apdu);
        Arrays.fill(apdu, (byte) 0);
        if (raw == null || raw.length < 2) return new Response(new byte[0], -1);
        int status = ((raw[raw.length - 2] & 0xFF) << 8) | (raw[raw.length - 1] & 0xFF);
        byte[] payload = Arrays.copyOf(raw, raw.length - 2);
        Arrays.fill(raw, (byte) 0);
        return new Response(payload, status);
    }

    private static int mapFamily(int code) {
        if (code == FAMILY_DESFIRE) return Result.FAMILY_DESFIRE;
        if (code == FAMILY_PLUS) return Result.FAMILY_PLUS;
        if (code == FAMILY_DESFIRE_LIGHT) return Result.FAMILY_DESFIRE_LIGHT;
        return 0;
    }

    private static boolean isSuccess(int status) { return status == 0x9100; }

    private static boolean deadlineExpired(long deadlineNanos) {
        return System.nanoTime() >= deadlineNanos;
    }

    private static int remainingTimeoutMillis(long deadlineNanos) throws SocketTimeoutException {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0) throw new SocketTimeoutException("MIFARE discovery deadline reached");
        long remainingMillis = (remainingNanos + 999_999L) / 1_000_000L;
        return (int) Math.max(1L, Math.min((long) ISO_DEP_TIMEOUT_MS, remainingMillis));
    }

    /** Decode MaxNoOfKeys crypto type from bits 7..6; bits 3..0 carry the app key count. */
    static int keyAlgorithmCode(int maxNoOfKeys) {
        switch (maxNoOfKeys & 0xC0) {
            case 0x00: return 0; // DES / 2K3DES
            case 0x40: return 1; // 3K3DES
            case 0x80: return 2; // AES-128
            default: return -1; // Reserved encoding
        }
    }

    static int applicationKeyCount(int maxNoOfKeys) {
        return maxNoOfKeys & 0x0F;
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] a = first == null ? new byte[0] : first;
        byte[] b = second == null ? new byte[0] : second;
        byte[] joined = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, joined, a.length, b.length);
        Arrays.fill(a, (byte) 0);
        Arrays.fill(b, (byte) 0);
        return joined;
    }

    private static long littleEndian24(byte[] bytes, int offset) {
        if (bytes == null || offset < 0 || offset + 2 >= bytes.length) return -1;
        return (bytes[offset] & 0xFFL) | ((bytes[offset + 1] & 0xFFL) << 8)
                | ((bytes[offset + 2] & 0xFFL) << 16);
    }

    private static long littleEndianSigned32(byte[] bytes, int offset) {
        if (bytes == null || offset < 0 || offset + 3 >= bytes.length) return Long.MIN_VALUE;
        return (bytes[offset] & 0xFFL) | ((bytes[offset + 1] & 0xFFL) << 8)
                | ((bytes[offset + 2] & 0xFFL) << 16) | ((long) bytes[offset + 3] << 24);
    }
}
