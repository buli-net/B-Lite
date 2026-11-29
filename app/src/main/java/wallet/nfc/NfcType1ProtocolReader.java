package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.NfcA;
import android.nfc.tech.Ndef;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Read-only NFC Forum Type 1 / Topaz static-memory RALL reader. */
final class NfcType1ProtocolReader {
    private static final int COMMAND_RALL = 0x00;
    static final int BLOCK_SIZE = 8;
    static final int BLOCK_COUNT = 15;
    static final int RESPONSE_LENGTH = 2 + BLOCK_SIZE * BLOCK_COUNT;

    static final class Block {
        final int number;
        final byte[] data;

        Block(int number, byte[] data) {
            this.number = number;
            this.data = data == null ? null : data.clone();
        }
    }

    static final class ReadResult {
        final int hr0;
        final int hr1;
        final List<Block> blocks;
        final String error;

        ReadResult(int hr0, int hr1, List<Block> blocks, String error) {
            this.hr0 = hr0;
            this.hr1 = hr1;
            this.blocks = blocks == null ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(blocks));
            this.error = error;
        }

        boolean isSuccess() { return error == null && blocks.size() == BLOCK_COUNT; }
    }

    private NfcType1ProtocolReader() { }

    static byte[] buildReadAllCommand() {
        // Type 1 Tag RALL reads Header ROM and static memory blocks 0x0 through 0xE.
        return new byte[] {(byte) COMMAND_RALL};
    }

    static ReadResult readAll(Tag tag) {
        if (tag == null) return new ReadResult(-1, -1, null, "tag unavailable");
        Ndef ndef = Ndef.get(tag);
        if (ndef == null || !Ndef.NFC_FORUM_TYPE_1.equals(ndef.getType())) {
            return new ReadResult(-1, -1, null, "tag is not identified as NFC Forum Type 1");
        }
        NfcA technology = NfcA.get(tag);
        if (technology == null) return new ReadResult(-1, -1, null, "NFC-A unavailable");
        boolean connected = false;
        try {
            technology.setTimeout(5000);
            technology.connect();
            connected = true;
            return parseReadAllResponse(technology.transceive(buildReadAllCommand()));
        } catch (IOException | RuntimeException failure) {
            return new ReadResult(-1, -1, null, failure.getClass().getSimpleName());
        } finally {
            if (connected) {
                try { technology.close(); } catch (IOException ignored) { }
            }
        }
    }

    static ReadResult parseReadAllResponse(byte[] response) {
        if (response == null || response.length != RESPONSE_LENGTH) {
            return new ReadResult(-1, -1, null, "invalid Type 1 RALL response length");
        }
        int hr0 = response[0] & 0xFF;
        int hr1 = response[1] & 0xFF;
        // NFC Forum Type 1 NDEF-capable tags identify themselves with HR0's high nibble 1.
        if ((hr0 & 0xF0) != 0x10) {
            return new ReadResult(hr0, hr1, null, "Type 1 Header ROM does not indicate NDEF support");
        }
        List<Block> blocks = new ArrayList<>(BLOCK_COUNT);
        int offset = 2;
        for (int block = 0; block < BLOCK_COUNT; block++) {
            byte[] data = new byte[BLOCK_SIZE];
            System.arraycopy(response, offset, data, 0, BLOCK_SIZE);
            blocks.add(new Block(block, data));
            offset += BLOCK_SIZE;
        }
        return new ReadResult(hr0, hr1, blocks, null);
    }
}
