package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.IsoDep;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * MIFARE Plus EV1/EV2 SL3 AES authentication and bounded plaintext-MACed block-range read.
 *
 * The implementation selects the EV1-compatible secure-messaging profile, derives the
 * EV1 session keys from the authenticated RndA/RndB pair, and offers a bounded
 * ReadPlainMAC_MACed operation. Session keys are never retained beyond the same tap.
 * The returned block is only accepted after validating the response CMAC.
 */
final class MifarePlusSl3Authenticator {
    private static final int ISO_DEP_TIMEOUT_MS = 3000;
    private static final int STATUS_OK = 0x90;

    static final class Result {
        static final int SUCCESS = 0;
        static final int INVALID_REQUEST = 1;
        static final int UNSUPPORTED_TAG = 2;
        static final int AUTHENTICATION_REJECTED = 3;
        static final int CARD_RESPONSE_INVALID = 4;
        static final int COMMUNICATION_FAILED = 5;
        static final int SECURE_READ_FAILED = 6;
        static final int SECURE_READ_MAC_FAILED = 7;

        final int code;
        final int firstStatus;
        final int secondStatus;
        final byte[] keyReference;
        final byte[] transactionIdentifier;
        final byte[] piccCapabilities;
        final byte[] pcdCapabilities;
        final int readBlockAddress;
        final byte[] readBlockData;
        final int readStatus;

        Result(int code, int firstStatus, int secondStatus, byte[] keyReference) {
            this(code, firstStatus, secondStatus, keyReference, null, null, null, -1, null, -1);
        }

        Result(int code, int firstStatus, int secondStatus, byte[] keyReference,
               byte[] transactionIdentifier, byte[] piccCapabilities, byte[] pcdCapabilities) {
            this(code, firstStatus, secondStatus, keyReference, transactionIdentifier,
                    piccCapabilities, pcdCapabilities, -1, null, -1);
        }

        Result(int code, int firstStatus, int secondStatus, byte[] keyReference,
               byte[] transactionIdentifier, byte[] piccCapabilities, byte[] pcdCapabilities,
               int readBlockAddress, byte[] readBlockData, int readStatus) {
            this.code = code;
            this.firstStatus = firstStatus;
            this.secondStatus = secondStatus;
            this.keyReference = keyReference == null ? null : keyReference.clone();
            this.transactionIdentifier = transactionIdentifier == null ? null : transactionIdentifier.clone();
            this.piccCapabilities = piccCapabilities == null ? null : piccCapabilities.clone();
            this.pcdCapabilities = pcdCapabilities == null ? null : pcdCapabilities.clone();
            this.readBlockAddress = readBlockAddress;
            this.readBlockData = readBlockData == null ? null : readBlockData.clone();
            this.readStatus = readStatus;
        }

        boolean isSuccess() { return code == SUCCESS; }
    }

    private MifarePlusSl3Authenticator() { }

    /**
     * @param verifiedPlus a Plus result obtained by the existing read-only GetVersion probe
     * @param keyReference exact two-byte KeyBNr, in the order sent on-air (no sector conversion)
     * @param suppliedKey caller-provided AES-128 key; it is consumed and cleared on return
     */
    static Result authenticate(Tag tag, MifareAdvancedReader.Result verifiedPlus,
                               byte[] keyReference, byte[] suppliedKey) {
        return authenticateInternal(tag, verifiedPlus, keyReference, suppliedKey, -1, 0);
    }

    static Result authenticateAndReadPlainMacBlock(Tag tag,
                               MifareAdvancedReader.Result verifiedPlus,
                               byte[] keyReference, byte[] suppliedKey, int blockAddress) {
        return authenticateAndReadPlainMacBlocks(tag, verifiedPlus, keyReference,
                suppliedKey, blockAddress, 1);
    }

    static Result authenticateAndReadPlainMacBlocks(Tag tag,
                               MifareAdvancedReader.Result verifiedPlus,
                               byte[] keyReference, byte[] suppliedKey,
                               int blockAddress, int blockCount) {
        if (blockAddress < 0 || blockAddress > 0xFFFF || blockCount < 1 || blockCount > 8
                || (blockAddress + blockCount - 1) > 0xFFFF) {
            if (suppliedKey != null) clear(suppliedKey);
            if (keyReference != null) clear(keyReference);
            return new Result(Result.INVALID_REQUEST, -1, -1, keyReference);
        }
        return authenticateInternal(tag, verifiedPlus, keyReference, suppliedKey,
                blockAddress, blockCount);
    }

    private static Result authenticateInternal(Tag tag, MifareAdvancedReader.Result verifiedPlus,
                               byte[] keyReference, byte[] suppliedKey, int blockAddress,
                               int blockCount) {
        byte[] key = suppliedKey == null ? null : suppliedKey.clone();
        byte[] keyRef = keyReference == null ? null : keyReference.clone();
        byte[] zeroIv = new byte[16];
        byte[] rndBEncrypted = null;
        byte[] rndB = null;
        byte[] rndA = new byte[16];
        byte[] rotatedRndB = null;
        byte[] challenge = null;
        byte[] encryptedChallenge = null;
        byte[] encryptedRndA = null;
        byte[] responseIv = null;
        byte[] decryptedResponse = null;
        byte[] expectedRndA = null;
        byte[] actualRndA = null;
        byte[] transactionIdentifier = null;
        byte[] piccCapabilities = null;
        byte[] pcdCapabilities = null;
        byte[] sessionMacKey = null;
        byte[] sessionEncKey = null;
        byte[] readBlockData = null;
        byte[] sessionVectorEnc = null;
        byte[] sessionVectorMac = null;
        int readStatus = -1;
        IsoDep isoDep = null;
        boolean connected = false;
        int firstStatus = -1;
        int secondStatus = -1;
        try {
            if (tag == null || verifiedPlus == null
                    || verifiedPlus.family != MifareAdvancedReader.Result.FAMILY_PLUS
                    || !verifiedPlus.versionConfirmed || verifiedPlus.version == null
                    || verifiedPlus.version.length < 7
                    || (verifiedPlus.version[1] & 0x0F) != 0x02
                    || verifiedPlus.plusGeneration < 1
                    || keyRef == null || keyRef.length != 2
                    || key == null || key.length != 16) {
                return new Result(Result.INVALID_REQUEST, -1, -1, keyRef);
            }

            isoDep = IsoDep.get(tag);
            if (isoDep == null) return new Result(Result.UNSUPPORTED_TAG, -1, -1, keyRef);
            isoDep.setTimeout(ISO_DEP_TIMEOUT_MS);
            isoDep.connect();
            connected = true;

            // NXP AN12706 Table 8: 70h || KeyBNr[2] || LenCap=06 || PCDCap2[6].
            // PCDCap2 byte 0 bit 1 selects EV1 secure messaging for EV1/EV2.
            byte[] firstCommand = new byte[] {
                    0x70, keyRef[0], keyRef[1], 0x06,
                    0x01, 0x00, 0x00, 0x00, 0x00, 0x00
            };
            byte[] firstResponse;
            try {
                firstResponse = isoDep.transceive(firstCommand);
            } finally {
                clear(firstCommand);
            }
            if (firstResponse == null || firstResponse.length < 1) {
                clear(firstResponse);
                return new Result(Result.CARD_RESPONSE_INVALID, -1, -1, keyRef);
            }
            firstStatus = firstResponse[0] & 0xFF;
            if (firstStatus != STATUS_OK) {
                clear(firstResponse);
                return new Result(Result.AUTHENTICATION_REJECTED, firstStatus, -1, keyRef);
            }
            if (firstResponse.length != 17) {
                clear(firstResponse);
                return new Result(Result.CARD_RESPONSE_INVALID, firstStatus, -1, keyRef);
            }
            rndBEncrypted = Arrays.copyOfRange(firstResponse, 1, 17);
            clear(firstResponse);

            rndB = aesCbc(false, key, zeroIv, rndBEncrypted);
            new SecureRandom().nextBytes(rndA);
            rotatedRndB = rotateLeftOne(rndB);
            challenge = new byte[32];
            System.arraycopy(rndA, 0, challenge, 0, 16);
            System.arraycopy(rotatedRndB, 0, challenge, 16, 16);
            encryptedChallenge = aesCbc(true, key, rndBEncrypted, challenge);

            byte[] secondCommand = new byte[33];
            secondCommand[0] = 0x72;
            System.arraycopy(encryptedChallenge, 0, secondCommand, 1, encryptedChallenge.length);
            byte[] secondResponse;
            try {
                secondResponse = isoDep.transceive(secondCommand);
            } finally {
                clear(secondCommand);
            }
            if (secondResponse == null || secondResponse.length < 1) {
                clear(secondResponse);
                return new Result(Result.CARD_RESPONSE_INVALID, firstStatus, -1, keyRef);
            }
            secondStatus = secondResponse[0] & 0xFF;
            if (secondStatus != STATUS_OK) {
                clear(secondResponse);
                return new Result(Result.AUTHENTICATION_REJECTED, firstStatus, secondStatus, keyRef);
            }
            // PCDCap2.1 was explicitly requested in AuthenticateFirst. EV1/EV2 therefore
            // return the 32-byte PDResp (TI || RndA' || PDCap2.1 || PCDCap2.1), not the
            // legacy 16-byte RndA' response used by older secure-messaging profiles.
            if (secondResponse.length != 33) {
                clear(secondResponse);
                return new Result(Result.CARD_RESPONSE_INVALID, firstStatus, secondStatus, keyRef);
            }
            encryptedRndA = Arrays.copyOfRange(secondResponse, 1, 33);
            clear(secondResponse);

            responseIv = Arrays.copyOfRange(encryptedChallenge,
                    encryptedChallenge.length - 16, encryptedChallenge.length);
            decryptedResponse = aesCbc(false, key, responseIv, encryptedRndA);
            transactionIdentifier = Arrays.copyOfRange(decryptedResponse, 0, 4);
            expectedRndA = rotateLeftOne(rndA);
            actualRndA = Arrays.copyOfRange(decryptedResponse, 4, 20);
            if (!constantTimeEquals(expectedRndA, actualRndA)) {
                return new Result(Result.AUTHENTICATION_REJECTED, firstStatus, secondStatus, keyRef);
            }
            piccCapabilities = Arrays.copyOfRange(decryptedResponse, 20, 26);
            pcdCapabilities = Arrays.copyOfRange(decryptedResponse, 26, 32);
            if (blockAddress >= 0) {
                sessionVectorEnc = buildSessionKeyVector(rndA, rndB, true);
                sessionVectorMac = buildSessionKeyVector(rndA, rndB, false);
                sessionEncKey = aesCmac(key, sessionVectorEnc);
                sessionMacKey = aesCmac(key, sessionVectorMac);
                ReadResult read = readPlainMacBlocks(isoDep, blockAddress, blockCount,
                        transactionIdentifier, 0, sessionMacKey);
                readStatus = read.status;
                readBlockData = read.data;
                if (read.code != 0) {
                    return new Result(read.code == 2 ? Result.SECURE_READ_MAC_FAILED
                                    : Result.SECURE_READ_FAILED,
                            firstStatus, secondStatus, keyRef, transactionIdentifier,
                            piccCapabilities, pcdCapabilities, blockAddress, null, readStatus);
                }
            }
            return new Result(Result.SUCCESS, firstStatus, secondStatus, keyRef,
                    transactionIdentifier, piccCapabilities, pcdCapabilities,
                    blockAddress, readBlockData, readStatus);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new Result(Result.COMMUNICATION_FAILED, firstStatus, secondStatus, keyRef);
        } finally {
            if (connected && isoDep != null) {
                try { isoDep.close(); } catch (IOException ignored) { }
            }
            clear(key);
            clear(suppliedKey);
            clear(keyRef);
            clear(keyReference);
            clear(zeroIv);
            clear(rndBEncrypted);
            clear(rndB);
            clear(rndA);
            clear(rotatedRndB);
            clear(challenge);
            clear(encryptedChallenge);
            clear(encryptedRndA);
            clear(responseIv);
            clear(decryptedResponse);
            clear(expectedRndA);
            clear(actualRndA);
            clear(transactionIdentifier);
            clear(piccCapabilities);
            clear(pcdCapabilities);
            clear(sessionMacKey);
            clear(sessionEncKey);
            clear(readBlockData);
            clear(sessionVectorEnc);
            clear(sessionVectorMac);
        }
    }

    private static byte[] buildSessionKeyVector(byte[] rndA, byte[] rndB, boolean encryption)
            throws GeneralSecurityException {
        if (rndA == null || rndA.length != 16 || rndB == null || rndB.length != 16) {
            throw new GeneralSecurityException("Invalid MIFARE Plus session randoms");
        }
        byte[] vector = new byte[16];
        if (encryption) {
            System.arraycopy(rndA, 0, vector, 0, 5);       // A
            System.arraycopy(rndB, 11, vector, 5, 5);      // B
            System.arraycopy(rndB, 4, vector, 10, 5);      // D
            vector[15] = 0x11;
        } else {
            System.arraycopy(rndA, 10, vector, 0, 5);     // F
            System.arraycopy(rndB, 7, vector, 5, 5);      // G
            System.arraycopy(rndB, 0, vector, 10, 5);      // I
            vector[15] = 0x22;
        }
        return vector;
    }

    private static final class ReadResult {
        final int code; // 0 success, 1 card/transport/shape failure, 2 MAC failure
        final int status;
        final byte[] data;
        ReadResult(int code, int status, byte[] data) {
            this.code = code;
            this.status = status;
            this.data = data;
        }
    }

    /** Read 1..8 contiguous 16-byte blocks with command and response CMAC protection. */
    private static ReadResult readPlainMacBlocks(IsoDep isoDep, int blockAddress, int blockCount,
            byte[] transactionIdentifier, int commandCounter, byte[] sessionMacKey) {
        byte[] macInput = null;
        byte[] fullMac = null;
        byte[] commandMac = null;
        byte[] command = null;
        byte[] response = null;
        byte[] responseMacInput = null;
        byte[] responseMac = null;
        byte[] block = null;
        try {
            if (isoDep == null || transactionIdentifier == null || transactionIdentifier.length != 4
                    || sessionMacKey == null || sessionMacKey.length != 16
                    || blockAddress < 0 || blockAddress > 0xFFFF
                    || blockCount < 1 || blockCount > 8
                    || blockAddress + blockCount - 1 > 0xFFFF
                    || commandCounter < 0 || commandCounter > 0xFFFE) {
                return new ReadResult(1, -1, null);
            }
            // MIFARE Plus ReadPlainMAC_MACed (33h). The address is little-endian.
            // The CMAC input additionally binds TI and the pre-increment command counter.
            macInput = new byte[10];
            macInput[0] = 0x33;
            macInput[1] = (byte) blockAddress;
            macInput[2] = (byte) (blockAddress >>> 8);
            System.arraycopy(transactionIdentifier, 0, macInput, 3, 4);
            macInput[7] = (byte) commandCounter;
            macInput[8] = (byte) (commandCounter >>> 8);
            macInput[9] = (byte) blockCount;
            fullMac = aesCmac(sessionMacKey, macInput);
            commandMac = truncateMifarePlusMac(fullMac);
            command = new byte[12];
            command[0] = 0x33;
            command[1] = (byte) blockAddress;
            command[2] = (byte) (blockAddress >>> 8);
            command[3] = (byte) blockCount;
            System.arraycopy(commandMac, 0, command, 4, 8);
            response = isoDep.transceive(command);
            if (response == null || response.length == 0) return new ReadResult(1, -1, null);
            int status = response[0] & 0xFF;
            if (status != STATUS_OK) return new ReadResult(1, status, null);
            // N contiguous 16-byte blocks plus an 8-byte response CMAC and status byte.
            int dataLength = blockCount * 16;
            if (response.length != 1 + dataLength + 8) {
                return new ReadResult(1, status, null);
            }
            block = Arrays.copyOfRange(response, 1, 1 + dataLength);
            // The response MAC covers status code 00h, incremented counter, TI and all data.
            responseMacInput = new byte[7 + block.length];
            responseMacInput[0] = 0x00;
            int responseCounter = commandCounter + 1;
            responseMacInput[1] = (byte) responseCounter;
            responseMacInput[2] = (byte) (responseCounter >>> 8);
            System.arraycopy(transactionIdentifier, 0, responseMacInput, 3, 4);
            System.arraycopy(block, 0, responseMacInput, 7, block.length);
            responseMac = aesCmac(sessionMacKey, responseMacInput);
            byte[] expectedMac = truncateMifarePlusMac(responseMac);
            byte[] receivedMac = Arrays.copyOfRange(response, 1 + dataLength,
                    1 + dataLength + 8);
            boolean verified = constantTimeEquals(expectedMac, receivedMac);
            clear(receivedMac);
            clear(expectedMac);
            if (!verified) {
                clear(block);
                block = null;
                return new ReadResult(2, status, null);
            }
            byte[] result = block.clone();
            return new ReadResult(0, status, result);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new ReadResult(1, -1, null);
        } finally {
            clear(macInput);
            clear(fullMac);
            clear(commandMac);
            clear(command);
            clear(response);
            clear(responseMacInput);
            clear(responseMac);
            clear(block);
        }
    }

    /** MIFARE Plus uses bytes 1,3,...,15 of the AES-CMAC output as MAC8. */
    private static byte[] truncateMifarePlusMac(byte[] fullMac) throws GeneralSecurityException {
        if (fullMac == null || fullMac.length != 16) {
            throw new GeneralSecurityException("Invalid MIFARE Plus CMAC");
        }
        byte[] result = new byte[8];
        for (int i = 0; i < 8; i++) result[i] = fullMac[(i * 2) + 1];
        return result;
    }

    private static byte[] aesCmac(byte[] key, byte[] message) throws GeneralSecurityException {
        if (key == null || key.length != 16 || message == null) {
            throw new GeneralSecurityException("Invalid AES-CMAC input");
        }
        Cipher aes = Cipher.getInstance("AES/ECB/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] l = aes.doFinal(new byte[16]);
        byte[] k1 = cmacDouble(l);
        byte[] k2 = cmacDouble(k1);
        int blocks = Math.max(1, (message.length + 15) / 16);
        boolean complete = message.length != 0 && (message.length % 16) == 0;
        byte[] last = new byte[16];
        int offset = (blocks - 1) * 16;
        int remaining = message.length - offset;
        if (remaining > 0) System.arraycopy(message, offset, last, 0, remaining);
        if (complete) {
            for (int i = 0; i < 16; i++) last[i] ^= k1[i];
        } else {
            last[remaining] = (byte) 0x80;
            for (int i = 0; i < 16; i++) last[i] ^= k2[i];
        }
        byte[] state = new byte[16];
        byte[] input = new byte[16];
        byte[] result = null;
        for (int block = 0; block < blocks; block++) {
            Arrays.fill(input, (byte) 0);
            if (block == blocks - 1) {
                System.arraycopy(last, 0, input, 0, 16);
            } else {
                System.arraycopy(message, block * 16, input, 0, 16);
            }
            for (int i = 0; i < 16; i++) input[i] ^= state[i];
            byte[] next = aes.doFinal(input);
            clear(state);
            state = next;
        }
        result = state.clone();
        clear(l); clear(k1); clear(k2); clear(last); clear(state); clear(input);
        return result;
    }

    private static byte[] cmacDouble(byte[] block) {
        byte[] result = new byte[16];
        int carry = 0;
        for (int i = 15; i >= 0; i--) {
            int value = block[i] & 0xFF;
            result[i] = (byte) ((value << 1) | carry);
            carry = (value >>> 7) & 1;
        }
        if (carry != 0) result[15] ^= (byte) 0x87;
        return result;
    }

    private static byte[] aesCbc(boolean encrypt, byte[] key, byte[] iv, byte[] input)
            throws GeneralSecurityException {
        if (key == null || key.length != 16 || iv == null || iv.length != 16
                || input == null || input.length == 0 || (input.length & 15) != 0) {
            throw new GeneralSecurityException("Invalid AES-CBC input");
        }
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
                new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher.doFinal(input);
    }

    private static byte[] rotateLeftOne(byte[] source) {
        if (source == null || source.length != 16) throw new IllegalArgumentException("Expected 16 bytes");
        byte[] result = new byte[16];
        System.arraycopy(source, 1, result, 0, 15);
        result[15] = source[0];
        return result;
    }

    private static boolean constantTimeEquals(byte[] first, byte[] second) {
        if (first == null || second == null || first.length != second.length) return false;
        int difference = 0;
        for (int i = 0; i < first.length; i++) difference |= first[i] ^ second[i];
        return difference == 0;
    }

    private static void clear(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }
}
