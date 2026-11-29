package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.NfcV;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Read-only ISO/IEC 15693 discovery and bounded block reader. */
final class NfcVProtocolReader {
    private static final int FLAG_HIGH_DATA_RATE = 0x02;
    private static final int COMMAND_GET_SYSTEM_INFORMATION = 0x2B;
    private static final int COMMAND_READ_SINGLE_BLOCK = 0x20;
    static final int MAX_PREVIEW_BLOCKS = 32;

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

        Block(int number, byte[] data, int errorCode) {
            this.number = number;
            this.data = data == null ? null : data.clone();
            this.errorCode = errorCode;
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
            for (int block = 0; block < count; block++) {
                byte[] response;
                try {
                    response = technology.transceive(buildReadSingleBlockCommand(block));
                } catch (IOException | RuntimeException failure) {
                    blocks.add(new Block(block, null, -1));
                    // A transport failure commonly means the tag left the field. Do not
                    // spend up to 32 additional NFC timeouts on a tag that is no longer present.
                    break;
                }
                Block parsed = parseReadSingleBlockResponse(block, response, info.blockSize);
                blocks.add(parsed);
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
}
