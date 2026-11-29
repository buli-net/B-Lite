package wallet.nfc;

import android.nfc.Tag;
import android.nfc.tech.NfcF;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Read-only FeliCa discovery: wildcard Polling and Request System Code. */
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

    private NfcFProtocolReader() { }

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
        if (reportedLength < 13 || reportedLength > response.length) {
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
                || response.length < reportedLength) {
            return new ReadResult(null, status1, status2, "FeliCa block count or payload length mismatch");
        }
        List<byte[]> blocks = new ArrayList<>();
        for (int i = 0; i < returnedCount; i++) {
            blocks.add(java.util.Arrays.copyOfRange(response, 13 + i * 16, 29 + i * 16));
        }
        return new ReadResult(blocks, status1, status2, null);
    }

    private static boolean constantTimeEquals(byte[] left, byte[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        int diff = 0;
        for (int i = 0; i < left.length; i++) diff |= left[i] ^ right[i];
        return diff == 0;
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
        if (reportedLength < 18 || reportedLength > response.length) return null;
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
        if (reportedLength > response.length || reportedLength < 11) return Collections.emptyList();
        for (int i = 0; i < 8; i++) {
            if (response[2 + i] != expectedIdm[i]) return Collections.emptyList();
        }
        int count = response[10] & 0xFF;
        if (count > 32 || reportedLength < 11 + count * 2) return Collections.emptyList();
        List<byte[]> codes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            codes.add(new byte[] {response[11 + i * 2], response[12 + i * 2]});
        }
        return codes;
    }
}
