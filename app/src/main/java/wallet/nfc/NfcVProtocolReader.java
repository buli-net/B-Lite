package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.NfcV;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** ISO/IEC 15693 discovery, block-security inspection, bounded reader and NFC Forum Type 5 NDEF IO. */
final class NfcVProtocolReader {
    private static final int FLAG_HIGH_DATA_RATE = 0x02;
    private static final int COMMAND_GET_SYSTEM_INFORMATION = 0x2B;
    private static final int COMMAND_READ_SINGLE_BLOCK = 0x20;
    private static final int COMMAND_READ_MULTIPLE_BLOCKS = 0x23;
    private static final int COMMAND_GET_MULTIPLE_BLOCK_SECURITY_STATUS = 0x2C;
    private static final int COMMAND_WRITE_SINGLE_BLOCK = 0x21;
    private static final int COMMAND_EXTENDED_READ_SINGLE_BLOCK = 0x30;
    private static final int COMMAND_EXTENDED_WRITE_SINGLE_BLOCK = 0x31;
    private static final int COMMAND_EXTENDED_READ_MULTIPLE_BLOCKS = 0x33;
    static final int MAX_TYPE5_NDEF_AREA_BYTES = 16 * 1024;
    private static final int MAX_TYPE5_FALLBACK_AREA_BYTES = 2040;
    static final int MAX_PREVIEW_BLOCKS = 80;
    private static final int MAX_MULTIPLE_BLOCKS_PER_COMMAND = 32;
    // Conservative response payload cap for Android NfcV.transceive implementations.
    private static final int MAX_MULTIPLE_READ_DATA_BYTES = 192;

    static final class SystemInformation {
        final byte[] uid;
        final int informationFlags;
        final Integer dsfid;
        final Integer afi;
        final Integer blockCount;
        final Integer blockSize;
        final Integer icReference;

        SystemInformation(byte[] uid, int informationFlags, Integer dsfid, Integer afi,
                          Integer blockCount, Integer blockSize, Integer icReference) {
            this.uid = uid == null ? new byte[0] : uid.clone();
            this.informationFlags = informationFlags;
            this.dsfid = dsfid;
            this.afi = afi;
            this.blockCount = blockCount;
            this.blockSize = blockSize;
            this.icReference = icReference;
        }
    }

    static final class Inspection {
        final SystemInformation systemInformation;
        final String error;

        Inspection(SystemInformation systemInformation, String error) {
            this.systemInformation = systemInformation;
            this.error = error;
        }

        boolean isAvailable() { return systemInformation != null; }
    }

    static final class Block {
        final int number;
        final byte[] data;
        final int errorCode;
        // null means the tag does not expose block-security status or the query failed.
        final Boolean locked;

        Block(int number, byte[] data, int errorCode) {
            this(number, data, errorCode, null);
        }

        Block(int number, byte[] data, int errorCode, Boolean locked) {
            this.number = number;
            this.data = data == null ? null : data.clone();
            this.errorCode = errorCode;
            this.locked = locked;
        }

        boolean isReadable() { return data != null; }
    }

    static final class ReadResult {
        final SystemInformation systemInformation;
        final List<Block> blocks;
        final String error;

        ReadResult(SystemInformation systemInformation, List<Block> blocks, String error) {
            this.systemInformation = systemInformation;
            this.blocks = blocks == null ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(blocks));
            this.error = error;
        }
    }

    private NfcVProtocolReader() { }

    static Inspection inspect(Tag tag) {
        if (tag == null) return new Inspection(null, "tag unavailable");
        NfcV technology = NfcV.get(tag);
        if (technology == null) return new Inspection(null, "NFC-V unavailable");
        boolean connected = false;
        try {
            technology.connect();
            connected = true;
            byte[] response = technology.transceive(buildGetSystemInformationCommand());
            SystemInformation info = parseSystemInformation(response);
            if (info == null) return new Inspection(null, "invalid Get System Information response");
            return new Inspection(info, null);
        } catch (IOException | RuntimeException failure) {
            return new Inspection(null, failure.getClass().getSimpleName());
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    static ReadResult readFirstBlocks(Tag tag, byte[] expectedUid, int requestedBlocks) {
        if (tag == null) return new ReadResult(null, null, "tag unavailable");
        if (expectedUid == null || expectedUid.length != 8) {
            return new ReadResult(null, null, "invalid expected NFC-V UID");
        }
        NfcV technology = NfcV.get(tag);
        if (technology == null) return new ReadResult(null, null, "NFC-V unavailable");
        if (requestedBlocks < 1 || requestedBlocks > MAX_PREVIEW_BLOCKS) {
            return new ReadResult(null, null, "block count outside safe limit");
        }

        boolean connected = false;
        List<Block> blocks = new ArrayList<>();
        try {
            technology.connect();
            connected = true;
            SystemInformation info = parseSystemInformation(
                    technology.transceive(buildGetSystemInformationCommand()));
            if (info == null) return new ReadResult(null, blocks, "invalid Get System Information response");
            if (!constantTimeEquals(info.uid, expectedUid)) {
                return new ReadResult(info, blocks, "NFC-V UID mismatch");
            }
            if (info.blockCount == null || info.blockSize == null) {
                return new ReadResult(info, blocks, "memory geometry not reported by tag");
            }
            int count = Math.min(requestedBlocks, Math.min(info.blockCount, MAX_PREVIEW_BLOCKS));
            int blocksPerFrame = maxBlocksPerFrame(info.blockSize);
            boolean tagLost = false;
            for (int firstBlock = 0; firstBlock < count; firstBlock += blocksPerFrame) {
                int chunkCount = Math.min(blocksPerFrame, count - firstBlock);
                Boolean[] security = null;
                try {
                    security = parseMultipleBlockSecurityStatusResponse(
                            technology.transceive(buildGetMultipleBlockSecurityStatusCommand(
                                    firstBlock, chunkCount)), chunkCount);
                } catch (IOException | RuntimeException ignored) {
                    // Security status is optional on many ISO 15693 products. Keep it unknown.
                }

                List<Block> parsedChunk = null;
                try {
                    byte[] response = technology.transceive(
                            buildReadMultipleBlocksCommand(firstBlock, chunkCount));
                    parsedChunk = parseReadMultipleBlocksResponse(firstBlock, chunkCount,
                            response, info.blockSize, security);
                } catch (IOException | RuntimeException ignored) {
                    // Some tags do not implement Read Multiple Blocks; try bounded single reads.
                }
                if (parsedChunk != null) {
                    blocks.addAll(parsedChunk);
                    continue;
                }

                for (int block = firstBlock; block < firstBlock + chunkCount; block++) {
                    byte[] response;
                    try {
                        response = technology.transceive(buildReadSingleBlockCommand(block));
                    } catch (IOException | RuntimeException failure) {
                        blocks.add(new Block(block, null, -1,
                                security == null ? null : security[block - firstBlock]));
                        // A transport failure commonly means the tag left the field. Do not
                        // spend additional NFC timeouts on a tag that is no longer present.
                        tagLost = true;
                        break;
                    }
                    Block single = parseReadSingleBlockResponse(block, response, info.blockSize);
                    blocks.add(new Block(single.number, single.data, single.errorCode,
                            security == null ? null : security[block - firstBlock]));
                }
                if (tagLost) break;
            }
            return new ReadResult(info, blocks, null);
        } catch (IOException | RuntimeException failure) {
            return new ReadResult(null, blocks, failure.getClass().getSimpleName());
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static boolean constantTimeEquals(byte[] left, byte[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        int diff = 0;
        for (int i = 0; i < left.length; i++) diff |= left[i] ^ right[i];
        return diff == 0;
    }

    static byte[] buildGetSystemInformationCommand() {
        // Unaddressed mode is valid after a single VICC has been selected by Android reader mode.
        return new byte[] {(byte) FLAG_HIGH_DATA_RATE,
                (byte) COMMAND_GET_SYSTEM_INFORMATION};
    }

    static byte[] buildReadSingleBlockCommand(int blockNumber) {
        if (blockNumber < 0 || blockNumber > 0xFF) {
            throw new IllegalArgumentException("ISO15693 single-block address must fit one byte");
        }
        return new byte[] {(byte) FLAG_HIGH_DATA_RATE,
                (byte) COMMAND_READ_SINGLE_BLOCK, (byte) blockNumber};
    }


    static byte[] buildReadMultipleBlocksCommand(int firstBlock, int blockCount) {
        validateBlockRange(firstBlock, blockCount);
        // ISO/IEC 15693 encodes the number of blocks as N-1.
        return new byte[] {(byte) FLAG_HIGH_DATA_RATE, (byte) COMMAND_READ_MULTIPLE_BLOCKS,
                (byte) firstBlock, (byte) (blockCount - 1)};
    }

    static byte[] buildGetMultipleBlockSecurityStatusCommand(int firstBlock, int blockCount) {
        validateBlockRange(firstBlock, blockCount);
        return new byte[] {(byte) FLAG_HIGH_DATA_RATE,
                (byte) COMMAND_GET_MULTIPLE_BLOCK_SECURITY_STATUS,
                (byte) firstBlock, (byte) (blockCount - 1)};
    }

    static int maxBlocksPerFrame(int blockSize) {
        if (blockSize < 1 || blockSize > 32) {
            throw new IllegalArgumentException("invalid ISO15693 block size");
        }
        return Math.max(1, Math.min(MAX_MULTIPLE_BLOCKS_PER_COMMAND,
                MAX_MULTIPLE_READ_DATA_BYTES / blockSize));
    }

    private static void validateBlockRange(int firstBlock, int blockCount) {
        if (firstBlock < 0 || firstBlock > 0xFF || blockCount < 1
                || blockCount > MAX_MULTIPLE_BLOCKS_PER_COMMAND || firstBlock + blockCount > 0x100) {
            throw new IllegalArgumentException("invalid ISO15693 block range");
        }
    }

    static List<Block> parseReadMultipleBlocksResponse(int firstBlock, int blockCount,
                                                        byte[] response, int blockSize,
                                                        Boolean[] securityStatus) {
        validateBlockRange(firstBlock, blockCount);
        if (response == null || blockSize < 1 || blockSize > 32
                || response.length != 1 + blockCount * blockSize) return null;
        if ((response[0] & 0x01) != 0) return null;
        if (securityStatus != null && securityStatus.length != blockCount) return null;
        List<Block> parsed = new ArrayList<>(blockCount);
        int cursor = 1;
        for (int i = 0; i < blockCount; i++) {
            byte[] data = Arrays.copyOfRange(response, cursor, cursor + blockSize);
            cursor += blockSize;
            parsed.add(new Block(firstBlock + i, data, -1,
                    securityStatus == null ? null : securityStatus[i]));
        }
        return parsed;
    }

    static Boolean[] parseMultipleBlockSecurityStatusResponse(byte[] response, int blockCount) {
        if (blockCount < 1 || blockCount > MAX_MULTIPLE_BLOCKS_PER_COMMAND || response == null
                || response.length != blockCount + 1 || (response[0] & 0x01) != 0) return null;
        Boolean[] statuses = new Boolean[blockCount];
        for (int i = 0; i < blockCount; i++) {
            int status = response[i + 1] & 0xFF;
            // ISO 15693 block security status bit 0 indicates the locked state.
            statuses[i] = (status & 0x01) != 0;
        }
        return statuses;
    }

    static SystemInformation parseSystemInformation(byte[] response) {
        if (response == null || response.length < 10) return null;
        int responseFlags = response[0] & 0xFF;
        if ((responseFlags & 0x01) != 0) return null;
        int infoFlags = response[1] & 0xFF;
        byte[] uid = Arrays.copyOfRange(response, 2, 10);
        int cursor = 10;
        Integer dsfid = null;
        Integer afi = null;
        Integer blockCount = null;
        Integer blockSize = null;
        Integer icReference = null;

        if ((infoFlags & 0x01) != 0) {
            if (cursor >= response.length) return null;
            dsfid = response[cursor++] & 0xFF;
        }
        if ((infoFlags & 0x02) != 0) {
            if (cursor >= response.length) return null;
            afi = response[cursor++] & 0xFF;
        }
        if ((infoFlags & 0x04) != 0) {
            if (cursor + 1 >= response.length) return null;
            blockCount = (response[cursor++] & 0xFF) + 1;
            blockSize = (response[cursor++] & 0xFF) + 1;
            if (blockSize < 1 || blockSize > 32 || blockCount < 1) return null;
        }
        if ((infoFlags & 0x08) != 0) {
            if (cursor >= response.length) return null;
            icReference = response[cursor++] & 0xFF;
        }
        return new SystemInformation(uid, infoFlags, dsfid, afi, blockCount,
                blockSize, icReference);
    }

    static Block parseReadSingleBlockResponse(int blockNumber, byte[] response, int expectedBlockSize) {
        if (response == null || response.length < 1 || expectedBlockSize < 1) {
            return new Block(blockNumber, null, -1);
        }
        int flags = response[0] & 0xFF;
        if ((flags & 0x01) != 0) {
            int error = response.length > 1 ? response[1] & 0xFF : -1;
            return new Block(blockNumber, null, error);
        }
        if (response.length != expectedBlockSize + 1) {
            return new Block(blockNumber, null, -1);
        }
        return new Block(blockNumber, Arrays.copyOfRange(response, 1, response.length), -1);
    }

    /** Parsed NFC Forum Type 5 Capability Container. */
    static final class Type5CapabilityContainer {
        final byte[] raw;
        final int length;
        final int mappingVersion;
        final int readAccess;
        final int writeAccess;
        final int additionalFeatures;
        final int memoryLengthUnits;
        final int areaBytes;
        final boolean extendedAddressing;
        final boolean supportsMultipleRead;

        Type5CapabilityContainer(byte[] raw, int length, int mappingVersion, int readAccess,
                                 int writeAccess, int additionalFeatures, int memoryLengthUnits,
                                 int areaBytes, boolean extendedAddressing) {
            this.raw = raw.clone();
            this.length = length;
            this.mappingVersion = mappingVersion;
            this.readAccess = readAccess;
            this.writeAccess = writeAccess;
            this.additionalFeatures = additionalFeatures;
            this.memoryLengthUnits = memoryLengthUnits;
            this.areaBytes = areaBytes;
            this.extendedAddressing = extendedAddressing;
            this.supportsMultipleRead = (additionalFeatures & 0x01) != 0;
        }

        boolean isReadable() { return readAccess == 0; }
        boolean isWritable() { return writeAccess == 0; }
        int capacityBytes() { return areaBytes; }
    }

    static final class Type5NdefResult {
        final Type5CapabilityContainer capabilityContainer;
        final byte[] message;
        final byte[] memorySnapshot;
        final int ndefTlvOffset;
        final int ndefLengthFieldSize;
        final boolean ndefTlvPresent;
        final String error;

        Type5NdefResult(Type5CapabilityContainer capabilityContainer, byte[] message,
                        byte[] memorySnapshot, int ndefTlvOffset,
                        int ndefLengthFieldSize, boolean ndefTlvPresent, String error) {
            this.capabilityContainer = capabilityContainer;
            this.message = message == null ? null : message.clone();
            this.memorySnapshot = memorySnapshot == null ? null : memorySnapshot.clone();
            this.ndefTlvOffset = ndefTlvOffset;
            this.ndefLengthFieldSize = ndefLengthFieldSize;
            this.ndefTlvPresent = ndefTlvPresent;
            this.error = error;
        }

        boolean isSuccess() {
            return error == null && capabilityContainer != null && message != null
                    && memorySnapshot != null && ndefTlvOffset >= 0;
        }
    }

    static final class Type5WriteResult {
        final boolean success;
        final String error;
        final int bytesWritten;
        final int blocksWritten;
        final boolean previousDataRestored;

        Type5WriteResult(boolean success, String error, int bytesWritten,
                         int blocksWritten, boolean previousDataRestored) {
            this.success = success;
            this.error = error;
            this.bytesWritten = bytesWritten;
            this.blocksWritten = blocksWritten;
            this.previousDataRestored = previousDataRestored;
        }
    }

    private static final class Type5TlvInfo {
        final byte[] message;
        final int tlvOffset;
        final int lengthFieldSize;
        final boolean present;
        Type5TlvInfo(byte[] message, int tlvOffset, int lengthFieldSize, boolean present) {
            this.message = message;
            this.tlvOffset = tlvOffset;
            this.lengthFieldSize = lengthFieldSize;
            this.present = present;
        }
    }

    /** Reads an NFC Forum Type 5 NDEF area through ISO/IEC 15693 block commands. */
    static Type5NdefResult readType5Ndef(Tag tag, byte[] expectedUid) {
        if (tag == null || expectedUid == null || expectedUid.length != 8) {
            return new Type5NdefResult(null, null, null, -1, 0, false, "invalid Type 5 tag identity");
        }
        NfcV technology = NfcV.get(tag);
        if (technology == null) {
            return new Type5NdefResult(null, null, null, -1, 0, false, "NFC-V unavailable");
        }
        boolean connected = false;
        try {
            technology.setTimeout(3500);
            technology.connect();
            connected = true;
            SystemInformation info = parseSystemInformation(
                    technology.transceive(buildGetSystemInformationCommand()));
            if (info == null || info.blockCount == null || info.blockSize == null
                    || info.blockSize < 1 || info.blockSize > 32) {
                return new Type5NdefResult(null, null, null, -1, 0, false,
                        "ISO 15693 memory geometry is unavailable or unsupported");
            }
            if (!constantTimeEquals(info.uid, expectedUid)) {
                return new Type5NdefResult(null, null, null, -1, 0, false, "NFC-V UID mismatch");
            }
            Block first = readType5Block(technology, 0, false, info.blockSize);
            if (!first.isReadable()) {
                return new Type5NdefResult(null, null, null, -1, 0, false,
                        "Type 5 Capability Container block could not be read");
            }
            int magic = first.data[0] & 0xFF;
            int ccLength = magic == 0xE1 ? 4 : magic == 0xE2 ? 8 : 0;
            if (ccLength == 0) {
                return new Type5NdefResult(null, null, null, -1, 0, false,
                        "NFC-V tag does not contain a Type 5 Capability Container (E1/E2)");
            }
            byte[] ccBytes = new byte[ccLength];
            int copied = Math.min(first.data.length, ccLength);
            System.arraycopy(first.data, 0, ccBytes, 0, copied);
            if (copied < ccLength) {
                int nextBlock = 1;
                while (copied < ccLength) {
                    Block next = readType5Block(technology, nextBlock++, magic == 0xE2, info.blockSize);
                    if (!next.isReadable()) {
                        return new Type5NdefResult(null, null, null, -1, 0, false,
                                "Type 5 extended Capability Container could not be read");
                    }
                    int take = Math.min(next.data.length, ccLength - copied);
                    System.arraycopy(next.data, 0, ccBytes, copied, take);
                    copied += take;
                }
            }
            Type5CapabilityContainer cc = parseType5CapabilityContainer(ccBytes);
            if (cc == null || !cc.isReadable()) {
                return new Type5NdefResult(null, null, null, -1, 0, false,
                        "Type 5 Capability Container is invalid, unsupported or read-protected");
            }
            if (cc.areaBytes < 3 || cc.areaBytes > MAX_TYPE5_NDEF_AREA_BYTES) {
                return new Type5NdefResult(cc, null, null, -1, 0, false,
                        "Type 5 NDEF area exceeds the safe supported capacity");
            }
            if (!cc.extendedAddressing && cc.areaBytes > MAX_TYPE5_FALLBACK_AREA_BYTES) {
                return new Type5NdefResult(cc, null, null, -1, 0, false,
                        "Type 5 E1 memory area exceeds one-byte block addressing");
            }
            long physicalBytes = (long) info.blockCount * info.blockSize;
            long requiredBytes = (long) cc.length + cc.areaBytes;
            // Older Get-System-Information responses expose only a one-byte block count.
            // E2 tags may legitimately exceed that count; the valid E2 CC bounds all access.
            if (requiredBytes > physicalBytes && !(cc.extendedAddressing && info.blockCount == 256)) {
                return new Type5NdefResult(cc, null, null, -1, 0, false,
                        "Type 5 Capability Container exceeds reported tag memory geometry");
            }
            int blocksToRead = (int) ((requiredBytes + info.blockSize - 1) / info.blockSize);
            if (blocksToRead < 1 || blocksToRead > 0x10000) {
                return new Type5NdefResult(cc, null, null, -1, 0, false,
                        "Type 5 memory block count exceeds supported addressing");
            }
            byte[] memory = readType5Memory(technology, blocksToRead, info.blockSize,
                    cc.extendedAddressing, cc.supportsMultipleRead);
            if (memory == null || memory.length < requiredBytes) {
                return new Type5NdefResult(cc, null, null, -1, 0, false,
                        "Type 5 NDEF memory could not be read completely");
            }
            byte[] area = Arrays.copyOfRange(memory, cc.length, cc.length + cc.areaBytes);
            Type5TlvInfo tlv = parseType5TlvArea(area);
            if (tlv == null) {
                wipe(memory);
                wipe(area);
                return new Type5NdefResult(cc, null, null, -1, 0, false,
                        "Type 5 TLV area is malformed or contains duplicate NDEF TLVs");
            }
            wipe(area);
            Type5NdefResult completed = new Type5NdefResult(cc, tlv.message, memory,
                    tlv.tlvOffset, tlv.lengthFieldSize, tlv.present, null);
            wipe(tlv.message);
            wipe(memory);
            return completed;
        } catch (IOException | RuntimeException failure) {
            return new Type5NdefResult(null, null, null, -1, 0, false,
                    failure.getClass().getSimpleName());
        } finally {
            if (connected) try { technology.close(); } catch (IOException ignored) { }
        }
    }

    /** Writes or clears only the NDEF TLV. CC, UID, security registers and lock bits are preserved. */
    static Type5WriteResult writeType5Ndef(Tag tag, byte[] expectedUid, byte[] message) {
        if (tag == null || expectedUid == null || expectedUid.length != 8 || message == null
                || message.length > 0xFFFF) {
            return new Type5WriteResult(false, "invalid Type 5 NDEF write parameters", 0, 0, false);
        }
        Type5NdefResult previous = readType5Ndef(tag, expectedUid);
        if (previous == null || !previous.isSuccess()) {
            return new Type5WriteResult(false,
                    previous == null ? "Type 5 NDEF state could not be read" : previous.error,
                    0, 0, false);
        }
        if (!previous.capabilityContainer.isWritable()) {
            return new Type5WriteResult(false, "Type 5 Capability Container declares read-only/proprietary write access",
                    0, 0, false);
        }
        byte[] oldMemory = previous.memorySnapshot.clone();
        byte[] targetMemory = oldMemory.clone();
        byte[] oldArea = Arrays.copyOfRange(oldMemory, previous.capabilityContainer.length,
                previous.capabilityContainer.length + previous.capabilityContainer.areaBytes);
        byte[] replacement = buildType5NdefTlv(message);
        int suffixOffset = previous.ndefTlvOffset + (previous.ndefTlvPresent
                ? 1 + previous.ndefLengthFieldSize + previous.message.length : 0);
        if (suffixOffset < previous.ndefTlvOffset || suffixOffset > oldArea.length) {
            wipe(oldMemory); wipe(targetMemory); wipe(oldArea); wipe(replacement);
            wipe(previous.memorySnapshot); wipe(previous.message);
            return new Type5WriteResult(false, "Malformed Type 5 NDEF TLV offsets", 0, 0, false);
        }
        int terminatorOffset = -1;
        for (int i = suffixOffset; i < oldArea.length; i++) {
            if ((oldArea[i] & 0xFF) == 0xFE) { terminatorOffset = i; break; }
        }
        int suffixEnd = terminatorOffset >= 0 ? terminatorOffset : oldArea.length;
        // Padding NULL TLVs after the final data TLV are free NDEF capacity, not live suffix data.
        while (suffixEnd > suffixOffset && (oldArea[suffixEnd - 1] & 0xFF) == 0x00) suffixEnd--;
        byte[] suffix = Arrays.copyOfRange(oldArea, suffixOffset, suffixEnd);
        int tailStart = terminatorOffset >= 0 ? terminatorOffset + 1 : oldArea.length;
        int firstProtectedByte = tailStart;
        int lastProtectedByte = oldArea.length - 1;
        while (firstProtectedByte <= lastProtectedByte && oldArea[firstProtectedByte] == 0) {
            firstProtectedByte++;
        }
        while (lastProtectedByte >= firstProtectedByte && oldArea[lastProtectedByte] == 0) {
            lastProtectedByte--;
        }
        // Preserve non-padding bytes after the Terminator at their original absolute
        // addresses. Leading/trailing NULL padding remains available for NDEF growth.
        byte[] protectedTail = firstProtectedByte <= lastProtectedByte
                ? Arrays.copyOfRange(oldArea, firstProtectedByte, lastProtectedByte + 1)
                : new byte[0];
        long newCursorLimit = (long) previous.ndefTlvOffset + replacement.length
                + suffix.length + 1L;
        if (newCursorLimit > oldArea.length
                || (protectedTail.length > 0 && newCursorLimit > firstProtectedByte)) {
            wipe(oldMemory); wipe(targetMemory); wipe(oldArea); wipe(replacement);
            wipe(suffix); wipe(protectedTail); wipe(previous.memorySnapshot); wipe(previous.message);
            return new Type5WriteResult(false, "NDEF message exceeds Type 5 tag capacity",
                    0, 0, false);
        }
        byte[] newArea = new byte[oldArea.length];
        System.arraycopy(oldArea, 0, newArea, 0, previous.ndefTlvOffset);
        int newCursor = previous.ndefTlvOffset;
        System.arraycopy(replacement, 0, newArea, newCursor, replacement.length);
        newCursor += replacement.length;
        System.arraycopy(suffix, 0, newArea, newCursor, suffix.length);
        newCursor += suffix.length;
        newArea[newCursor++] = (byte) 0xFE;
        if (protectedTail.length > 0) {
            System.arraycopy(protectedTail, 0, newArea, firstProtectedByte, protectedTail.length);
        }
        System.arraycopy(newArea, 0, targetMemory, previous.capabilityContainer.length, newArea.length);
        wipe(suffix); wipe(protectedTail);

        int newLengthFieldSize = message.length < 0xFF ? 1 : 3;
        int absoluteLengthOffset = previous.capabilityContainer.length + previous.ndefTlvOffset + 1;
        byte[] inProgressMemory = targetMemory.clone();
        Arrays.fill(inProgressMemory, absoluteLengthOffset,
                absoluteLengthOffset + newLengthFieldSize, (byte) 0x00);

        NfcV technology = NfcV.get(tag);
        if (technology == null) {
            wipe(oldMemory); wipe(targetMemory); wipe(oldArea); wipe(replacement);
            wipe(newArea); wipe(inProgressMemory);
            return new Type5WriteResult(false, "NFC-V unavailable", 0, 0, false);
        }
        boolean connected = false;
        int blockSize = -1;
        boolean extended = previous.capabilityContainer.extendedAddressing;
        List<Integer> affectedBlocks = new ArrayList<>();
        int blocksWritten = 0;
        try {
            technology.setTimeout(5000);
            technology.connect();
            connected = true;
            SystemInformation liveInfo = parseSystemInformation(
                    technology.transceive(buildGetSystemInformationCommand()));
            if (liveInfo == null || !constantTimeEquals(liveInfo.uid, expectedUid)) {
                return new Type5WriteResult(false, "NFC-V UID verification failed before writing", 0, 0, false);
            }
            blockSize = liveInfo.blockSize == null ? -1 : liveInfo.blockSize;
            if (blockSize < 1 || blockSize > 32) {
                return new Type5WriteResult(false, "Type 5 block geometry is unavailable", 0, 0, false);
            }
            int totalBlocks = oldMemory.length / blockSize;
            if (oldMemory.length % blockSize != 0) totalBlocks++;
            List<Integer> lengthBlocks = new ArrayList<>();
            List<Integer> otherBlocks = new ArrayList<>();
            for (int block = 0; block < totalBlocks; block++) {
                int start = block * blockSize;
                int end = Math.min(start + blockSize, oldMemory.length);
                boolean changed = !rangeEquals(oldMemory, targetMemory, start, end);
                if (!changed) continue;
                boolean hasLengthByte = false;
                for (int pos = absoluteLengthOffset; pos < absoluteLengthOffset + newLengthFieldSize; pos++) {
                    if (pos >= start && pos < end) { hasLengthByte = true; break; }
                }
                if (hasLengthByte) lengthBlocks.add(block); else otherBlocks.add(block);
            }
            // First expose an empty NDEF length, then update data blocks, then commit the real length.
            for (int block : lengthBlocks) {
                int start = block * blockSize;
                byte[] blockData = Arrays.copyOfRange(inProgressMemory, start,
                        Math.min(start + blockSize, inProgressMemory.length));
                affectedBlocks.add(block); // Include the failing block: a lost response may follow a completed write.
                if (blockData.length != blockSize || !writeType5Block(technology, block, blockData, extended)) {
                    boolean restored = rollbackType5Memory(technology, affectedBlocks, oldMemory, blockSize,
                            extended, previous.capabilityContainer.supportsMultipleRead);
                    return new Type5WriteResult(false, "Type 5 NDEF length pre-commit failed"
                            + (restored ? "; previous NDEF data restored" : "; recovery may be required"),
                            0, blocksWritten, restored);
                }
                blocksWritten++;
            }
            for (int block : otherBlocks) {
                int start = block * blockSize;
                byte[] blockData = Arrays.copyOfRange(targetMemory, start, start + blockSize);
                affectedBlocks.add(block); // Include the failing block: the RF response may be lost after a write.
                if (!writeType5Block(technology, block, blockData, extended)) {
                    boolean restored = rollbackType5Memory(technology, affectedBlocks, oldMemory, blockSize,
                            extended, previous.capabilityContainer.supportsMultipleRead);
                    return new Type5WriteResult(false, "Type 5 NDEF data write failed at block " + block
                            + (restored ? "; previous NDEF data restored" : "; recovery may be required"),
                            0, blocksWritten, restored);
                }
                blocksWritten++;
            }
            for (int block : lengthBlocks) {
                int start = block * blockSize;
                byte[] blockData = Arrays.copyOfRange(targetMemory, start, start + blockSize);
                if (!affectedBlocks.contains(block)) affectedBlocks.add(block);
                if (!writeType5Block(technology, block, blockData, extended)) {
                    boolean restored = rollbackType5Memory(technology, affectedBlocks, oldMemory, blockSize,
                            extended, previous.capabilityContainer.supportsMultipleRead);
                    return new Type5WriteResult(false, "Type 5 NDEF length commit failed at block " + block
                            + (restored ? "; previous NDEF data restored" : "; recovery may be required"),
                            0, blocksWritten, restored);
                }
                blocksWritten++;
            }
        } catch (IOException | RuntimeException failure) {
            boolean restored = false;
            if (connected && blockSize > 0 && !affectedBlocks.isEmpty()) {
                restored = rollbackType5Memory(technology, affectedBlocks, oldMemory, blockSize,
                    extended, previous.capabilityContainer.supportsMultipleRead);
            }
            return new Type5WriteResult(false, failure.getClass().getSimpleName()
                    + (restored ? "; previous NDEF data restored" : ""), 0, blocksWritten, restored);
        } finally {
            if (connected) try { technology.close(); } catch (IOException ignored) { }
            wipe(oldMemory); wipe(targetMemory); wipe(oldArea); wipe(replacement);
            wipe(newArea); wipe(inProgressMemory);
        }

        Type5NdefResult verified = readType5Ndef(tag, expectedUid);
        boolean matches = verified != null && verified.isSuccess()
                && Arrays.equals(message, verified.message);
        if (!matches) {
            if (verified != null) { wipe(verified.memorySnapshot); wipe(verified.message); }
            boolean restored = rollbackType5OnNewConnection(tag, expectedUid, affectedBlocks,
                    blockSize, extended, previous.capabilityContainer.supportsMultipleRead,
                    oldMemoryForRollback(previous));
            wipe(previous.memorySnapshot); wipe(previous.message);
            return new Type5WriteResult(false, "Type 5 NDEF read-back verification failed"
                    + (restored ? "; previous NDEF data restored" : "; recovery may be required"),
                    message.length, blocksWritten, restored);
        }
        wipe(verified.memorySnapshot); wipe(verified.message);
        wipe(previous.memorySnapshot); wipe(previous.message);
        return new Type5WriteResult(true, null, message.length, blocksWritten, false);
    }

    static Type5CapabilityContainer parseType5CapabilityContainer(byte[] bytes) {
        if (bytes == null || bytes.length < 4) return null;
        int magic = bytes[0] & 0xFF;
        int length = magic == 0xE1 ? 4 : magic == 0xE2 ? 8 : 0;
        if (length == 0 || bytes.length < length) return null;
        int version = bytes[1] & 0xFF;
        if ((version & 0xF0) != 0x40) return null; // NFC Forum Type 5 mapping major version 1.x.
        int readAccess = (version >>> 2) & 0x03;
        int writeAccess = version & 0x03;
        int additional = bytes[3] & 0xFF;
        int mlen;
        if (length == 4) {
            mlen = bytes[2] & 0xFF;
        } else {
            if (bytes[2] != 0 || bytes[4] != 0 || bytes[5] != 0) return null;
            mlen = ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
        }
        long areaBytes = (long) mlen * 8L;
        if (mlen < 1 || areaBytes > Integer.MAX_VALUE
                || readAccess == 1 || readAccess == 3 || writeAccess == 1) return null;
        return new Type5CapabilityContainer(Arrays.copyOf(bytes, length), length,
                version & 0xF0, readAccess, writeAccess, additional, mlen,
                (int) areaBytes, magic == 0xE2);
    }

    private static Type5TlvInfo parseType5TlvArea(byte[] area) {
        if (area == null) return null;
        int cursor = 0;
        int lastValidTlvEnd = 0;
        Type5TlvInfo found = null;
        while (cursor < area.length) {
            int typeOffset = cursor;
            int type = area[cursor++] & 0xFF;
            if (type == 0x00) continue; // NULL TLV
            if (type == 0xFE) break;    // Terminator TLV
            if (cursor >= area.length) return null;
            int lengthFirst = area[cursor++] & 0xFF;
            int lengthFieldSize = 1;
            int valueLength = lengthFirst;
            if (lengthFirst == 0xFF) {
                if (cursor + 1 >= area.length) return null;
                valueLength = ((area[cursor] & 0xFF) << 8) | (area[cursor + 1] & 0xFF);
                cursor += 2;
                lengthFieldSize = 3;
            }
            if (valueLength < 0 || valueLength > area.length - cursor) return null;
            if (type == 0x03) {
                if (found != null) return null;
                found = new Type5TlvInfo(Arrays.copyOfRange(area, cursor, cursor + valueLength),
                        typeOffset, lengthFieldSize, true);
            }
            cursor += valueLength;
            lastValidTlvEnd = cursor;
        }
        if (found != null) return found;
        // A valid CC with only NULL/terminator bytes is an initialized-but-empty tag. A
        // tag may also contain Lock Control, Memory Control or proprietary TLVs before NDEF;
        // append NDEF after those complete TLVs and before the terminator/padding.
        return new Type5TlvInfo(new byte[0], lastValidTlvEnd, 0, false);
    }

    private static byte[] buildType5NdefTlv(byte[] message) {
        int lengthBytes = message.length < 0xFF ? 1 : 3;
        byte[] tlv = new byte[1 + lengthBytes + message.length];
        tlv[0] = 0x03;
        if (lengthBytes == 1) {
            tlv[1] = (byte) message.length;
        } else {
            tlv[1] = (byte) 0xFF;
            tlv[2] = (byte) (message.length >>> 8);
            tlv[3] = (byte) message.length;
        }
        System.arraycopy(message, 0, tlv, 1 + lengthBytes, message.length);
        return tlv;
    }

    private static byte[] readType5Memory(NfcV technology, int blocks, int blockSize,
                                          boolean extendedAddressing,
                                          boolean supportsMultipleRead) throws IOException {
        if (blocks < 1 || blocks > 0x10000 || blockSize < 1 || blockSize > 32) return null;
        ByteArrayOutputStream output = new ByteArrayOutputStream(blocks * blockSize);
        int maxPerFrame = maxBlocksPerFrame(blockSize);
        boolean tryMultipleRead = supportsMultipleRead;
        int first = 0;
        while (first < blocks) {
            int count = Math.min(maxPerFrame, blocks - first);
            byte[] response = null;
            if (tryMultipleRead && count > 1) {
                try {
                    response = technology.transceive(buildType5ReadMultipleCommand(
                            first, count, extendedAddressing));
                } catch (IOException | RuntimeException ignored) { }
                if (!isValidType5MultipleReadResponse(response, count, blockSize)) {
                    response = null;
                    // A tag that advertises no usable Read Multiple Blocks operation is
                    // downgraded once; do not repeat a full RF timeout for every chunk.
                    tryMultipleRead = false;
                }
            }
            if (response != null) {
                output.write(response, 1, count * blockSize);
                first += count;
                continue;
            }
            for (int block = first; block < first + count; block++) {
                Block single = readType5Block(technology, block, extendedAddressing, blockSize);
                if (!single.isReadable()) return null;
                output.write(single.data, 0, single.data.length);
            }
            first += count;
        }
        return output.toByteArray();
    }

    private static byte[] buildType5ReadMultipleCommand(int firstBlock, int blockCount,
                                                         boolean extended) {
        if (firstBlock < 0 || blockCount < 1 || blockCount > 32
                || (long) firstBlock + blockCount > 0x10000L
                || (!extended && firstBlock + blockCount > 0x100)) {
            throw new IllegalArgumentException("invalid Type 5 read range");
        }
        if (extended) {
            return new byte[] {0x02, (byte) COMMAND_EXTENDED_READ_MULTIPLE_BLOCKS,
                    (byte) firstBlock, (byte) (firstBlock >>> 8),
                    (byte) (blockCount - 1), (byte) ((blockCount - 1) >>> 8)};
        }
        return new byte[] {0x02, (byte) COMMAND_READ_MULTIPLE_BLOCKS,
                (byte) firstBlock, (byte) (blockCount - 1)};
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

    /** Reads exactly one ISO 15693 user block after checking the physical UID and geometry. */
    static Block readRawBlock(Tag tag, byte[] expectedUid, int blockNumber) {
        if (tag == null || expectedUid == null || expectedUid.length != 8 || blockNumber < 0) {
            return new Block(blockNumber, null, -1);
        }
        NfcV technology = NfcV.get(tag);
        if (technology == null) return new Block(blockNumber, null, -1);
        boolean connected = false;
        try {
            technology.connect(); connected = true;
            SystemInformation info = parseSystemInformation(
                    technology.transceive(buildGetSystemInformationCommand()));
            if (info == null || !constantTimeEquals(info.uid, expectedUid)
                    || info.blockCount == null || info.blockSize == null
                    || blockNumber >= info.blockCount) return new Block(blockNumber, null, -1);
            boolean extended = info.blockCount > 0x100 || blockNumber > 0xFF;
            return readType5Block(technology, blockNumber, extended, info.blockSize);
        } catch (IOException | RuntimeException failure) {
            return new Block(blockNumber, null, -1);
        } finally {
            if (connected) try { technology.close(); } catch (IOException ignored) { }
        }
    }

    /**
     * Writes one ISO 15693 block, verifies it by reading back, and attempts a verified
     * restoration of the original block on a mismatch. Lock status is checked when the
     * standard single-byte block-status command can represent the address.
     */
    static RawWriteResult writeRawBlock(Tag tag, byte[] expectedUid, int blockNumber, byte[] data) {
        if (tag == null || expectedUid == null || expectedUid.length != 8 || blockNumber < 0
                || data == null || data.length < 1 || data.length > 32) {
            return new RawWriteResult(false, "invalid ISO 15693 write parameters", false);
        }
        NfcV technology = NfcV.get(tag);
        if (technology == null) return new RawWriteResult(false, "NFC-V unavailable", false);
        boolean connected = false;
        byte[] oldData = null;
        byte[] verifyData = null;
        try {
            technology.connect(); connected = true;
            SystemInformation info = parseSystemInformation(
                    technology.transceive(buildGetSystemInformationCommand()));
            if (info == null || !constantTimeEquals(info.uid, expectedUid)) {
                return new RawWriteResult(false, "ISO 15693 UID verification failed", false);
            }
            if (info.blockCount == null || info.blockSize == null || blockNumber >= info.blockCount) {
                return new RawWriteResult(false, "ISO 15693 block is outside reported memory geometry", false);
            }
            // NFC Forum Type 5 uses block 0 for the Capability Container; never expose it
            // through the generic data writer. ICODE SLIX2 has an 80 x 4-byte layout with
            // block 79 reserved for its irreversible 16-bit counter feature.
            if (blockNumber == 0) {
                Block first = readType5Block(technology, 0, false, info.blockSize);
                if (!first.isReadable()) {
                    wipe(first.data);
                    return new RawWriteResult(false,
                            "cannot verify whether ISO 15693 block 0 is a Type 5 Capability Container", false);
                }
                boolean hasType5Cc = first.data.length >= 1
                        && ((first.data[0] & 0xFF) == 0xE1 || (first.data[0] & 0xFF) == 0xE2);
                wipe(first.data);
                if (hasType5Cc) {
                    return new RawWriteResult(false, "Type 5 Capability Container block 0 is reserved", false);
                }
            }
            if (info.blockCount == 80 && info.blockSize == 4 && blockNumber == 79) {
                return new RawWriteResult(false, "reserved ICODE SLIX2 counter block 79 is not user data", false);
            }
            if (data.length != info.blockSize) {
                return new RawWriteResult(false, "payload length must equal the tag's block size", false);
            }
            boolean extended = info.blockCount > 0x100 || blockNumber > 0xFF;
            if (!extended) {
                try {
                    Boolean[] status = parseMultipleBlockSecurityStatusResponse(
                            technology.transceive(buildGetMultipleBlockSecurityStatusCommand(blockNumber, 1)), 1);
                    if (status != null && Boolean.TRUE.equals(status[0])) {
                        return new RawWriteResult(false, "ISO 15693 block is permanently locked", false);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Some compliant chips do not implement block-security status retrieval.
                }
            }
            Block before = readType5Block(technology, blockNumber, extended, info.blockSize);
            if (!before.isReadable()) return new RawWriteResult(false, "original ISO 15693 block could not be read", false);
            try {
                oldData = before.data.clone();
            } finally {
                wipe(before.data);
            }
            boolean writeAccepted = writeType5Block(technology, blockNumber, data, extended);
            // Some RF transports can lose the response after the chip has committed the
            // block. Read back regardless of ACK status before deciding whether rollback is needed.
            try {
                Block after = readType5Block(technology, blockNumber, extended, info.blockSize);
                verifyData = after.data;
            } catch (IOException | RuntimeException readBackFailure) {
                verifyData = null;
            }
            if (verifyData != null && MessageDigest.isEqual(verifyData, data)) {
                return new RawWriteResult(true, null, false);
            }
            boolean alreadyOriginal = verifyData != null && MessageDigest.isEqual(verifyData, oldData);
            boolean restored = alreadyOriginal;
            if (!restored) {
                restored = writeType5Block(technology, blockNumber, oldData, extended);
                if (restored) {
                    try {
                        Block rollback = readType5Block(technology, blockNumber, extended, info.blockSize);
                        byte[] restoredData = rollback.data;
                        restored = restoredData != null && MessageDigest.isEqual(restoredData, oldData);
                        wipe(restoredData);
                    } catch (IOException | RuntimeException readBackFailure) {
                        restored = false;
                    }
                }
            }
            String reason = writeAccepted ? "write verification failed" : "write response was rejected or lost";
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

    private static boolean isValidType5MultipleReadResponse(byte[] response, int count, int blockSize) {
        return response != null && response.length == 1 + count * blockSize
                && (response[0] & 0x01) == 0;
    }

    static Block readType5Block(NfcV technology, int block, boolean extended,
                                        int expectedBlockSize) throws IOException {
        byte[] command;
        if (extended) {
            if (block < 0 || block > 0xFFFF) return new Block(block, null, -1);
            command = new byte[] {0x02, (byte) COMMAND_EXTENDED_READ_SINGLE_BLOCK,
                    (byte) block, (byte) (block >>> 8)};
        } else {
            if (block < 0 || block > 0xFF) return new Block(block, null, -1);
            command = buildReadSingleBlockCommand(block);
        }
        byte[] response = technology.transceive(command);
        try {
            if (response == null || expectedBlockSize < 1 || response.length != expectedBlockSize + 1
                    || (response[0] & 0x01) != 0) {
                int error = response != null && response.length > 1 ? response[1] & 0xFF : -1;
                return new Block(block, null, error);
            }
            return new Block(block, Arrays.copyOfRange(response, 1, response.length), -1);
        } finally {
            wipe(response);
        }
    }

    static boolean writeType5Block(NfcV technology, int block, byte[] data,
                                           boolean extended) {
        if (technology == null || data == null || data.length < 1 || data.length > 32) return false;
        byte[] command;
        if (extended) {
            if (block < 0 || block > 0xFFFF) return false;
            command = new byte[4 + data.length];
            command[0] = 0x02;
            command[1] = (byte) COMMAND_EXTENDED_WRITE_SINGLE_BLOCK;
            command[2] = (byte) block;
            command[3] = (byte) (block >>> 8);
            System.arraycopy(data, 0, command, 4, data.length);
        } else {
            if (block < 0 || block > 0xFF) return false;
            command = new byte[3 + data.length];
            command[0] = 0x02;
            command[1] = (byte) COMMAND_WRITE_SINGLE_BLOCK;
            command[2] = (byte) block;
            System.arraycopy(data, 0, command, 3, data.length);
        }
        byte[] response = null;
        try {
            response = technology.transceive(command);
            return response != null && response.length == 1 && (response[0] & 0x01) == 0;
        } catch (IOException | RuntimeException failure) {
            return false;
        } finally {
            wipe(command);
            wipe(response);
        }
    }

    private static boolean rollbackType5Memory(NfcV technology, List<Integer> blocks,
                                                byte[] oldMemory, int blockSize,
                                                boolean extended, boolean supportsMultipleRead) {
        if (technology == null || blocks == null || oldMemory == null
                || blockSize < 1 || blockSize > 32) return false;
        boolean restored = true;
        for (int block : blocks) {
            int start = block * blockSize;
            if (start < 0 || start + blockSize > oldMemory.length) { restored = false; continue; }
            byte[] data = Arrays.copyOfRange(oldMemory, start, start + blockSize);
            if (!writeType5Block(technology, block, data, extended)) restored = false;
        }
        if (!restored) return false;
        try {
            byte[] verified = readType5Memory(technology, (oldMemory.length + blockSize - 1) / blockSize,
                    blockSize, extended, supportsMultipleRead);
            boolean matches = verified != null && verified.length >= oldMemory.length
                    && rangeEquals(oldMemory, verified, 0, oldMemory.length);
            wipe(verified);
            return matches;
        } catch (IOException | RuntimeException failure) {
            return false;
        }
    }

    private static byte[] oldMemoryForRollback(Type5NdefResult previous) {
        return previous == null || previous.memorySnapshot == null
                ? null : previous.memorySnapshot;
    }

    private static boolean rollbackType5OnNewConnection(Tag tag, byte[] uid, List<Integer> blocks,
                                                          int blockSize, boolean extended,
                                                          boolean supportsMultipleRead,
                                                          byte[] previousMemory) {
        NfcV technology = NfcV.get(tag);
        if (technology == null) return false;
        boolean connected = false;
        try {
            technology.setTimeout(5000);
            technology.connect();
            connected = true;
            SystemInformation info = parseSystemInformation(
                    technology.transceive(buildGetSystemInformationCommand()));
            if (info == null || !constantTimeEquals(info.uid, uid)) return false;
            return rollbackType5Memory(technology, blocks, previousMemory,
                    blockSize, extended, supportsMultipleRead);
        } catch (IOException | RuntimeException failure) {
            return false;
        } finally {
            if (connected) try { technology.close(); } catch (IOException ignored) { }
        }
    }

    private static boolean rangeEquals(byte[] left, byte[] right, int start, int end) {
        if (left == null || right == null || start < 0 || end < start
                || end > left.length || end > right.length) return false;
        for (int i = start; i < end; i++) if (left[i] != right[i]) return false;
        return true;
    }

    private static void wipe(byte[] value) {
        if (value != null) Arrays.fill(value, (byte) 0);
    }

}
