package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.IsoDep;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * NTAG 424 DNA EV2 authentication diagnostics.
 *
 * Performs one caller-key-only AuthenticateEV2First exchange, verifies the card's rotated
 * RndA proof, derives the EV2 session MAC key, and verifies the MAC-protected GetKeyVersion
 * response. It does not change card configuration, keys, files, or SDM settings.
 */
final class Ntag424SecureReader {
    private static final byte[] NDEF_AID = hex("D2760000850101");
    private static final int INS_GET_VERSION = 0x60;
    private static final int INS_ADDITIONAL_FRAME = 0xAF;
    private static final int INS_AUTHENTICATE_EV2_FIRST = 0x71;
    private static final int INS_GET_KEY_VERSION = 0x64;
    private static final int INS_GET_FILE_SETTINGS = 0xF5;
    private static final int INS_READ_SIG = 0x3C;
    private static final int INS_GET_CARD_UID = 0x51;
    private static final byte NDEF_FILE_NUMBER = 0x02;
    private static final int MAX_RESPONSE_BYTES = 96;

    private Ntag424SecureReader() { }

    static final class Result {
        static final int SUCCESS = 0;
        static final int INVALID_REQUEST = 1;
        static final int UNSUPPORTED_TAG = 2;
        static final int APPLICATION_SELECT_FAILED = 3;
        static final int AUTHENTICATION_REJECTED = 4;
        static final int INVALID_CARD_RESPONSE = 5;
        static final int SECURE_MESSAGING_FAILED = 6;
        static final int COMMUNICATION_FAILED = 7;
        static final int ORIGINALITY_CHECK_FAILED = 8;

        final int code;
        final int statusWord;
        final int keyNumber;
        final int keyVersion;
        final int fileSettingsStatus;
        final int fileType;
        final int fileOption;
        final int accessRights;
        final int fileSize;
        final int communicationMode;
        final boolean hasFileSettings;
        final boolean sdmEnabled;
        final int ndefReadStatus;
        final byte[] ndefMessage;
        final int originalityStatus;
        final boolean originalityVerified;
        final boolean uidRecoveredFromRandomId;
        final String stage;

        Result(int code, int statusWord, int keyNumber, int keyVersion, String stage) {
            this(code, statusWord, keyNumber, keyVersion, -1, -1, -1, -1, -1, -1,
                    false, false, -1, null, -1, false, stage);
        }

        Result(int code, int statusWord, int keyNumber, int keyVersion,
               int fileSettingsStatus, int fileType, int fileOption, int accessRights,
               int fileSize, int communicationMode, boolean hasFileSettings,
               boolean sdmEnabled, String stage) {
            this(code, statusWord, keyNumber, keyVersion, fileSettingsStatus, fileType,
                    fileOption, accessRights, fileSize, communicationMode, hasFileSettings,
                    sdmEnabled, -1, null, -1, false, stage);
        }

        Result(int code, int statusWord, int keyNumber, int keyVersion,
               int fileSettingsStatus, int fileType, int fileOption, int accessRights,
               int fileSize, int communicationMode, boolean hasFileSettings,
               boolean sdmEnabled, int ndefReadStatus, byte[] ndefMessage, String stage) {
            this(code, statusWord, keyNumber, keyVersion, fileSettingsStatus, fileType, fileOption,
                    accessRights, fileSize, communicationMode, hasFileSettings, sdmEnabled,
                    ndefReadStatus, ndefMessage, -1, false, stage);
        }

        Result(int code, int statusWord, int keyNumber, int keyVersion,
               int fileSettingsStatus, int fileType, int fileOption, int accessRights,
               int fileSize, int communicationMode, boolean hasFileSettings, boolean sdmEnabled,
               int ndefReadStatus, byte[] ndefMessage, int originalityStatus,
               boolean originalityVerified, String stage) {
            this(code, statusWord, keyNumber, keyVersion, fileSettingsStatus, fileType,
                    fileOption, accessRights, fileSize, communicationMode, hasFileSettings,
                    sdmEnabled, ndefReadStatus, ndefMessage, originalityStatus,
                    originalityVerified, stage, false);
        }

        Result(int code, int statusWord, int keyNumber, int keyVersion,
               int fileSettingsStatus, int fileType, int fileOption, int accessRights,
               int fileSize, int communicationMode, boolean hasFileSettings, boolean sdmEnabled,
               int ndefReadStatus, byte[] ndefMessage, int originalityStatus,
               boolean originalityVerified, String stage, boolean uidRecoveredFromRandomId) {
            this.code = code;
            this.statusWord = statusWord;
            this.keyNumber = keyNumber;
            this.keyVersion = keyVersion;
            this.fileSettingsStatus = fileSettingsStatus;
            this.fileType = fileType;
            this.fileOption = fileOption;
            this.accessRights = accessRights;
            this.fileSize = fileSize;
            this.communicationMode = communicationMode;
            this.hasFileSettings = hasFileSettings;
            this.sdmEnabled = sdmEnabled;
            this.ndefReadStatus = ndefReadStatus;
            this.ndefMessage = ndefMessage == null ? null : ndefMessage.clone();
            this.originalityStatus = originalityStatus;
            this.originalityVerified = originalityVerified;
            this.uidRecoveredFromRandomId = uidRecoveredFromRandomId;
            this.stage = stage;
        }

        boolean isSuccess() { return code == SUCCESS; }
    }

    static Result authenticate(Tag tag, int keyNumber, byte[] suppliedKey) {
        if (tag == null || suppliedKey == null || suppliedKey.length != 16
                || keyNumber < 0 || keyNumber > 4) {
            return new Result(Result.INVALID_REQUEST, -1, keyNumber, -1, "input");
        }
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) return new Result(Result.UNSUPPORTED_TAG, -1, keyNumber, -1, "ISO-DEP");

        byte[] key = suppliedKey.clone();
        byte[] encryptedRndB = null;
        byte[] rndB = null;
        byte[] rndA = new byte[16];
        byte[] rotatedRndB = null;
        byte[] challenge = null;
        byte[] encryptedChallenge = null;
        byte[] encryptedResponse = null;
        byte[] plaintextResponse = null;
        byte[] transactionId = null;
        byte[] rotatedRndA = null;
        byte[] sessionVectorMac = null;
        byte[] sessionMacKey = null;
        byte[] commandMacInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] commandData = null;
        byte[] keyVersionResponse = null;
        byte[] responseData = null;
        byte[] receivedResponseMac = null;
        byte[] responseMacInput = null;
        byte[] responseMacFull = null;
        byte[] expectedResponseMac = null;
        byte[] fileSettingsCommandInput = null;
        byte[] fileSettingsCommandMacFull = null;
        byte[] fileSettingsCommandMac = null;
        byte[] fileSettingsCommandData = null;
        byte[] fileSettingsResponse = null;
        byte[] fileSettingsData = null;
        byte[] fileSettingsReceivedMac = null;
        byte[] fileSettingsResponseMacInput = null;
        byte[] fileSettingsResponseMacFull = null;
        byte[] fileSettingsExpectedMac = null;
        byte[] sessionEncVector = null;
        byte[] sessionEncKey = null;
        byte[] ndefFileData = null;
        byte[] ndefMessage = null;
        byte[] selectedUid = null;
        boolean originalityVerified = false;
        boolean uidRecoveredFromRandomId = false;
        int originalityStatus = -1;
        int firstReadCommandCounter = 2;
        boolean connected = false;
        long deadlineNanos = System.nanoTime() + 12_000_000_000L;
        try {
            isoDep.setTimeout(5000);
            isoDep.connect();
            connected = true;

            byte[] select = new byte[] {
                    0x00, (byte) 0xA4, 0x04, 0x00, 0x07,
                    NDEF_AID[0], NDEF_AID[1], NDEF_AID[2], NDEF_AID[3],
                    NDEF_AID[4], NDEF_AID[5], NDEF_AID[6], 0x00
            };
            byte[] selectResponse = isoDep.transceive(select);
            clear(select);
            if (!hasStatus(selectResponse, 0x90, 0x00)) {
                int status = statusWord(selectResponse);
                clear(selectResponse);
                return new Result(Result.APPLICATION_SELECT_FAILED, status, keyNumber,
                        -1, "select NDEF application");
            }
            clear(selectResponse);

            if (!verifyNtag424GetVersion(isoDep, deadlineNanos)) {
                return new Result(Result.UNSUPPORTED_TAG, -1, keyNumber, -1, "GetVersion");
            }

            byte[] authData = new byte[] {(byte) keyNumber, 0x00}; // no PCDcap2 supplied
            Response first = exchangeNative(isoDep, INS_AUTHENTICATE_EV2_FIRST, authData, deadlineNanos);
            clear(authData);
            if (first.status != 0x91AF || first.data.length != 16) {
                int status = first.status;
                clear(first.data);
                return new Result(status == 0x91AE ? Result.AUTHENTICATION_REJECTED
                        : Result.INVALID_CARD_RESPONSE, status, keyNumber, -1, "AuthenticateEV2First part 1");
            }
            encryptedRndB = first.data;
            rndB = aesCbc(false, key, new byte[16], encryptedRndB);
            clear(encryptedRndB);
            encryptedRndB = null;
            new SecureRandom().nextBytes(rndA);
            rotatedRndB = rotateLeftOne(rndB);
            challenge = new byte[32];
            System.arraycopy(rndA, 0, challenge, 0, 16);
            System.arraycopy(rotatedRndB, 0, challenge, 16, 16);
            encryptedChallenge = aesCbc(true, key, new byte[16], challenge);

            Response second = exchangeNative(isoDep, INS_ADDITIONAL_FRAME,
                    encryptedChallenge, deadlineNanos);
            if (second.status != 0x9100 || second.data.length != 32) {
                int status = second.status;
                clear(second.data);
                return new Result(status == 0x91AE ? Result.AUTHENTICATION_REJECTED
                        : Result.INVALID_CARD_RESPONSE, status, keyNumber, -1,
                        "AuthenticateEV2First part 2");
            }
            encryptedResponse = second.data;
            plaintextResponse = aesCbc(false, key, new byte[16], encryptedResponse);
            transactionId = Arrays.copyOfRange(plaintextResponse, 0, 4);
            rotatedRndA = rotateLeftOne(rndA);
            byte[] receivedRotatedRndA = Arrays.copyOfRange(plaintextResponse, 4, 20);
            boolean proofValid = constantTimeEquals(rotatedRndA, receivedRotatedRndA);
            clear(receivedRotatedRndA);
            if (!proofValid) {
                return new Result(Result.AUTHENTICATION_REJECTED, second.status, keyNumber, -1,
                        "card challenge proof");
            }

            sessionVectorMac = deriveEv2SessionVector((byte) 0x5A, (byte) 0xA5, rndA, rndB);
            sessionMacKey = aesCmac(key, sessionVectorMac);
            sessionEncVector = deriveEv2SessionVector((byte) 0xA5, (byte) 0x5A, rndA, rndB);
            sessionEncKey = aesCmac(key, sessionEncVector);
            // GetKeyVersion is a CommMode.MAC command. CmdCtr starts at zero after First auth.
            commandMacInput = new byte[] {
                    (byte) INS_GET_KEY_VERSION, 0x00, 0x00,
                    transactionId[0], transactionId[1], transactionId[2], transactionId[3],
                    (byte) keyNumber
            };
            commandMacFull = aesCmac(sessionMacKey, commandMacInput);
            commandMac = truncateEv2Mac(commandMacFull);
            commandData = new byte[9];
            commandData[0] = (byte) keyNumber;
            System.arraycopy(commandMac, 0, commandData, 1, 8);

            Response keyVersion = exchangeNative(isoDep, INS_GET_KEY_VERSION, commandData, deadlineNanos);
            if (keyVersion.status != 0x9100 || keyVersion.data.length != 9) {
                int status = keyVersion.status;
                clear(keyVersion.data);
                return new Result(Result.SECURE_MESSAGING_FAILED, status, keyNumber, -1,
                        "GetKeyVersion response");
            }
            keyVersionResponse = keyVersion.data;
            responseData = Arrays.copyOf(keyVersionResponse, 1);
            receivedResponseMac = Arrays.copyOfRange(keyVersionResponse, 1, 9);
            responseMacInput = buildEv2ResponseMacInput(keyVersion.status, 1, transactionId, responseData);
            responseMacFull = aesCmac(sessionMacKey, responseMacInput);
            expectedResponseMac = truncateEv2Mac(responseMacFull);
            if (!constantTimeEquals(expectedResponseMac, receivedResponseMac)) {
                return new Result(Result.SECURE_MESSAGING_FAILED, keyVersion.status, keyNumber, -1,
                        "GetKeyVersion MAC verification");
            }

            // Read the NDEF file settings (file number 2) with the same EV2 session.
            // GetKeyVersion consumed command counter 0, so GetFileSettings uses counter 1.
            fileSettingsCommandInput = new byte[] {
                    (byte) INS_GET_FILE_SETTINGS, 0x01, 0x00,
                    transactionId[0], transactionId[1], transactionId[2], transactionId[3],
                    NDEF_FILE_NUMBER
            };
            fileSettingsCommandMacFull = aesCmac(sessionMacKey, fileSettingsCommandInput);
            fileSettingsCommandMac = truncateEv2Mac(fileSettingsCommandMacFull);
            fileSettingsCommandData = new byte[9];
            fileSettingsCommandData[0] = NDEF_FILE_NUMBER;
            System.arraycopy(fileSettingsCommandMac, 0, fileSettingsCommandData, 1, 8);

            Response fileSettings = exchangeNative(isoDep, INS_GET_FILE_SETTINGS,
                    fileSettingsCommandData, deadlineNanos);
            if (fileSettings.status != 0x9100 || fileSettings.data.length < 15) {
                int status = fileSettings.status;
                clear(fileSettings.data);
                return new Result(Result.SUCCESS, keyVersion.status, keyNumber,
                        responseData[0] & 0xFF, status, -1, -1, -1, -1, -1,
                        false, false, "EV2First + GetKeyVersion verified; GetFileSettings unavailable");
            }
            fileSettingsResponse = fileSettings.data;
            int settingsLength = fileSettingsResponse.length - 8;
            fileSettingsData = Arrays.copyOf(fileSettingsResponse, settingsLength);
            fileSettingsReceivedMac = Arrays.copyOfRange(fileSettingsResponse,
                    settingsLength, fileSettingsResponse.length);
            fileSettingsResponseMacInput = buildEv2ResponseMacInput(fileSettings.status, 2,
                    transactionId, fileSettingsData);
            fileSettingsResponseMacFull = aesCmac(sessionMacKey, fileSettingsResponseMacInput);
            fileSettingsExpectedMac = truncateEv2Mac(fileSettingsResponseMacFull);
            if (!constantTimeEquals(fileSettingsExpectedMac, fileSettingsReceivedMac)) {
                return new Result(Result.SECURE_MESSAGING_FAILED, fileSettings.status, keyNumber, -1,
                        "GetFileSettings MAC verification");
            }
            if (settingsLength < 7) {
                return new Result(Result.INVALID_CARD_RESPONSE, fileSettings.status, keyNumber, -1,
                        "GetFileSettings response length");
            }
            int fileType = fileSettingsData[0] & 0xFF;
            int fileOption = fileSettingsData[1] & 0xFF;
            int accessRights = (fileSettingsData[2] & 0xFF)
                    | ((fileSettingsData[3] & 0xFF) << 8);
            int fileSize = (fileSettingsData[4] & 0xFF)
                    | ((fileSettingsData[5] & 0xFF) << 8)
                    | ((fileSettingsData[6] & 0xFF) << 16);
            boolean sdmEnabled = (fileOption & 0x40) != 0;
            if ((!sdmEnabled && settingsLength != 7)
                    || (sdmEnabled && settingsLength < 10)) {
                return new Result(Result.INVALID_CARD_RESPONSE, fileSettings.status, keyNumber, -1,
                        "GetFileSettings optional SDM data length");
            }
            int communicationMode = fileOption & 0x03;
            int readAccess = (fileSettingsData[3] >>> 4) & 0x0F;
            int readWriteAccess = (fileSettingsData[2] >>> 4) & 0x0F;
            boolean readPermitted = readAccess == 0x0E || readWriteAccess == 0x0E
                    || readAccess == keyNumber || readWriteAccess == keyNumber;
            if (fileType != 0x00) {
                return new Result(Result.SUCCESS, fileSettings.status, keyNumber,
                        responseData[0] & 0xFF, fileSettings.status, fileType, fileOption,
                        accessRights, fileSize, communicationMode, true, sdmEnabled,
                        -1, null, "Authenticated; NDEF file is not a StandardData file");
            }
            if (!readPermitted) {
                return new Result(Result.SUCCESS, fileSettings.status, keyNumber,
                        responseData[0] & 0xFF, fileSettings.status, fileType, fileOption,
                        accessRights, fileSize, communicationMode, true, sdmEnabled,
                        0x91AE, null, "Authenticated; NDEF file read access requires another key");
            }
            if (fileSize < 2 || fileSize > 4096 || communicationMode == 2) {
                return new Result(Result.SUCCESS, fileSettings.status, keyNumber,
                        responseData[0] & 0xFF, fileSettings.status, fileType, fileOption,
                        accessRights, fileSize, communicationMode, true, sdmEnabled,
                        -1, null, "Authenticated; NDEF file size or communication mode unsupported");
            }

            // Read_Sig is a CommMode.Full command while EV2 authentication is active.
            // When Random ID is enabled, retrieve the permanent UID first with the Full-mode
            // GetCardUID command (0x51); never verify the NXP signature against the 4-byte RID.
            selectedUid = tag.getId();
            int originalityCommandCounter = 2;
            if (selectedUid == null || selectedUid.length != 7) {
                GetCardUidOutcome permanentUid = getPermanentCardUid(isoDep, sessionMacKey,
                        sessionEncKey, transactionId, 2, deadlineNanos);
                if (!permanentUid.secureMessagingVerified || permanentUid.uid == null) {
                    return new Result(Result.ORIGINALITY_CHECK_FAILED, permanentUid.status,
                            keyNumber, responseData[0] & 0xFF, fileSettings.status, fileType,
                            fileOption, accessRights, fileSize, communicationMode, true,
                            sdmEnabled, -1, null, permanentUid.status, false,
                            "GetCardUID Full secure messaging verification failed");
                }
                clear(selectedUid);
                selectedUid = permanentUid.uid;
                uidRecoveredFromRandomId = true;
                originalityCommandCounter = 3;
            }
            ReadSigOutcome originality = readOriginalitySignature(isoDep, sessionMacKey,
                    sessionEncKey, transactionId, selectedUid, originalityCommandCounter,
                    deadlineNanos);
            originalityStatus = originality.status;
            if (!originality.secureMessagingVerified) {
                return new Result(Result.ORIGINALITY_CHECK_FAILED, originality.status,
                        keyNumber, responseData[0] & 0xFF, fileSettings.status, fileType,
                        fileOption, accessRights, fileSize, communicationMode, true,
                        sdmEnabled, -1, null, originalityStatus, false,
                        "Read_Sig Full secure messaging verification failed");
            }
            originalityVerified = originality.signatureVerified;
            firstReadCommandCounter = originalityCommandCounter + 1;

            NdefRead read = readNdefFile(isoDep, sessionMacKey, sessionEncKey,
                    transactionId, 2, fileSize, communicationMode, firstReadCommandCounter,
                    deadlineNanos);
            if (read != null && read.status == 0x9100 && read.fileBytes != null
                    && read.fileBytes.length >= 2) {
                int nlen = ((read.fileBytes[0] & 0xFF) << 8) | (read.fileBytes[1] & 0xFF);
                if (nlen <= read.fileBytes.length - 2) {
                    ndefMessage = Arrays.copyOfRange(read.fileBytes, 2, 2 + nlen);
                } else {
                    read.status = -2; // Invalid NLEN: the file data was authenticated but malformed.
                }
            } else if (read != null && read.status == 0x9100) {
                read.status = -2;
            }
            int readStatus = read == null ? -1 : read.status;
            clear(ndefFileData);
            if (read != null) {
                ndefFileData = read.fileBytes;
                if (read.fileBytes != null) Arrays.fill(read.fileBytes, (byte) 0);
            }
            return new Result(Result.SUCCESS, fileSettings.status, keyNumber,
                    responseData[0] & 0xFF, fileSettings.status, fileType, fileOption,
                    accessRights, fileSize, communicationMode, true, sdmEnabled,
                    readStatus, ndefMessage, originalityStatus, originalityVerified,
                    readStatus == 0x9100 ? "EV2First + GetKeyVersion + GetFileSettings + GetCardUID/Read_Sig + NDEF ReadData verified"
                            : "EV2First and file settings verified; NDEF ReadData not completed",
                    uidRecoveredFromRandomId);
        } catch (SocketTimeoutException timeout) {
            return new Result(Result.COMMUNICATION_FAILED, -1, keyNumber, -1, "timeout");
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new Result(Result.COMMUNICATION_FAILED, -1, keyNumber, -1, "NFC/AES exchange");
        } finally {
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
            clear(key);
            clear(encryptedRndB);
            clear(rndB);
            clear(rndA);
            clear(rotatedRndB);
            clear(challenge);
            clear(encryptedChallenge);
            clear(encryptedResponse);
            clear(plaintextResponse);
            clear(transactionId);
            clear(rotatedRndA);
            clear(sessionVectorMac);
            clear(sessionMacKey);
            clear(commandMacInput);
            clear(commandMacFull);
            clear(commandMac);
            clear(commandData);
            clear(keyVersionResponse);
            clear(responseData);
            clear(receivedResponseMac);
            clear(responseMacInput);
            clear(responseMacFull);
            clear(expectedResponseMac);
            clear(fileSettingsCommandInput);
            clear(fileSettingsCommandMacFull);
            clear(fileSettingsCommandMac);
            clear(fileSettingsCommandData);
            clear(fileSettingsResponse);
            clear(fileSettingsData);
            clear(fileSettingsReceivedMac);
            clear(fileSettingsResponseMacInput);
            clear(fileSettingsResponseMacFull);
            clear(fileSettingsExpectedMac);
            clear(sessionEncVector);
            clear(sessionEncKey);
            clear(ndefFileData);
            clear(ndefMessage);
            clear(selectedUid);
        }
    }

    private static final class ReadSigOutcome {
        final int status;
        final boolean secureMessagingVerified;
        final boolean signatureVerified;
        ReadSigOutcome(int status, boolean secureMessagingVerified, boolean signatureVerified) {
            this.status = status;
            this.secureMessagingVerified = secureMessagingVerified;
            this.signatureVerified = signatureVerified;
        }
    }

    private static final class GetCardUidOutcome {
        final int status;
        final boolean secureMessagingVerified;
        final byte[] uid;
        GetCardUidOutcome(int status, boolean secureMessagingVerified, byte[] uid) {
            this.status = status;
            this.secureMessagingVerified = secureMessagingVerified;
            this.uid = uid == null ? null : uid.clone();
        }
    }

    /**
     * GetCardUID is CommMode.Full for Random ID cards. It carries only the command MAC,
     * while its seven-byte UID response is ISO9797-1 method-2 padded, encrypted and MACed.
     */
    private static GetCardUidOutcome getPermanentCardUid(IsoDep isoDep, byte[] macKey,
                                                           byte[] encKey, byte[] ti,
                                                           int commandCounter,
                                                           long deadlineNanos) {
        byte[] commandInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] responseData = null;
        byte[] encryptedUid = null;
        byte[] receivedMac = null;
        byte[] responseInput = null;
        byte[] responseMacFull = null;
        byte[] expectedMac = null;
        byte[] responseIvInput = null;
        byte[] responseIv = null;
        byte[] decryptedUid = null;
        byte[] uid = null;
        try {
            if (isoDep == null || macKey == null || macKey.length != 16
                    || encKey == null || encKey.length != 16 || ti == null || ti.length != 4
                    || commandCounter < 0 || commandCounter >= 0xFFFF) {
                return new GetCardUidOutcome(-1, false, null);
            }
            commandInput = buildEv2CommandMacInput(INS_GET_CARD_UID, commandCounter, ti, null);
            commandMacFull = aesCmac(macKey, commandInput);
            commandMac = truncateEv2Mac(commandMacFull);
            Response response = exchangeNative(isoDep, INS_GET_CARD_UID, commandMac, deadlineNanos);
            if (response.status != 0x9100 || response.data.length != 24) {
                int status = response.status;
                clear(response.data);
                return new GetCardUidOutcome(status, false, null);
            }
            responseData = response.data;
            encryptedUid = Arrays.copyOf(responseData, 16);
            receivedMac = Arrays.copyOfRange(responseData, 16, 24);
            responseInput = buildEv2ResponseMacInput(response.status, commandCounter + 1,
                    ti, encryptedUid);
            responseMacFull = aesCmac(macKey, responseInput);
            expectedMac = truncateEv2Mac(responseMacFull);
            if (!constantTimeEquals(expectedMac, receivedMac)) {
                return new GetCardUidOutcome(-3, false, null);
            }
            responseIvInput = buildEv2EncryptionIvInput((byte) 0x5A, (byte) 0xA5,
                    ti, commandCounter + 1);
            responseIv = aesEcb(encKey, responseIvInput);
            decryptedUid = aesCbc(false, encKey, responseIv, encryptedUid);
            if (!hasIso9797Method2Padding(decryptedUid, 7)) {
                return new GetCardUidOutcome(-4, false, null);
            }
            uid = Arrays.copyOf(decryptedUid, 7);
            return new GetCardUidOutcome(response.status, true, uid);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new GetCardUidOutcome(-1, false, null);
        } finally {
            clear(commandInput); clear(commandMacFull); clear(commandMac);
            clear(responseData); clear(encryptedUid); clear(receivedMac);
            clear(responseInput); clear(responseMacFull); clear(expectedMac);
            clear(responseIvInput); clear(responseIv); clear(decryptedUid); clear(uid);
        }
    }

    /** Read_Sig uses EV2 CommMode.Full during an active authentication session. */
    private static ReadSigOutcome readOriginalitySignature(IsoDep isoDep, byte[] macKey,
                                                             byte[] encKey, byte[] ti, byte[] uid,
                                                             int commandCounter,
                                                             long deadlineNanos) {
        byte[] plainCommand = new byte[] {0x00};
        byte[] paddedCommand = null;
        byte[] commandIvInput = null;
        byte[] commandIv = null;
        byte[] encryptedCommand = null;
        byte[] commandInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] commandData = null;
        byte[] responseData = null;
        byte[] encryptedSignature = null;
        byte[] receivedMac = null;
        byte[] responseInput = null;
        byte[] responseMacFull = null;
        byte[] expectedMac = null;
        byte[] responseIvInput = null;
        byte[] responseIv = null;
        byte[] decryptedSignature = null;
        byte[] signature = null;
        try {
            if (isoDep == null || macKey == null || macKey.length != 16
                    || encKey == null || encKey.length != 16 || ti == null || ti.length != 4
                    || uid == null || uid.length != 7 || commandCounter < 0
                    || commandCounter >= 0xFFFF) {
                return new ReadSigOutcome(-1, false, false);
            }
            paddedCommand = iso9797Method2Pad(plainCommand);
            commandIvInput = buildEv2EncryptionIvInput((byte) 0xA5, (byte) 0x5A,
                    ti, commandCounter);
            commandIv = aesEcb(encKey, commandIvInput);
            encryptedCommand = aesCbc(true, encKey, commandIv, paddedCommand);
            commandInput = buildEv2CommandMacInput(INS_READ_SIG, commandCounter,
                    ti, encryptedCommand);
            commandMacFull = aesCmac(macKey, commandInput);
            commandMac = truncateEv2Mac(commandMacFull);
            commandData = concat(encryptedCommand, commandMac);
            Response response = exchangeNative(isoDep, INS_READ_SIG, commandData, deadlineNanos);
            // The 56-byte signature is padded to four AES blocks, then followed by an 8-byte MAC.
            if (response.status != 0x9100 || response.data.length != 72) {
                int status = response.status;
                clear(response.data);
                return new ReadSigOutcome(status, false, false);
            }
            responseData = response.data;
            encryptedSignature = Arrays.copyOf(responseData, 64);
            receivedMac = Arrays.copyOfRange(responseData, 64, 72);
            responseInput = buildEv2ResponseMacInput(response.status, commandCounter + 1,
                    ti, encryptedSignature);
            responseMacFull = aesCmac(macKey, responseInput);
            expectedMac = truncateEv2Mac(responseMacFull);
            if (!constantTimeEquals(expectedMac, receivedMac)) {
                return new ReadSigOutcome(-3, false, false);
            }
            responseIvInput = buildEv2EncryptionIvInput((byte) 0x5A, (byte) 0xA5,
                    ti, commandCounter + 1);
            responseIv = aesEcb(encKey, responseIvInput);
            decryptedSignature = aesCbc(false, encKey, responseIv, encryptedSignature);
            if (!hasIso9797Method2Padding(decryptedSignature, 56)) {
                return new ReadSigOutcome(-4, false, false);
            }
            signature = Arrays.copyOf(decryptedSignature, 56);
            boolean verified = Ntag424OriginalityVerifier.verify(uid, signature);
            return new ReadSigOutcome(response.status, true, verified);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new ReadSigOutcome(-1, false, false);
        } finally {
            clear(plainCommand); clear(paddedCommand); clear(commandIvInput); clear(commandIv);
            clear(encryptedCommand); clear(commandInput); clear(commandMacFull); clear(commandMac);
            clear(commandData); clear(responseData); clear(encryptedSignature); clear(receivedMac);
            clear(responseInput); clear(responseMacFull); clear(expectedMac);
            clear(responseIvInput); clear(responseIv); clear(decryptedSignature); clear(signature);
        }
    }

    private static byte[] buildEv2EncryptionIvInput(byte label0, byte label1,
                                                      byte[] ti, int commandCounter) {
        byte[] iv = new byte[16];
        iv[0] = label0; iv[1] = label1;
        System.arraycopy(ti, 0, iv, 2, 4);
        iv[6] = (byte) commandCounter;
        iv[7] = (byte) (commandCounter >>> 8);
        return iv;
    }

    private static byte[] iso9797Method2Pad(byte[] data) {
        if (data == null) throw new IllegalArgumentException("Data is required");
        int length = (data.length / 16 + 1) * 16;
        byte[] padded = Arrays.copyOf(data, length);
        padded[data.length] = (byte) 0x80;
        return padded;
    }

    private static boolean hasIso9797Method2Padding(byte[] padded, int contentLength) {
        if (padded == null || contentLength < 0 || contentLength >= padded.length
                || (padded.length & 15) != 0 || (padded[contentLength] & 0xFF) != 0x80) {
            return false;
        }
        int difference = 0;
        for (int i = contentLength + 1; i < padded.length; i++) difference |= padded[i];
        return difference == 0;
    }

    private static final class NdefRead {
        final byte[] fileBytes;
        int status;
        NdefRead(byte[] fileBytes, int status) { this.fileBytes = fileBytes; this.status = status; }
    }

    /**
     * Reads a StandardData NDEF file in bounded ReadData commands. The file's configured
     * communication mode is honored: Plain, MAC, or Full. CmdCtr continues from the two
     * preceding authenticated commands (GetKeyVersion and GetFileSettings).
     */
    private static NdefRead readNdefFile(IsoDep isoDep, byte[] macKey, byte[] encKey,
                                         byte[] ti, int fileNumber, int fileSize,
                                         int communicationMode, int initialCommandCounter,
                                         long deadlineNanos) {
        if (isoDep == null || macKey == null || macKey.length != 16
                || encKey == null || encKey.length != 16 || ti == null || ti.length != 4
                || fileNumber < 0 || fileNumber > 0x1F || fileSize < 2 || fileSize > 4096
                || initialCommandCounter < 2 || initialCommandCounter >= 0xFFFF
                || (communicationMode != 0 && communicationMode != 1 && communicationMode != 3)) {
            return new NdefRead(null, -1);
        }
        byte[] file = new byte[fileSize];
        int offset = 0;
        int commandCounter = initialCommandCounter;
        try {
            while (offset < fileSize) {
                if (commandCounter >= 0xFFFF || System.nanoTime() >= deadlineNanos) {
                    clear(file);
                    return new NdefRead(null, -1);
                }
                int chunkLength = Math.min(32, fileSize - offset);
                byte[] header = new byte[] {
                        (byte) fileNumber,
                        (byte) offset, (byte) (offset >>> 8), (byte) (offset >>> 16),
                        (byte) chunkLength, (byte) (chunkLength >>> 8), (byte) (chunkLength >>> 16)
                };
                byte[] commandInput = null;
                byte[] commandMacFull = null;
                byte[] commandMac = null;
                byte[] commandData = null;
                byte[] responseData = null;
                byte[] payload = null;
                byte[] responseMacInput = null;
                byte[] responseMacFull = null;
                byte[] responseMac = null;
                byte[] expectedResponseMac = null;
                byte[] encryptedPayload = null;
                byte[] decryptedPayload = null;
                byte[] responseIvInput = null;
                byte[] responseIv = null;
                try {
                    if (communicationMode == 0) {
                        commandData = header.clone();
                    } else {
                        commandInput = buildEv2CommandMacInput(0xAD, commandCounter, ti, header);
                        commandMacFull = aesCmac(macKey, commandInput);
                        commandMac = truncateEv2Mac(commandMacFull);
                        commandData = concat(header, commandMac);
                    }
                    Response response = exchangeNative(isoDep, 0xAD, commandData, deadlineNanos);
                    if (response.status != 0x9100) {
                        clear(response.data);
                        clear(file);
                        return new NdefRead(null, response.status);
                    }
                    responseData = response.data;
                    int nextCounter = commandCounter + 1;
                    if (communicationMode == 0) {
                        if (responseData.length != chunkLength) {
                            clear(file);
                            return new NdefRead(null, -2);
                        }
                        payload = responseData.clone();
                    } else {
                        if (responseData.length < 8) {
                            clear(file);
                            return new NdefRead(null, -2);
                        }
                        int payloadLength = responseData.length - 8;
                        encryptedPayload = Arrays.copyOf(responseData, payloadLength);
                        responseMac = Arrays.copyOfRange(responseData, payloadLength, responseData.length);
                        responseMacInput = buildEv2ResponseMacInput(0x9100, nextCounter, ti, encryptedPayload);
                        responseMacFull = aesCmac(macKey, responseMacInput);
                        expectedResponseMac = truncateEv2Mac(responseMacFull);
                        if (!constantTimeEquals(expectedResponseMac, responseMac)) {
                            clear(file);
                            return new NdefRead(null, -3);
                        }
                        if (communicationMode == 1) {
                            if (payloadLength != chunkLength) {
                                clear(file);
                                return new NdefRead(null, -2);
                            }
                            payload = encryptedPayload.clone();
                        } else {
                            int cipherLength = ((chunkLength + 15) / 16) * 16;
                            if (payloadLength != cipherLength || cipherLength == 0
                                    || (cipherLength & 15) != 0) {
                                clear(file);
                                return new NdefRead(null, -2);
                            }
                            responseIvInput = new byte[16];
                            responseIvInput[0] = 0x5A;
                            responseIvInput[1] = (byte) 0xA5;
                            System.arraycopy(ti, 0, responseIvInput, 2, 4);
                            responseIvInput[6] = (byte) nextCounter;
                            responseIvInput[7] = (byte) (nextCounter >>> 8);
                            responseIv = aesEcb(encKey, responseIvInput);
                            decryptedPayload = aesCbc(false, encKey, responseIv, encryptedPayload);
                            if (decryptedPayload.length < chunkLength) {
                                clear(file);
                                return new NdefRead(null, -2);
                            }
                            if ((chunkLength & 15) != 0) {
                                int padIndex = chunkLength;
                                if ((decryptedPayload[padIndex] & 0xFF) != 0x80) {
                                    clear(file);
                                    return new NdefRead(null, -4);
                                }
                                for (int i = padIndex + 1; i < decryptedPayload.length; i++) {
                                    if (decryptedPayload[i] != 0) {
                                        clear(file);
                                        return new NdefRead(null, -4);
                                    }
                                }
                            }
                            payload = Arrays.copyOf(decryptedPayload, chunkLength);
                        }
                    }
                    System.arraycopy(payload, 0, file, offset, chunkLength);
                    offset += chunkLength;
                    commandCounter = nextCounter;
                } finally {
                    clear(header);
                    clear(commandInput);
                    clear(commandMacFull);
                    clear(commandMac);
                    clear(commandData);
                    clear(responseData);
                    clear(payload);
                    clear(responseMacInput);
                    clear(responseMacFull);
                    clear(responseMac);
                    clear(expectedResponseMac);
                    clear(encryptedPayload);
                    clear(decryptedPayload);
                    clear(responseIvInput);
                    clear(responseIv);
                }
            }
            return new NdefRead(file, 0x9100);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            clear(file);
            return new NdefRead(null, -1);
        }
    }

    private static byte[] buildEv2CommandMacInput(int command, int counter, byte[] ti, byte[] header) {
        byte[] input = new byte[7 + (header == null ? 0 : header.length)];
        input[0] = (byte) command;
        input[1] = (byte) counter;
        input[2] = (byte) (counter >>> 8);
        System.arraycopy(ti, 0, input, 3, 4);
        if (header != null) System.arraycopy(header, 0, input, 7, header.length);
        return input;
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] result = new byte[first.length + second.length];
        System.arraycopy(first, 0, result, 0, first.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    private static byte[] aesEcb(byte[] key, byte[] input) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        return cipher.doFinal(input);
    }

    private static boolean verifyNtag424GetVersion(IsoDep isoDep, long deadlineNanos) throws IOException {
        Response first = exchangeNative(isoDep, INS_GET_VERSION, null, deadlineNanos);
        if (first.status != 0x91AF || first.data.length != 7) {
            clear(first.data);
            return false;
        }
        Response second = exchangeNative(isoDep, INS_ADDITIONAL_FRAME, null, deadlineNanos);
        if (second.status != 0x91AF || second.data.length != 7) {
            clear(first.data); clear(second.data);
            return false;
        }
        Response third = exchangeNative(isoDep, INS_ADDITIONAL_FRAME, null, deadlineNanos);
        boolean valid = third.status == 0x9100 && third.data.length >= 13
                && (first.data[0] & 0xFF) == 0x04 && (first.data[1] & 0xFF) == 0x04
                && (second.data[0] & 0xFF) == 0x04 && (second.data[1] & 0xFF) == 0x04
                && (second.data[2] & 0xFF) == 0x02;
        clear(first.data); clear(second.data); clear(third.data);
        return valid;
    }

    private static final class Response {
        final byte[] data;
        final int status;
        Response(byte[] data, int status) { this.data = data; this.status = status; }
    }

    private static Response exchangeNative(IsoDep isoDep, int command, byte[] data,
                                           long deadlineNanos) throws IOException {
        int length = data == null ? 0 : data.length;
        if (length > 0xFF || command < 0 || command > 0xFF) throw new IOException("Invalid native APDU");
        byte[] apdu = new byte[length == 0 ? 5 : length + 6];
        byte[] raw = null;
        try {
            apdu[0] = (byte) 0x90;
            apdu[1] = (byte) command;
            if (length == 0) apdu[4] = 0;
            else {
                apdu[4] = (byte) length;
                System.arraycopy(data, 0, apdu, 5, length);
                apdu[5 + length] = 0;
            }
            int max = isoDep.getMaxTransceiveLength();
            if (max > 0 && apdu.length > max) throw new IOException("APDU exceeds NFC transceive limit");
            int remaining = (int) Math.max(1L, Math.min(5000L,
                    (deadlineNanos - System.nanoTime() + 999_999L) / 1_000_000L));
            if (System.nanoTime() >= deadlineNanos) throw new SocketTimeoutException("NFC operation timed out");
            isoDep.setTimeout(remaining);
            raw = isoDep.transceive(apdu);
            if (raw == null || raw.length < 2 || raw.length - 2 > MAX_RESPONSE_BYTES) {
                throw new IOException("Short or oversized native response");
            }
            int status = ((raw[raw.length - 2] & 0xFF) << 8) | (raw[raw.length - 1] & 0xFF);
            return new Response(Arrays.copyOf(raw, raw.length - 2), status);
        } finally {
            clear(apdu);
            clear(raw);
        }
    }

    private static byte[] deriveEv2SessionVector(byte prefix0, byte prefix1, byte[] rndA, byte[] rndB) {
        byte[] vector = new byte[32];
        vector[0] = prefix0; vector[1] = prefix1;
        vector[2] = 0x00; vector[3] = 0x01; vector[4] = 0x00; vector[5] = (byte) 0x80;
        System.arraycopy(rndA, 0, vector, 6, 2);
        for (int i = 0; i < 6; i++) vector[8 + i] = (byte) (rndA[2 + i] ^ rndB[i]);
        System.arraycopy(rndB, 6, vector, 14, 10);
        System.arraycopy(rndA, 8, vector, 24, 8);
        return vector;
    }

    private static byte[] buildEv2ResponseMacInput(int status, int counter, byte[] ti, byte[] data) {
        byte[] input = new byte[7 + (data == null ? 0 : data.length)];
        input[0] = (byte) status;
        input[1] = (byte) counter;
        input[2] = (byte) (counter >>> 8);
        System.arraycopy(ti, 0, input, 3, 4);
        if (data != null) System.arraycopy(data, 0, input, 7, data.length);
        return input;
    }

    private static byte[] aesCmac(byte[] key, byte[] message) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] l = aes.doFinal(new byte[16]);
        byte[] k1 = doubleBlock(l);
        byte[] k2 = doubleBlock(k1);
        int blocks = Math.max(1, (message.length + 15) / 16);
        boolean complete = message.length > 0 && (message.length & 15) == 0;
        byte[] last = new byte[16];
        int lastOffset = (blocks - 1) * 16;
        int lastLength = message.length - lastOffset;
        if (lastLength > 0) System.arraycopy(message, lastOffset, last, 0, lastLength);
        if (complete) xor(last, k1);
        else { last[lastLength] = (byte) 0x80; xor(last, k2); }
        byte[] state = new byte[16];
        byte[] block = new byte[16];
        byte[] encrypted = null;
        try {
            for (int i = 0; i < blocks - 1; i++) {
                for (int j = 0; j < 16; j++) block[j] = (byte) (state[j] ^ message[i * 16 + j]);
                encrypted = aes.doFinal(block);
                System.arraycopy(encrypted, 0, state, 0, 16);
                clear(encrypted); encrypted = null;
            }
            for (int j = 0; j < 16; j++) block[j] = (byte) (state[j] ^ last[j]);
            return aes.doFinal(block);
        } finally {
            clear(l); clear(k1); clear(k2); clear(last); clear(state); clear(block); clear(encrypted);
        }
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

    private static void xor(byte[] target, byte[] value) {
        for (int i = 0; i < 16; i++) target[i] ^= value[i];
    }

    private static byte[] truncateEv2Mac(byte[] fullMac) {
        byte[] result = new byte[8];
        for (int i = 0; i < 8; i++) result[i] = fullMac[1 + i * 2];
        return result;
    }

    private static byte[] aesCbc(boolean encrypt, byte[] key, byte[] iv, byte[] input)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(input);
    }

    private static byte[] rotateLeftOne(byte[] value) {
        byte[] result = new byte[value.length];
        System.arraycopy(value, 1, result, 0, value.length - 1);
        result[result.length - 1] = value[0];
        return result;
    }

    private static boolean constantTimeEquals(byte[] left, byte[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        int diff = 0;
        for (int i = 0; i < left.length; i++) diff |= left[i] ^ right[i];
        return diff == 0;
    }

    private static boolean hasStatus(byte[] response, int sw1, int sw2) {
        return response != null && response.length >= 2
                && (response[response.length - 2] & 0xFF) == sw1
                && (response[response.length - 1] & 0xFF) == sw2;
    }

    private static int statusWord(byte[] response) {
        if (response == null || response.length < 2) return -1;
        return ((response[response.length - 2] & 0xFF) << 8) | (response[response.length - 1] & 0xFF);
    }

    private static byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return result;
    }

    private static void clear(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }
}
