package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.NfcF;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** FeliCa discovery/service access and NFC Forum Type 3 NDEF read/write operations. */
final class NfcFProtocolReader {
    static final class Inspection {
        final byte[] idm;
        final byte[] pmm;
        final byte[] polledSystemCode;
        final List<byte[]> systemCodes;
        final String error;

        Inspection(byte[] idm, byte[] pmm, byte[] polledSystemCode,
                   List<byte[]> systemCodes, String error) {
            this.idm = idm == null ? null : idm.clone();
            this.pmm = pmm == null ? null : pmm.clone();
            this.polledSystemCode = polledSystemCode == null ? null : polledSystemCode.clone();
            List<byte[]> copy = new ArrayList<>();
            if (systemCodes != null) for (byte[] code : systemCodes) copy.add(code.clone());
            this.systemCodes = Collections.unmodifiableList(copy);
            this.error = error;
        }

        boolean isAvailable() { return idm != null && pmm != null; }
    }


    static final class ReadResult {
        final List<byte[]> blocks;
        final int statusFlag1;
        final int statusFlag2;
        final String error;

        ReadResult(List<byte[]> blocks, int statusFlag1, int statusFlag2, String error) {
            List<byte[]> copy = new ArrayList<>();
            if (blocks != null) for (byte[] block : blocks) copy.add(block.clone());
            this.blocks = Collections.unmodifiableList(copy);
            this.statusFlag1 = statusFlag1;
            this.statusFlag2 = statusFlag2;
            this.error = error;
        }

        boolean isSuccess() { return error == null && statusFlag1 == 0 && statusFlag2 == 0; }
    }

    static final class Type3AttributeInfo {
        final int mappingVersion;
        final int maxBlocksPerRead;
        final int maxBlocksPerWrite;
        final int maxNdefBlocks;
        final int writeFlag;
        final int readWriteFlag;
        final int ndefLength;

        Type3AttributeInfo(int mappingVersion, int maxBlocksPerRead, int maxBlocksPerWrite,
                           int maxNdefBlocks, int writeFlag, int readWriteFlag, int ndefLength) {
            this.mappingVersion = mappingVersion;
            this.maxBlocksPerRead = maxBlocksPerRead;
            this.maxBlocksPerWrite = maxBlocksPerWrite;
            this.maxNdefBlocks = maxNdefBlocks;
            this.writeFlag = writeFlag;
            this.readWriteFlag = readWriteFlag;
            this.ndefLength = ndefLength;
        }

        boolean isReadable() { return writeFlag == 0 && maxBlocksPerRead > 0; }
        boolean isWritable() {
            return writeFlag == 0 && readWriteFlag == 1
                    && maxBlocksPerWrite > 0 && maxNdefBlocks > 0;
        }
        int capacityBytes() { return maxNdefBlocks * 16; }
    }

    static final class Type3NdefResult {
        final Type3AttributeInfo attributes;
        final byte[] message;
        final String error;

        Type3NdefResult(Type3AttributeInfo attributes, byte[] message, String error) {
            this.attributes = attributes;
            this.message = message == null ? null : message.clone();
            this.error = error;
        }

        boolean isSuccess() { return error == null && attributes != null && message != null; }
    }

    private NfcFProtocolReader() { }

    /** Checks only the NFC Forum Type 3 system code; it does not read the NDEF payload. */
    static boolean supportsType3Ndef(Tag tag, byte[] expectedIdm) {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8) return false;
        NfcF technology = NfcF.get(tag);
        if (technology == null) return false;
        boolean connected = false;
        try {
            technology.setTimeout(1500);
            technology.connect();
            connected = true;
            return isType3NdefPollingResponse(
                    technology.transceive(buildPollingCommand(TYPE3_NDEF_SYSTEM_CODE)), expectedIdm);
        } catch (IOException | RuntimeException failure) {
            return false;
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    static boolean isType3NdefPollingResponse(byte[] response, byte[] expectedIdm) {
        PollingResponse polling = parsePollingResponse(response);
        return expectedIdm != null && expectedIdm.length == 8 && polling != null
                && constantTimeEquals(polling.idm, expectedIdm)
                && polling.systemCode != null
                && readUnsignedShort(polling.systemCode, 0) == TYPE3_NDEF_SYSTEM_CODE;
    }

    static Inspection inspect(Tag tag) {
        if (tag == null) return new Inspection(null, null, null, null, "tag unavailable");
        NfcF technology = NfcF.get(tag);
        if (technology == null) return new Inspection(null, null, null, null, "NFC-F unavailable");
        boolean connected = false;
        try {
            technology.setTimeout(1800);
            technology.connect();
            connected = true;

            byte[] polling = technology.transceive(buildPollingCommand());
            PollingResponse parsed = parsePollingResponse(polling);
            if (parsed == null) {
                return new Inspection(null, null, null, null, "invalid or unsupported Polling response");
            }

            List<byte[]> codes = Collections.emptyList();
            try {
                byte[] response = technology.transceive(buildRequestSystemCodeCommand(parsed.idm));
                codes = parseRequestSystemCodeResponse(response, parsed.idm);
            } catch (IOException | RuntimeException ignored) {
                // Some FeliCa products do not expose Request System Code; Polling remains valid.
            }
            return new Inspection(parsed.idm, parsed.pmm, parsed.systemCode, codes, null);
        } catch (IOException | RuntimeException failure) {
            return new Inspection(null, null, null, null, failure.getClass().getSimpleName());
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    static ReadResult readWithoutEncryption(Tag tag, byte[] expectedIdm,
                                            int serviceCode, int firstBlock, int blockCount) {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8
                || serviceCode < 0 || serviceCode > 0xFFFF
                || firstBlock < 0 || firstBlock > 0xFF
                || blockCount < 1 || blockCount > 8
                || firstBlock + blockCount > 0x100) {
            return new ReadResult(null, -1, -1, "invalid read parameters");
        }
        NfcF technology = NfcF.get(tag);
        if (technology == null) return new ReadResult(null, -1, -1, "NFC-F unavailable");
        boolean connected = false;
        try {
            technology.setTimeout(2200);
            technology.connect();
            connected = true;
            PollingResponse polling = parsePollingResponse(
                    technology.transceive(buildPollingCommand()));
            if (polling == null || !constantTimeEquals(polling.idm, expectedIdm)) {
                return new ReadResult(null, -1, -1, "FeliCa IDm did not match the selected card");
            }
            byte[] response = technology.transceive(buildReadWithoutEncryptionCommand(
                    expectedIdm, serviceCode, firstBlock, blockCount));
            return parseReadWithoutEncryptionResponse(response, expectedIdm, blockCount);
        } catch (IOException | RuntimeException failure) {
            return new ReadResult(null, -1, -1, failure.getClass().getSimpleName());
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Read an NFC Forum Type 3 NDEF message using the read-only NDEF service. */
    static Type3NdefResult readType3Ndef(Tag tag, byte[] expectedIdm) {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8) {
            return new Type3NdefResult(null, null, "invalid Type 3 tag identity");
        }
        NfcF technology = NfcF.get(tag);
        if (technology == null) return new Type3NdefResult(null, null, "NFC-F unavailable");
        boolean connected = false;
        try {
            technology.setTimeout(2500);
            technology.connect();
            connected = true;
            PollingResponse polling = parsePollingResponse(
                    technology.transceive(buildPollingCommand(TYPE3_NDEF_SYSTEM_CODE)));
            if (polling == null || !constantTimeEquals(polling.idm, expectedIdm)
                    || polling.systemCode == null
                    || readUnsignedShort(polling.systemCode, 0) != TYPE3_NDEF_SYSTEM_CODE) {
                return new Type3NdefResult(null, null, "Type 3 NDEF Polling or IDm verification failed");
            }

            byte[] attributeResponse = technology.transceive(
                    buildReadWithoutEncryptionCommand(expectedIdm, TYPE3_NDEF_READ_ONLY_SERVICE, 0, 1));
            ReadResult attributeRead = parseReadWithoutEncryptionResponse(attributeResponse, expectedIdm, 1);
            if (!attributeRead.isSuccess() || attributeRead.blocks.size() != 1) {
                return new Type3NdefResult(null, null, "Type 3 NDEF Attribute Information Block could not be read");
            }
            byte[] attributeBlock = attributeRead.blocks.get(0);
            Type3AttributeInfo attributes = parseType3AttributeBlock(attributeBlock);
            Arrays.fill(attributeBlock, (byte) 0);
            if (attributes == null) {
                return new Type3NdefResult(null, null, "Type 3 NDEF Attribute Information Block is invalid or unsupported");
            }
            if (!attributes.isReadable()) {
                return new Type3NdefResult(attributes, null, "Type 3 NDEF write is in progress or read access is unavailable");
            }
            if (attributes.ndefLength == 0) {
                return new Type3NdefResult(attributes, new byte[0], null);
            }

            int requiredBlocks = (attributes.ndefLength + 15) / 16;
            // The two-byte block descriptor used here carries an 8-bit block number.
            if (requiredBlocks > 255 || requiredBlocks > attributes.maxNdefBlocks) {
                return new Type3NdefResult(attributes, null, "Type 3 NDEF message exceeds the supported block-address range");
            }
            byte[] payload = new byte[requiredBlocks * 16];
            int payloadOffset = 0;
            int nextBlock = 1;
            while (nextBlock <= requiredBlocks) {
                int count = Math.min(8, Math.min(attributes.maxBlocksPerRead, requiredBlocks - nextBlock + 1));
                byte[] response = technology.transceive(buildReadWithoutEncryptionCommand(
                        expectedIdm, TYPE3_NDEF_READ_ONLY_SERVICE, nextBlock, count));
                ReadResult read = parseReadWithoutEncryptionResponse(response, expectedIdm, count);
                if (!read.isSuccess()) {
                    wipeBlocks(read.blocks);
                    Arrays.fill(payload, (byte) 0);
                    return new Type3NdefResult(attributes, null,
                            "Type 3 NDEF data read failed at block " + nextBlock + ": " + read.error);
                }
                for (byte[] block : read.blocks) {
                    System.arraycopy(block, 0, payload, payloadOffset, block.length);
                    payloadOffset += block.length;
                    Arrays.fill(block, (byte) 0);
                }
                nextBlock += count;
            }
            byte[] message = Arrays.copyOf(payload, attributes.ndefLength);
            Arrays.fill(payload, (byte) 0);
            Type3NdefResult completed = new Type3NdefResult(attributes, message, null);
            Arrays.fill(message, (byte) 0);
            return completed;
        } catch (IOException | RuntimeException failure) {
            return new Type3NdefResult(null, null, failure.getClass().getSimpleName());
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    static final int TYPE3_NDEF_SYSTEM_CODE = 0x12FC;
    static final int TYPE3_NDEF_READ_ONLY_SERVICE = 0x000B;
    static final int TYPE3_NDEF_READ_WRITE_SERVICE = 0x0009;
    static final int TYPE3_MAX_WRITE_BLOCKS = 13;

    static final class Type3WriteResult {
        final boolean success;
        final String error;
        final int bytesWritten;
        final int blocksWritten;

        Type3WriteResult(boolean success, String error, int bytesWritten, int blocksWritten) {
            this.success = success;
            this.error = error;
            this.bytesWritten = bytesWritten;
            this.blocksWritten = blocksWritten;
        }
    }

    /**
     * Writes a Type 3 NDEF message using the NFC Forum read/write NDEF service (0009h).
     * The write-in-progress flag is committed before payload blocks and cleared only after
     * the final Attribute Information Block has been written. The caller must obtain an
     * explicit user confirmation before invoking this method.
     */
    static Type3WriteResult writeType3Ndef(Tag tag, byte[] expectedIdm, byte[] message) {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8 || message == null) {
            return new Type3WriteResult(false, "invalid Type 3 write parameters", 0, 0);
        }
        // Keep the old NDEF payload so a partial write can attempt a best-effort rollback.
        Type3NdefResult previous = readType3Ndef(tag, expectedIdm);
        if (previous == null || !previous.isSuccess()) {
            return new Type3WriteResult(false, "existing Type 3 NDEF state could not be read safely", 0, 0);
        }
        byte[] previousMessage = previous.message.clone();
        NfcF technology = NfcF.get(tag);
        if (technology == null) {
            Arrays.fill(previousMessage, (byte) 0);
            return new Type3WriteResult(false, "NFC-F unavailable", 0, 0);
        }
        boolean connected = false;
        boolean writeStarted = false;
        byte[] originalAttribute = null;
        Type3AttributeInfo attributes = null;
        int blocksWritten = 0;
        int bytesAttempted = 0;
        try {
            technology.setTimeout(3500);
            technology.connect();
            connected = true;

            PollingResponse polling = parsePollingResponse(technology.transceive(
                    buildPollingCommand(TYPE3_NDEF_SYSTEM_CODE)));
            if (polling == null || !constantTimeEquals(polling.idm, expectedIdm)
                    || polling.systemCode == null
                    || readUnsignedShort(polling.systemCode, 0) != TYPE3_NDEF_SYSTEM_CODE) {
                return new Type3WriteResult(false, "Type 3 NDEF Polling or IDm verification failed", 0, 0);
            }

            ReadResult attributeRead = parseReadWithoutEncryptionResponse(technology.transceive(
                    buildReadWithoutEncryptionCommand(expectedIdm,
                            TYPE3_NDEF_READ_ONLY_SERVICE, 0, 1)), expectedIdm, 1);
            if (!attributeRead.isSuccess() || attributeRead.blocks.size() != 1) {
                return new Type3WriteResult(false, "Type 3 Attribute Information Block could not be read", 0, 0);
            }
            originalAttribute = attributeRead.blocks.get(0).clone();
            Arrays.fill(attributeRead.blocks.get(0), (byte) 0);
            attributes = parseType3AttributeBlock(originalAttribute);
            if (attributes == null) {
                return new Type3WriteResult(false, "Type 3 Attribute Information Block is invalid or unsupported", 0, 0);
            }
            if (attributes.writeFlag != 0) {
                return new Type3WriteResult(false, "Type 3 tag reports a write already in progress; recovery is required", 0, 0);
            }
            if (!attributes.isWritable()) {
                return new Type3WriteResult(false, "Type 3 NDEF service is read-only or has no writable block quota", 0, 0);
            }
            if (message.length > attributes.capacityBytes()) {
                return new Type3WriteResult(false, "NDEF payload exceeds Type 3 capacity", 0, 0);
            }

            int newBlockCount = (message.length + 15) / 16;
            int oldBlockCount = (attributes.ndefLength + 15) / 16;
            int blocksToUpdate = Math.max(newBlockCount, oldBlockCount);
            if (blocksToUpdate > attributes.maxNdefBlocks || blocksToUpdate > 255) {
                return new Type3WriteResult(false, "Type 3 block range exceeds supported addressing", 0, 0);
            }

            // Mark the NDEF area as being updated, preserving Ln until all data blocks are ready.
            byte[] inProgressAttribute = originalAttribute.clone();
            inProgressAttribute[9] = 0x0F;
            updateAttributeChecksum(inProgressAttribute);
            byte[] status = technology.transceive(buildWriteWithoutEncryptionCommand(
                    expectedIdm, TYPE3_NDEF_READ_WRITE_SERVICE, 0,
                    new byte[][] {inProgressAttribute}));
            String writeError = parseWriteWithoutEncryptionResponse(status, expectedIdm);
            Arrays.fill(inProgressAttribute, (byte) 0);
            if (writeError != null) {
                return new Type3WriteResult(false, "Could not set Type 3 WriteF: " + writeError, 0, 0);
            }
            writeStarted = true;
            blocksWritten++;

            int offset = 0;
            int nextBlock = 1;
            int maxPerCommand = Math.min(TYPE3_MAX_WRITE_BLOCKS, attributes.maxBlocksPerWrite);
            while (nextBlock <= blocksToUpdate) {
                int count = Math.min(maxPerCommand, blocksToUpdate - nextBlock + 1);
                byte[][] dataBlocks = new byte[count][16];
                for (int i = 0; i < count; i++) {
                    for (int j = 0; j < 16 && offset < message.length; j++) {
                        dataBlocks[i][j] = message[offset++];
                    }
                }
                bytesAttempted = offset;
                status = technology.transceive(buildWriteWithoutEncryptionCommand(
                        expectedIdm, TYPE3_NDEF_READ_WRITE_SERVICE, nextBlock, dataBlocks));
                writeError = parseWriteWithoutEncryptionResponse(status, expectedIdm);
                for (byte[] block : dataBlocks) Arrays.fill(block, (byte) 0);
                if (writeError != null) {
                    boolean restored = restoreType3PreviousState(technology, expectedIdm,
                            originalAttribute, previousMessage, attributes.maxBlocksPerWrite);
                    writeStarted = !restored;
                    return new Type3WriteResult(false,
                            "Type 3 NDEF data write failed at block " + nextBlock + ": " + writeError
                                    + (restored ? "; previous NDEF payload restored" : "; WriteF remains set and recovery is required"),
                            bytesAttempted, blocksWritten);
                }
                blocksWritten += count;
                nextBlock += count;
            }

            // Publish the new message length and clear WriteF only after every payload block succeeds.
            byte[] finalAttribute = originalAttribute.clone();
            finalAttribute[9] = 0x00;
            finalAttribute[11] = (byte) (message.length >>> 16);
            finalAttribute[12] = (byte) (message.length >>> 8);
            finalAttribute[13] = (byte) message.length;
            updateAttributeChecksum(finalAttribute);
            status = technology.transceive(buildWriteWithoutEncryptionCommand(
                    expectedIdm, TYPE3_NDEF_READ_WRITE_SERVICE, 0,
                    new byte[][] {finalAttribute}));
            writeError = parseWriteWithoutEncryptionResponse(status, expectedIdm);
            Arrays.fill(finalAttribute, (byte) 0);
            if (writeError != null) {
                boolean restored = restoreType3PreviousState(technology, expectedIdm,
                        originalAttribute, previousMessage, attributes.maxBlocksPerWrite);
                writeStarted = !restored;
                return new Type3WriteResult(false,
                        "Type 3 payload blocks were written but final Attribute Information Block commit failed: "
                                + writeError + (restored ? "; previous NDEF payload restored"
                                : "; WriteF remains set and recovery is required"),
                        bytesAttempted, blocksWritten);
            }
            writeStarted = false;
        } catch (IOException | RuntimeException failure) {
            boolean restored = false;
            if (writeStarted && connected && originalAttribute != null && attributes != null) {
                restored = restoreType3PreviousState(technology, expectedIdm,
                        originalAttribute, previousMessage, attributes.maxBlocksPerWrite);
            }
            return new Type3WriteResult(false, failure.getClass().getSimpleName()
                    + (restored ? "; previous NDEF payload restored"
                    : writeStarted ? "; recovery may be required" : ""), bytesAttempted, blocksWritten);
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
            if (originalAttribute != null) Arrays.fill(originalAttribute, (byte) 0);
            Arrays.fill(previousMessage, (byte) 0);
            Arrays.fill(previous.message, (byte) 0);
        }

        // Verify through the read-only NDEF service using a new RF connection.
        Type3NdefResult verified = readType3Ndef(tag, expectedIdm);
        if (!verified.isSuccess() || !Arrays.equals(message, verified.message)) {
            if (verified.message != null) Arrays.fill(verified.message, (byte) 0);
            return new Type3WriteResult(false, "Type 3 NDEF read-back verification failed", message.length, blocksWritten);
        }
        Arrays.fill(verified.message, (byte) 0);
        return new Type3WriteResult(true, null, message.length, blocksWritten);
    }


    /**
     * Recovers a Type 3 tag left with WriteF=0Fh after an interrupted update. Recovery is
     * intentionally destructive to the NDEF area: all declared NDEF data blocks are zeroed,
     * then a valid empty Attribute Information Block is committed and read back.
     */
    static Type3WriteResult recoverInterruptedType3Write(Tag tag, byte[] expectedIdm) {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8) {
            return new Type3WriteResult(false, "invalid Type 3 recovery parameters", 0, 0);
        }
        NfcF technology = NfcF.get(tag);
        if (technology == null) return new Type3WriteResult(false, "NFC-F unavailable", 0, 0);
        boolean connected = false;
        byte[] originalAttribute = null;
        int blocksWritten = 0;
        try {
            technology.setTimeout(3500);
            technology.connect();
            connected = true;
            PollingResponse polling = parsePollingResponse(technology.transceive(
                    buildPollingCommand(TYPE3_NDEF_SYSTEM_CODE)));
            if (polling == null || !constantTimeEquals(polling.idm, expectedIdm)
                    || polling.systemCode == null
                    || readUnsignedShort(polling.systemCode, 0) != TYPE3_NDEF_SYSTEM_CODE) {
                return new Type3WriteResult(false, "Type 3 recovery Polling or IDm verification failed", 0, 0);
            }
            ReadResult attributeRead = parseReadWithoutEncryptionResponse(technology.transceive(
                    buildReadWithoutEncryptionCommand(expectedIdm,
                            TYPE3_NDEF_READ_ONLY_SERVICE, 0, 1)), expectedIdm, 1);
            if (!attributeRead.isSuccess() || attributeRead.blocks.size() != 1) {
                return new Type3WriteResult(false, "Type 3 recovery could not read the Attribute Information Block", 0, 0);
            }
            originalAttribute = attributeRead.blocks.get(0).clone();
            Arrays.fill(attributeRead.blocks.get(0), (byte) 0);
            Type3AttributeInfo attributes = parseType3AttributeBlock(originalAttribute);
            if (attributes == null || attributes.writeFlag != 0x0F) {
                return new Type3WriteResult(false, "Type 3 tag is not in a valid interrupted-write state", 0, 0);
            }
            if (attributes.readWriteFlag != 1 || attributes.maxBlocksPerWrite < 1
                    || attributes.maxNdefBlocks < 1 || attributes.maxNdefBlocks > 255) {
                return new Type3WriteResult(false,
                        "Type 3 interrupted NDEF area is not safely writable or exceeds supported block addressing",
                        0, 0);
            }

            int maxPerCommand = Math.min(TYPE3_MAX_WRITE_BLOCKS, attributes.maxBlocksPerWrite);
            int block = 1;
            while (block <= attributes.maxNdefBlocks) {
                int count = Math.min(maxPerCommand, attributes.maxNdefBlocks - block + 1);
                byte[][] zeroBlocks = new byte[count][16];
                byte[] response;
                String writeError;
                try {
                    response = technology.transceive(buildWriteWithoutEncryptionCommand(
                            expectedIdm, TYPE3_NDEF_READ_WRITE_SERVICE, block, zeroBlocks));
                    writeError = parseWriteWithoutEncryptionResponse(response, expectedIdm);
                } finally {
                    for (byte[] zeroBlock : zeroBlocks) Arrays.fill(zeroBlock, (byte) 0);
                }
                if (writeError != null) {
                    return new Type3WriteResult(false,
                            "Type 3 recovery failed while clearing NDEF block " + block
                                    + ": " + writeError + "; WriteF remains set for another recovery attempt",
                            0, blocksWritten);
                }
                blocksWritten += count;
                block += count;
            }

            byte[] emptyAttribute = originalAttribute.clone();
            emptyAttribute[9] = 0x00;
            emptyAttribute[11] = 0x00;
            emptyAttribute[12] = 0x00;
            emptyAttribute[13] = 0x00;
            updateAttributeChecksum(emptyAttribute);
            try {
                byte[] response = technology.transceive(buildWriteWithoutEncryptionCommand(
                        expectedIdm, TYPE3_NDEF_READ_WRITE_SERVICE, 0,
                        new byte[][] {emptyAttribute}));
                String writeError = parseWriteWithoutEncryptionResponse(response, expectedIdm);
                if (writeError != null) {
                    return new Type3WriteResult(false,
                            "Type 3 recovery cleared the data area but could not commit the empty Attribute Information Block: "
                                    + writeError, 0, blocksWritten);
                }
                blocksWritten++;
            } finally {
                Arrays.fill(emptyAttribute, (byte) 0);
            }
        } catch (IOException | RuntimeException failure) {
            return new Type3WriteResult(false,
                    failure.getClass().getSimpleName() + "; Type 3 recovery may be retried while WriteF remains set",
                    0, blocksWritten);
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
            if (originalAttribute != null) Arrays.fill(originalAttribute, (byte) 0);
        }

        Type3NdefResult verified = readType3Ndef(tag, expectedIdm);
        boolean success = verified != null && verified.isSuccess()
                && verified.attributes.writeFlag == 0 && verified.message.length == 0;
        if (verified != null && verified.message != null) Arrays.fill(verified.message, (byte) 0);
        return success
                ? new Type3WriteResult(true, null, 0, blocksWritten)
                : new Type3WriteResult(false,
                        "Type 3 recovery read-back verification failed; inspect the tag before retrying",
                        0, blocksWritten);
    }

    private static boolean restoreType3PreviousState(NfcF technology, byte[] idm,
                                                      byte[] originalAttribute, byte[] previousMessage,
                                                      int maxBlocksPerWrite) {
        if (technology == null || idm == null || originalAttribute == null
                || originalAttribute.length != 16 || previousMessage == null
                || maxBlocksPerWrite < 1) return false;
        try {
            int previousBlocks = (previousMessage.length + 15) / 16;
            int maxPerCommand = Math.min(TYPE3_MAX_WRITE_BLOCKS, maxBlocksPerWrite);
            int offset = 0;
            int block = 1;
            while (block <= previousBlocks) {
                int count = Math.min(maxPerCommand, previousBlocks - block + 1);
                byte[][] dataBlocks = new byte[count][16];
                for (int i = 0; i < count; i++) {
                    for (int j = 0; j < 16 && offset < previousMessage.length; j++) {
                        dataBlocks[i][j] = previousMessage[offset++];
                    }
                }
                byte[] response = technology.transceive(buildWriteWithoutEncryptionCommand(
                        idm, TYPE3_NDEF_READ_WRITE_SERVICE, block, dataBlocks));
                String error = parseWriteWithoutEncryptionResponse(response, idm);
                for (byte[] data : dataBlocks) Arrays.fill(data, (byte) 0);
                if (error != null) return false;
                block += count;
            }
            byte[] response = technology.transceive(buildWriteWithoutEncryptionCommand(
                    idm, TYPE3_NDEF_READ_WRITE_SERVICE, 0, new byte[][] {originalAttribute}));
            return parseWriteWithoutEncryptionResponse(response, idm) == null;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    static byte[] buildWriteWithoutEncryptionCommand(byte[] idm, int serviceCode,
                                                       int firstBlock, byte[][] blocks) {
        if (idm == null || idm.length != 8 || serviceCode < 0 || serviceCode > 0xFFFF
                || firstBlock < 0 || firstBlock > 0xFF || blocks == null
                || blocks.length < 1 || blocks.length > TYPE3_MAX_WRITE_BLOCKS
                || firstBlock + blocks.length > 0x100) {
            throw new IllegalArgumentException("invalid FeliCa Write Without Encryption parameters");
        }
        byte[] command = new byte[14 + blocks.length * 18];
        command[0] = (byte) command.length;
        command[1] = 0x08;
        System.arraycopy(idm, 0, command, 2, 8);
        command[10] = 0x01;
        command[11] = (byte) serviceCode;
        command[12] = (byte) (serviceCode >>> 8);
        command[13] = (byte) blocks.length;
        int cursor = 14;
        for (int i = 0; i < blocks.length; i++) {
            if (blocks[i] == null || blocks[i].length != 16) {
                throw new IllegalArgumentException("FeliCa write block must contain 16 bytes");
            }
            command[cursor++] = (byte) 0x80;
            command[cursor++] = (byte) (firstBlock + i);
            System.arraycopy(blocks[i], 0, command, cursor, 16);
            cursor += 16;
        }
        return command;
    }

    static String parseWriteWithoutEncryptionResponse(byte[] response, byte[] expectedIdm) {
        if (response == null || response.length < 12 || (response[1] & 0xFF) != 0x09
                || expectedIdm == null || expectedIdm.length != 8) {
            return "invalid FeliCa write response";
        }
        int reportedLength = response[0] & 0xFF;
        if (reportedLength != response.length || reportedLength != 12) return "invalid FeliCa response length";
        if (!constantTimeEquals(Arrays.copyOfRange(response, 2, 10), expectedIdm)) {
            return "FeliCa IDm mismatch";
        }
        int status1 = response[10] & 0xFF;
        int status2 = response[11] & 0xFF;
        if (status1 != 0 || status2 != 0) {
            return String.format(java.util.Locale.ROOT, "FeliCa status %02X/%02X", status1, status2);
        }
        return null;
    }

    private static void updateAttributeChecksum(byte[] attribute) {
        if (attribute == null || attribute.length != 16) throw new IllegalArgumentException("invalid Type 3 attribute block");
        int checksum = 0;
        for (int i = 0; i < 14; i++) checksum = (checksum + (attribute[i] & 0xFF)) & 0xFFFF;
        attribute[14] = (byte) (checksum >>> 8);
        attribute[15] = (byte) checksum;
    }

    static Type3AttributeInfo parseType3AttributeBlock(byte[] block) {
        if (block == null || block.length != 16) return null;
        int version = block[0] & 0xFF;
        int nbr = block[1] & 0xFF;
        int nbw = block[2] & 0xFF;
        int nmaxb = readUnsignedShort(block, 3);
        int writeFlag = block[9] & 0xFF;
        int rwFlag = block[10] & 0xFF;
        int ndefLength = ((block[11] & 0xFF) << 16)
                | ((block[12] & 0xFF) << 8) | (block[13] & 0xFF);
        int expectedChecksum = readUnsignedShort(block, 14);
        int checksum = 0;
        for (int i = 0; i < 14; i++) checksum = (checksum + (block[i] & 0xFF)) & 0xFFFF;
        if (checksum != expectedChecksum || version != 0x10 || nbr < 1 || nbr > 15
                || nmaxb < 1 || nmaxb > 255 || (rwFlag != 0 && rwFlag != 1)
                || nbw > 15 || (rwFlag == 1 && nbw < 1)
                || (writeFlag != 0 && writeFlag != 0x0F)
                || ndefLength > (long) nmaxb * 16L) {
            return null;
        }
        return new Type3AttributeInfo(version, nbr, nbw, nmaxb, writeFlag, rwFlag, ndefLength);
    }

    private static int readUnsignedShort(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    static byte[] buildPollingCommand(int systemCode) {
        if (systemCode < 0 || systemCode > 0xFFFF) throw new IllegalArgumentException("invalid FeliCa system code");
        return new byte[] {0x06, 0x00, (byte) (systemCode >>> 8), (byte) systemCode, 0x01, 0x00};
    }

    static byte[] buildReadWithoutEncryptionCommand(byte[] idm, int serviceCode,
                                                     int firstBlock, int blockCount) {
        if (idm == null || idm.length != 8 || serviceCode < 0 || serviceCode > 0xFFFF
                || firstBlock < 0 || firstBlock > 0xFF || blockCount < 1 || blockCount > 8
                || firstBlock + blockCount > 0x100) {
            throw new IllegalArgumentException("invalid FeliCa Read Without Encryption parameters");
        }
        byte[] command = new byte[14 + blockCount * 2];
        command[0] = (byte) command.length;
        command[1] = 0x06;
        System.arraycopy(idm, 0, command, 2, 8);
        command[10] = 0x01; // one service
        command[11] = (byte) (serviceCode & 0xFF); // FeliCa service code is little-endian
        command[12] = (byte) ((serviceCode >>> 8) & 0xFF);
        command[13] = (byte) blockCount;
        for (int i = 0; i < blockCount; i++) {
            command[14 + i * 2] = (byte) 0x80; // two-byte block-list element
            command[15 + i * 2] = (byte) (firstBlock + i);
        }
        return command;
    }

    static ReadResult parseReadWithoutEncryptionResponse(byte[] response,
                                                          byte[] expectedIdm,
                                                          int requestedBlockCount) {
        if (response == null || response.length < 13 || expectedIdm == null
                || expectedIdm.length != 8 || requestedBlockCount < 1 || requestedBlockCount > 8
                || (response[1] & 0xFF) != 0x07) {
            return new ReadResult(null, -1, -1, "invalid FeliCa read response");
        }
        int reportedLength = response[0] & 0xFF;
        if (reportedLength != response.length || reportedLength < 13) {
            return new ReadResult(null, -1, -1, "invalid FeliCa response length");
        }
        for (int i = 0; i < 8; i++) {
            if (response[2 + i] != expectedIdm[i]) {
                return new ReadResult(null, -1, -1, "FeliCa IDm mismatch");
            }
        }
        int status1 = response[10] & 0xFF;
        int status2 = response[11] & 0xFF;
        int returnedCount = response[12] & 0xFF;
        if (status1 != 0 || status2 != 0) {
            return new ReadResult(null, status1, status2, "FeliCa service access rejected");
        }
        if (returnedCount != requestedBlockCount
                || reportedLength != 13 + returnedCount * 16
                ) {
            return new ReadResult(null, status1, status2, "FeliCa block count or payload length mismatch");
        }
        List<byte[]> blocks = new ArrayList<>();
        for (int i = 0; i < returnedCount; i++) {
            blocks.add(java.util.Arrays.copyOfRange(response, 13 + i * 16, 29 + i * 16));
        }
        return new ReadResult(blocks, status1, status2, null);
    }

    private static void wipe(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }

    private static void wipeBlocks(List<byte[]> blocks) {
        if (blocks == null) return;
        for (byte[] block : blocks) if (block != null) Arrays.fill(block, (byte) 0);
    }

    private static boolean constantTimeEquals(byte[] left, byte[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        int diff = 0;
        for (int i = 0; i < left.length; i++) diff |= left[i] ^ right[i];
        return diff == 0;
    }

    static final class RawWriteResult {
        final boolean success;
        final String error;
        final boolean rollbackVerified;
        RawWriteResult(boolean success, String error, boolean rollbackVerified) {
            this.success = success;
            this.error = error;
            this.rollbackVerified = rollbackVerified;
        }
    }

    /** Reads one 16-byte FeliCa block from an explicitly supplied service code. */
    static byte[] readRawBlock(Tag tag, byte[] expectedIdm, int serviceCode, int blockNumber)
            throws IOException {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8
                || serviceCode < 0 || serviceCode > 0xFFFF || blockNumber < 0 || blockNumber > 0xFF) {
            throw new IOException("invalid FeliCa read parameters");
        }
        NfcF technology = NfcF.get(tag);
        if (technology == null) throw new IOException("NFC-F unavailable");
        boolean connected = false;
        try {
            technology.connect(); connected = true;
            PollingResponse polling = parsePollingResponse(technology.transceive(buildPollingCommand()));
            if (polling == null || !constantTimeEquals(polling.idm, expectedIdm)) {
                throw new IOException("FeliCa IDm verification failed");
            }
            byte[] response = technology.transceive(buildReadWithoutEncryptionCommand(
                    expectedIdm, serviceCode, blockNumber, 1));
            ReadResult parsed;
            try {
                parsed = parseReadWithoutEncryptionResponse(response, expectedIdm, 1);
            } finally {
                wipe(response);
            }
            if (!parsed.isSuccess() || parsed.blocks.isEmpty()) {
                wipeBlocks(parsed.blocks);
                throw new IOException(parsed.error == null ? "FeliCa read rejected" : parsed.error);
            }
            try {
                return parsed.blocks.get(0).clone();
            } finally {
                wipeBlocks(parsed.blocks);
            }
        } finally {
            if (connected) try { technology.close(); } catch (IOException ignored) { }
        }
    }

    /** Writes one FeliCa block, verifies it by read-back and attempts a verified rollback. */
    static RawWriteResult writeRawBlock(Tag tag, byte[] expectedIdm, int serviceCode,
                                        int blockNumber, byte[] data) {
        if (tag == null || expectedIdm == null || expectedIdm.length != 8
                || serviceCode < 0 || serviceCode > 0xFFFF || blockNumber < 0 || blockNumber > 0xFF
                || data == null || data.length != 16) {
            return new RawWriteResult(false, "invalid FeliCa write parameters", false);
        }
        // Type 3 NDEF service block 0 is the Attribute Information Block (AIB), not
        // arbitrary user payload. NDEF format/erase owns its checksum and commit fields.
        if (serviceCode == TYPE3_NDEF_READ_WRITE_SERVICE && blockNumber == 0) {
            return new RawWriteResult(false, "Type 3 NDEF Attribute Information Block 0 is reserved", false);
        }
        NfcF technology = NfcF.get(tag);
        if (technology == null) return new RawWriteResult(false, "NFC-F unavailable", false);
        boolean connected = false;
        byte[] oldData = null;
        byte[] verifyData = null;
        try {
            technology.connect(); connected = true;
            PollingResponse polling = parsePollingResponse(technology.transceive(buildPollingCommand()));
            if (polling == null || !constantTimeEquals(polling.idm, expectedIdm)) {
                return new RawWriteResult(false, "FeliCa IDm verification failed", false);
            }
            byte[] readResponse = technology.transceive(buildReadWithoutEncryptionCommand(
                    expectedIdm, serviceCode, blockNumber, 1));
            ReadResult before;
            try {
                before = parseReadWithoutEncryptionResponse(readResponse, expectedIdm, 1);
            } finally {
                wipe(readResponse);
            }
            if (!before.isSuccess() || before.blocks.isEmpty()) {
                wipeBlocks(before.blocks);
                return new RawWriteResult(false, before.error == null ? "FeliCa read rejected" : before.error, false);
            }
            try { oldData = before.blocks.get(0).clone(); }
            finally { wipeBlocks(before.blocks); }
            byte[][] payload = new byte[][] { data.clone() };
            String writeError;
            byte[] writeCommand = buildWriteWithoutEncryptionCommand(
                    expectedIdm, serviceCode, blockNumber, payload);
            byte[] writeResponse = null;
            try {
                writeResponse = technology.transceive(writeCommand);
                writeError = parseWriteWithoutEncryptionResponse(writeResponse, expectedIdm);
            } catch (IOException | RuntimeException writeFailure) {
                writeError = "FeliCa write response was lost or transport failed";
            } finally {
                wipe(writeCommand);
                wipe(writeResponse);
                wipeBlocks(Arrays.asList(payload));
            }
            byte[] verificationCommand = buildReadWithoutEncryptionCommand(
                    expectedIdm, serviceCode, blockNumber, 1);
            byte[] verificationResponse = null;
            ReadResult after = null;
            try {
                verificationResponse = technology.transceive(verificationCommand);
                after = parseReadWithoutEncryptionResponse(verificationResponse, expectedIdm, 1);
            } catch (IOException | RuntimeException readBackFailure) {
                // Continue to a restore attempt. A missing ACK/read response is not proof
                // that Write Without Encryption did not commit the requested block.
            } finally {
                wipe(verificationCommand);
                wipe(verificationResponse);
            }
            if (after != null && after.isSuccess() && !after.blocks.isEmpty()) {
                try { verifyData = after.blocks.get(0).clone(); }
                finally { wipeBlocks(after.blocks); }
            } else if (after != null) {
                wipeBlocks(after.blocks);
            }
            if (verifyData != null && constantTimeEquals(verifyData, data)) {
                // Read-back is authoritative even if the Write response was lost/malformed.
                return new RawWriteResult(true, null, false);
            }

            boolean restored = verifyData != null && constantTimeEquals(verifyData, oldData);
            if (!restored) {
                byte[][] restore = new byte[][] { oldData.clone() };
                byte[] restoreCommand = buildWriteWithoutEncryptionCommand(
                        expectedIdm, serviceCode, blockNumber, restore);
                byte[] restoreResponse = null;
                try {
                    restoreResponse = technology.transceive(restoreCommand);
                    restored = parseWriteWithoutEncryptionResponse(restoreResponse, expectedIdm) == null;
                } catch (IOException | RuntimeException restoreFailure) {
                    restored = false;
                } finally {
                    wipe(restoreCommand);
                    wipe(restoreResponse);
                    wipeBlocks(Arrays.asList(restore));
                }
                // Verify the restoration even when its acknowledgement was lost.
                byte[] restoredCommand = buildReadWithoutEncryptionCommand(
                        expectedIdm, serviceCode, blockNumber, 1);
                byte[] restoredResponse = null;
                ReadResult check = null;
                try {
                    restoredResponse = technology.transceive(restoredCommand);
                    check = parseReadWithoutEncryptionResponse(restoredResponse, expectedIdm, 1);
                } catch (IOException | RuntimeException readBackFailure) {
                    restored = false;
                } finally {
                    wipe(restoredCommand);
                    wipe(restoredResponse);
                }
                boolean restoredBytesMatch = check != null && check.isSuccess() && !check.blocks.isEmpty()
                        && constantTimeEquals(check.blocks.get(0), oldData);
                if (check != null) wipeBlocks(check.blocks);
                restored = restoredBytesMatch;
            }
            String reason = writeError == null ? "write verification failed" : writeError;
            return new RawWriteResult(false, reason + (restored
                    ? "; original block verified intact/restored"
                    : "; original block restoration is unverified"), restored);
        } catch (IOException | RuntimeException failure) {
            return new RawWriteResult(false, failure.getClass().getSimpleName(), false);
        } finally {
            wipe(oldData); wipe(verifyData);
            if (connected) try { technology.close(); } catch (IOException ignored) { }
        }
    }

    static byte[] buildPollingCommand() {
        // System code FFFF selects any system; request system code in the polling response.
        return new byte[] {0x06, 0x00, (byte) 0xFF, (byte) 0xFF, 0x01, 0x00};
    }

    static byte[] buildRequestSystemCodeCommand(byte[] idm) {
        if (idm == null || idm.length != 8) throw new IllegalArgumentException("FeliCa IDm must be 8 bytes");
        byte[] command = new byte[10];
        command[0] = 0x0A;
        command[1] = 0x0C;
        System.arraycopy(idm, 0, command, 2, 8);
        return command;
    }

    static final class PollingResponse {
        final byte[] idm;
        final byte[] pmm;
        final byte[] systemCode;
        PollingResponse(byte[] idm, byte[] pmm, byte[] systemCode) {
            this.idm = idm;
            this.pmm = pmm;
            this.systemCode = systemCode;
        }
    }

    static PollingResponse parsePollingResponse(byte[] response) {
        if (response == null || response.length < 18 || (response[1] & 0xFF) != 0x01) return null;
        int reportedLength = response[0] & 0xFF;
        if (reportedLength != response.length || (reportedLength != 18 && reportedLength != 20)) return null;
        byte[] idm = new byte[8];
        byte[] pmm = new byte[8];
        System.arraycopy(response, 2, idm, 0, 8);
        System.arraycopy(response, 10, pmm, 0, 8);
        byte[] systemCode = reportedLength >= 20
                ? new byte[] {response[18], response[19]} : null;
        return new PollingResponse(idm, pmm, systemCode);
    }

    static List<byte[]> parseRequestSystemCodeResponse(byte[] response, byte[] expectedIdm) {
        if (response == null || response.length < 11 || (response[1] & 0xFF) != 0x0D
                || expectedIdm == null || expectedIdm.length != 8) return Collections.emptyList();
        int reportedLength = response[0] & 0xFF;
        if (reportedLength != response.length || reportedLength < 11) return Collections.emptyList();
        for (int i = 0; i < 8; i++) {
            if (response[2 + i] != expectedIdm[i]) return Collections.emptyList();
        }
        int count = response[10] & 0xFF;
        if (count > 32 || reportedLength != 11 + count * 2) return Collections.emptyList();
        List<byte[]> codes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            codes.add(new byte[] {response[11 + i * 2], response[12 + i * 2]});
        }
        return codes;
    }
}
