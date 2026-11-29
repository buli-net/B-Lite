package wallet.nfc;

import android.content.Context;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;

import wallet.main.R;
import wallet.ui.LocalizedErrors;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * NFC Forum Type 4 Tag NDEF driver over ISO-DEP / ISO 7816-4.
 *
 * This driver only accesses the standardized NDEF application, Capability Container and NDEF
 * file. It never selects payment applications, proprietary files, or performs authentication.
 * Writes are allowed only when the CC explicitly advertises free write access (0x00).
 */
final class NfcType4TagDriver {
    private static final byte[] NDEF_AID = hex("D2760000850101");
    private static final int MAX_CC_LENGTH = 256;
    private static final int MAX_NDEF_FILE_SIZE = 0x7FFF;
    private static final int MAX_CHUNK = 240;

    private NfcType4TagDriver() { }

    static final class Inspection {
        boolean ndefApplicationFound;
        boolean ntag424Dna;
        String ntagVersion = "";
        int mappingVersion;
        int mle;
        int mlc;
        int ndefFileId;
        int ndefFileSize;
        int nlenSize;
        int readAccess = 0xFF;
        int writeAccess = 0xFF;
        int ccLength;
        int errorResourceId;
        Object[] errorArguments = new Object[0];

        void setError(int resourceId, Object... arguments) {
            errorResourceId = resourceId;
            errorArguments = arguments == null ? new Object[0] : arguments.clone();
        }

        String localizedError(Context context) {
            if (context == null || errorResourceId == 0) return "";
            try {
                return errorArguments.length == 0 ? context.getString(errorResourceId)
                        : context.getString(errorResourceId, errorArguments);
            } catch (RuntimeException ignored) {
                return context.getString(R.string.nfc_type4_error_io);
            }
        }

        boolean canRead() { return ndefApplicationFound && readAccess == 0x00 && mle > 0; }
        boolean canWrite() { return ndefApplicationFound && writeAccess == 0x00 && mlc > 0; }
        int capacity() { return Math.max(0, ndefFileSize - nlenSize); }
        String fileIdHex() { return String.format(java.util.Locale.ROOT, "%04X", ndefFileId); }
    }

    static final class ReadResult {
        final Inspection inspection;
        final byte[] message;
        ReadResult(Inspection inspection, byte[] message) {
            this.inspection = inspection;
            this.message = message;
        }
    }

    static final class OperationResult {
        final boolean success;
        final int reasonResource;
        final Object[] reasonArguments;
        OperationResult(boolean success, int reasonResource, Object... reasonArguments) {
            this.success = success;
            this.reasonResource = reasonResource;
            this.reasonArguments = reasonArguments == null ? new Object[0] : reasonArguments.clone();
        }
        String localizedReason(Context context) {
            if (context == null || reasonResource == 0) return "";
            Object[] args = reasonArguments.clone();
            try {
                return args.length == 0 ? context.getString(reasonResource)
                        : context.getString(reasonResource, args);
            } catch (RuntimeException ignored) {
                return context.getString(reasonResource);
            }
        }
    }

    private static final class Type4DriverException extends IOException
            implements LocalizedErrors.ResourceMessage {
        private final int resourceId;
        private final Object[] args;
        Type4DriverException(int resourceId, Object... args) {
            super((String) null);
            this.resourceId = resourceId;
            this.args = args == null ? new Object[0] : args.clone();
        }
        @Override public int resourceId() { return resourceId; }
        @Override public Object[] resourceArguments() { return args.clone(); }
    }

    private static OperationResult operationFailure(Exception error) {
        if (error instanceof Type4DriverException) {
            Type4DriverException typed = (Type4DriverException) error;
            return new OperationResult(false, typed.resourceId(), typed.resourceArguments());
        }
        return new OperationResult(false, R.string.nfc_type4_error_io);
    }

    static Inspection inspect(Tag tag) {
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) return null;
        boolean connected = false;
        try {
            isoDep.setTimeout(4000);
            isoDep.connect();
            connected = true;
            Inspection result = new Inspection();
            discoverNdefApplication(isoDep, result);
            if (result.ndefApplicationFound) {
                byte[] version = readNtag424Version(isoDep);
                if (version != null) {
                    result.ntag424Dna = true;
                    result.ntagVersion = String.format(java.util.Locale.ROOT,
                            "HW %02X.%02X / SW %02X.%02X", version[3] & 0xFF, version[4] & 0xFF,
                            version[10] & 0xFF, version[11] & 0xFF);
                    wipe(version);
                }
            }
            return result.ndefApplicationFound ? result : null;
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
        }
    }

    static ReadResult read(Tag tag) {
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) return null;
        boolean connected = false;
        Inspection inspection = new Inspection();
        byte[] nlenBytes = null;
        try {
            isoDep.setTimeout(4000);
            isoDep.connect();
            connected = true;
            discoverNdefApplication(isoDep, inspection);
            if (inspection.ndefApplicationFound) {
                byte[] version = readNtag424Version(isoDep);
                if (version != null) {
                    inspection.ntag424Dna = true;
                    inspection.ntagVersion = String.format(java.util.Locale.ROOT,
                            "HW %02X.%02X / SW %02X.%02X", version[3] & 0xFF, version[4] & 0xFF,
                            version[10] & 0xFF, version[11] & 0xFF);
                    wipe(version);
                }
            }
            if (!inspection.ndefApplicationFound || !inspection.canRead()) {
                return new ReadResult(inspection, null);
            }
            if (!selectFile(isoDep, inspection.ndefFileId)) {
                inspection.setError(R.string.nfc_type4_error_file_select);
                return new ReadResult(inspection, null);
            }
            nlenBytes = readExact(isoDep, 0, inspection.nlenSize, inspection.mle);
            long length = readUnsigned(nlenBytes);
            if (length < 0 || length > inspection.capacity()) {
                inspection.setError(R.string.nfc_type4_error_capacity_verify);
                return new ReadResult(inspection, null);
            }
            byte[] payload = readExact(isoDep, inspection.nlenSize, (int) length, inspection.mle);
            return new ReadResult(inspection, payload);
        } catch (IOException | RuntimeException e) {
            storeSafeError(inspection, e);
            return new ReadResult(inspection, null);
        } finally {
            wipe(nlenBytes);
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
        }
    }

    static OperationResult write(Tag tag, byte[] ndefMessage) {
        if (ndefMessage == null) return new OperationResult(false, R.string.nfc_type4_error_no_data);
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) return new OperationResult(false, R.string.nfc_type4_error_iso_dep_unavailable);
        boolean connected = false;
        Inspection info = new Inspection();
        byte[] verify = null;
        try {
            isoDep.setTimeout(5000);
            isoDep.connect();
            connected = true;
            discoverNdefApplication(isoDep, info);
            if (!info.ndefApplicationFound) return new OperationResult(false, R.string.nfc_type4_error_app_not_found);
            if (!info.canWrite()) return new OperationResult(false, R.string.nfc_type4_error_write_restricted);
            if (!info.canRead()) return new OperationResult(false, R.string.nfc_type4_error_read_restricted);
            if (ndefMessage.length > info.capacity()) return new OperationResult(false, R.string.nfc_type4_error_capacity, info.capacity());
            if (!selectFile(isoDep, info.ndefFileId)) return new OperationResult(false, R.string.nfc_type4_error_file_select);
            updateExact(isoDep, 0, new byte[info.nlenSize], info.mlc);
            updateChunks(isoDep, info.nlenSize, ndefMessage, info.mlc);
            updateExact(isoDep, 0, unsignedBytes(ndefMessage.length, info.nlenSize), info.mlc);
            verify = readMessageOnConnection(isoDep, info);
            if (!Arrays.equals(ndefMessage, verify)) return new OperationResult(false, R.string.nfc_type4_error_write_verify);
            return new OperationResult(true, 0);
        } catch (IOException | RuntimeException e) {
            return operationFailure(e);
        } finally {
            wipe(verify);
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
        }
    }

    /**
     * Clears the current NDEF message by setting NLEN to zero, then overwrites the previous
     * payload bytes with zeroes when free write access is explicitly advertised. This is a
     * logical NDEF erase, not a guarantee of physical flash sanitization or chip factory reset.
     */
    static OperationResult erase(Tag tag) {
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) return new OperationResult(false, R.string.nfc_type4_error_iso_dep_unavailable);
        boolean connected = false;
        Inspection info = new Inspection();
        byte[] nlenBytes = null;
        byte[] zeros = null;
        try {
            isoDep.setTimeout(5000);
            isoDep.connect();
            connected = true;
            discoverNdefApplication(isoDep, info);
            if (!info.ndefApplicationFound) return new OperationResult(false, R.string.nfc_type4_error_app_not_found);
            if (!info.canWrite()) return new OperationResult(false, R.string.nfc_type4_error_write_restricted);
            if (!info.canRead()) return new OperationResult(false, R.string.nfc_type4_error_erase_read_restricted);
            if (!selectFile(isoDep, info.ndefFileId)) return new OperationResult(false, R.string.nfc_type4_error_file_select);
            nlenBytes = readExact(isoDep, 0, info.nlenSize, info.mle);
            long oldLength = readUnsigned(nlenBytes);
            if (oldLength > info.capacity()) return new OperationResult(false, R.string.nfc_type4_error_existing_length_invalid);
            updateExact(isoDep, 0, new byte[info.nlenSize], info.mlc);
            int remaining = (int) oldLength;
            int offset = info.nlenSize;
            while (remaining > 0) {
                int count = Math.min(remaining, writeChunkLimit(isoDep, info.mlc));
                zeros = new byte[count];
                updateExact(isoDep, offset, zeros, info.mlc);
                wipe(zeros);
                zeros = null;
                offset += count;
                remaining -= count;
            }
            byte[] check = readExact(isoDep, 0, info.nlenSize, info.mle);
            try {
                if (readUnsigned(check) != 0) return new OperationResult(false, R.string.nfc_type4_error_length_not_cleared);
            } finally { wipe(check); }
            if (oldLength > 0) {
                byte[] verifyZeros = readExact(isoDep, info.nlenSize, (int) oldLength, info.mle);
                try {
                    for (byte value : verifyZeros) if (value != 0) return new OperationResult(false, R.string.nfc_type4_error_old_data_not_cleared);
                } finally { wipe(verifyZeros); }
            }
            return new OperationResult(true, 0);
        } catch (IOException | RuntimeException e) {
            return operationFailure(e);
        } finally {
            wipe(nlenBytes);
            wipe(zeros);
            if (connected) try { isoDep.close(); } catch (IOException ignored) { }
        }
    }

    private static void discoverNdefApplication(IsoDep isoDep, Inspection out) throws IOException {
        byte[] select = selectByName(NDEF_AID);
        byte[] response = exchange(isoDep, select);
        wipe(select);
        if (!is9000(response)) { wipe(response); return; }
        wipe(response);
        if (!selectFile(isoDep, 0xE103)) return;
        byte[] prefix = readExact(isoDep, 0, 2, 256);
        int ccLength = ((prefix[0] & 0xFF) << 8) | (prefix[1] & 0xFF);
        wipe(prefix);
        if (ccLength < 7 || ccLength > MAX_CC_LENGTH) {
            out.setError(R.string.nfc_type4_error_cc_length_out_of_range);
            return;
        }
        byte[] cc = readExact(isoDep, 0, ccLength, 256);
        try {
            out.ccLength = ccLength;
            out.mappingVersion = cc[2] & 0xFF;
            int mappingMajor = (out.mappingVersion >>> 4) & 0x0F;
            if (mappingMajor < 1 || mappingMajor > 3) throw new Type4DriverException(R.string.nfc_type4_error_mapping_version);
            out.mle = ((cc[3] & 0xFF) << 8) | (cc[4] & 0xFF);
            out.mlc = ((cc[5] & 0xFF) << 8) | (cc[6] & 0xFF);
            int position = 7;
            while (position < ccLength) {
                int tag = cc[position++] & 0xFF;
                if (tag == 0x00) continue;
                if (tag == 0xFE) break;
                if (position >= ccLength) throw new Type4DriverException(R.string.nfc_type4_error_cc_truncated);
                int length = cc[position++] & 0xFF;
                if (length == 0xFF) {
                    if (position + 2 > ccLength) throw new Type4DriverException(R.string.nfc_type4_error_cc_extended_truncated);
                    length = ((cc[position] & 0xFF) << 8) | (cc[position + 1] & 0xFF);
                    position += 2;
                }
                if (length < 0 || position + length > ccLength) throw new Type4DriverException(R.string.nfc_type4_error_cc_length_invalid);
                if ((tag == 0x04 && length == 6) || (tag == 0x06 && length == 8)) {
                    int fileId = ((cc[position] & 0xFF) << 8) | (cc[position + 1] & 0xFF);
                    long fileSize = tag == 0x04
                            ? (((cc[position + 2] & 0xFF) << 8) | (cc[position + 3] & 0xFF))
                            : (((long) (cc[position + 2] & 0xFF) << 24)
                                | ((long) (cc[position + 3] & 0xFF) << 16)
                                | ((long) (cc[position + 4] & 0xFF) << 8)
                                | (long) (cc[position + 5] & 0xFF));
                    int readIndex = tag == 0x04 ? position + 4 : position + 6;
                    int writeIndex = readIndex + 1;
                    if (fileId != 0 && fileId != 0xFFFF && fileSize >= 2 && fileSize <= MAX_NDEF_FILE_SIZE) {
                        out.ndefFileId = fileId;
                        out.ndefFileSize = (int) fileSize;
                        out.nlenSize = tag == 0x04 ? 2 : 4;
                        out.readAccess = cc[readIndex] & 0xFF;
                        out.writeAccess = cc[writeIndex] & 0xFF;
                    }
                }
                position += length;
            }
            out.ndefApplicationFound = out.ndefFileId != 0 && out.nlenSize > 0;
            if (!out.ndefApplicationFound) {
                out.setError(R.string.nfc_type4_error_ndef_control_not_found);
            }
            if (out.mle <= 0 || out.mlc <= 0) {
                out.setError(R.string.nfc_type4_error_mle_mlc_invalid);
            }
        } finally { wipe(cc); }
    }

    private static byte[] readNtag424Version(IsoDep isoDep) {
        byte[] part1 = null, part2 = null, part3 = null;
        try {
            // Re-select the NDEF application DF before the manufacturer's public GET_VERSION command.
            byte[] selectApplication = selectByName(NDEF_AID);
            byte[] selected = exchange(isoDep, selectApplication);
            wipe(selectApplication);
            boolean appSelected = is9000(selected);
            wipe(selected);
            if (!appSelected) return null;
            byte[] first = exchange(isoDep, new byte[] {(byte) 0x90, 0x60, 0x00, 0x00, 0x00});
            if (!hasStatus(first, 0x91, 0xAF) || first.length != 9) {
                if (hasStatus(first, 0x91, 0xAF)) {
                    wipe(first);
                    for (int i = 0; i < 2; i++) {
                        byte[] drain = exchange(isoDep, new byte[] {(byte) 0x90, (byte) 0xAF, 0x00, 0x00, 0x00});
                        boolean done = hasStatus(drain, 0x91, 0x00);
                        wipe(drain);
                        if (done) break;
                    }
                } else wipe(first);
                return null;
            }
            part1 = body(first); wipe(first);
            byte[] second = exchange(isoDep, new byte[] {(byte) 0x90, (byte) 0xAF, 0x00, 0x00, 0x00});
            if (!hasStatus(second, 0x91, 0xAF) || second.length != 9) { wipe(second); return null; }
            part2 = body(second); wipe(second);
            byte[] third = exchange(isoDep, new byte[] {(byte) 0x90, (byte) 0xAF, 0x00, 0x00, 0x00});
            if (!hasStatus(third, 0x91, 0x00)) { wipe(third); return null; }
            part3 = body(third); wipe(third);
            // NXP NTAG424 DNA: NXP vendor 04h, NTAG HW type 04h, SW type 04h/subtype 02h.
            if ((part1[0] & 0xFF) != 0x04 || (part1[1] & 0xFF) != 0x04
                    || (part2[0] & 0xFF) != 0x04 || (part2[1] & 0xFF) != 0x04
                    || (part2[2] & 0xFF) != 0x02 || (part3.length < 13)) return null;
            byte[] combined = new byte[part1.length + part2.length + part3.length];
            System.arraycopy(part1, 0, combined, 0, part1.length);
            System.arraycopy(part2, 0, combined, part1.length, part2.length);
            System.arraycopy(part3, 0, combined, part1.length + part2.length, part3.length);
            return combined;
        } catch (IOException | RuntimeException ignored) {
            return null;
        } finally { wipe(part1); wipe(part2); wipe(part3); }
    }

    private static byte[] readMessageOnConnection(IsoDep isoDep, Inspection info) throws IOException {
        if (!selectFile(isoDep, info.ndefFileId)) throw new Type4DriverException(R.string.nfc_type4_error_file_select_verify);
        byte[] nlen = readExact(isoDep, 0, info.nlenSize, info.mle);
        try {
            long length = readUnsigned(nlen);
            if (length > info.capacity()) throw new Type4DriverException(R.string.nfc_type4_error_capacity_verify);
            return readExact(isoDep, info.nlenSize, (int) length, info.mle);
        } finally { wipe(nlen); }
    }

    private static boolean selectFile(IsoDep isoDep, int fileId) throws IOException {
        byte[] command = new byte[] {0x00, (byte) 0xA4, 0x00, 0x0C, 0x02,
                (byte) (fileId >>> 8), (byte) fileId};
        byte[] response = exchange(isoDep, command);
        boolean success = is9000(response);
        wipe(response);
        return success;
    }

    private static byte[] selectByName(byte[] aid) {
        byte[] command = new byte[6 + aid.length];
        command[0] = 0x00; command[1] = (byte) 0xA4; command[2] = 0x04;
        command[3] = 0x00; command[4] = (byte) aid.length;
        System.arraycopy(aid, 0, command, 5, aid.length);
        command[command.length - 1] = 0x00;
        return command;
    }

    private static byte[] readExact(IsoDep isoDep, int offset, int length, int mle) throws IOException {
        if (length < 0 || offset < 0 || (long) offset + length > 0x8000L) throw new Type4DriverException(R.string.nfc_type4_error_offset_range);
        ByteArrayOutputStream output = new ByteArrayOutputStream(length);
        int position = offset;
        int remaining = length;
        while (remaining > 0) {
            int chunk = Math.min(remaining, Math.min(MAX_CHUNK, Math.max(1, mle)));
            chunk = Math.min(chunk, Math.max(1, isoDep.getMaxTransceiveLength() - 2));
            byte[] command = new byte[] {0x00, (byte) 0xB0,
                    (byte) (position >>> 8), (byte) position, (byte) chunk};
            byte[] response = exchange(isoDep, command);
            wipe(command);
            if (!is9000(response)) {
                if (response.length >= 2 && (response[response.length - 2] & 0xFF) == 0x6C) {
                    int corrected = response[response.length - 1] & 0xFF;
                    wipe(response);
                    if (corrected == 0) corrected = 256;
                    chunk = Math.min(remaining, Math.min(corrected, MAX_CHUNK));
                    command = new byte[] {0x00, (byte) 0xB0,
                            (byte) (position >>> 8), (byte) position, (byte) chunk};
                    response = exchange(isoDep, command);
                    wipe(command);
                }
                if (!is9000(response)) {
                    String responseStatus = status(response);
                    wipe(response);
                    throw new Type4DriverException(R.string.nfc_type4_error_read_binary_status, responseStatus);
                }
            }
            int dataLength = response.length - 2;
            if (dataLength <= 0 || dataLength > remaining) {
                wipe(response);
                throw new Type4DriverException(R.string.nfc_type4_error_read_length);
            }
            output.write(response, 0, dataLength);
            position += dataLength;
            remaining -= dataLength;
            wipe(response);
        }
        return output.toByteArray();
    }

    private static void updateChunks(IsoDep isoDep, int offset, byte[] data, int mlc) throws IOException {
        int position = offset;
        int sourceOffset = 0;
        while (sourceOffset < data.length) {
            int count = Math.min(data.length - sourceOffset, writeChunkLimit(isoDep, mlc));
            byte[] chunk = Arrays.copyOfRange(data, sourceOffset, sourceOffset + count);
            try { updateExact(isoDep, position, chunk, mlc); }
            finally { wipe(chunk); }
            position += count;
            sourceOffset += count;
        }
    }

    private static int writeChunkLimit(IsoDep isoDep, int mlc) throws IOException {
        int limit = Math.min(MAX_CHUNK, Math.min(255, mlc));
        limit = Math.min(limit, isoDep.getMaxTransceiveLength() - 6);
        if (limit <= 0) throw new Type4DriverException(R.string.nfc_type4_error_update_transceive);
        return limit;
    }

    private static void updateExact(IsoDep isoDep, int offset, byte[] data, int mlc) throws IOException {
        if (offset < 0 || offset + data.length > 0x8000 || data.length > writeChunkLimit(isoDep, mlc)) {
            throw new Type4DriverException(R.string.nfc_type4_error_update_range);
        }
        byte[] command = new byte[5 + data.length];
        command[0] = 0x00; command[1] = (byte) 0xD6;
        command[2] = (byte) (offset >>> 8); command[3] = (byte) offset;
        command[4] = (byte) data.length;
        System.arraycopy(data, 0, command, 5, data.length);
        byte[] response = exchange(isoDep, command);
        wipe(command);
        if (!is9000(response)) {
            String responseStatus = status(response);
            wipe(response);
            throw new Type4DriverException(R.string.nfc_type4_error_update_status, responseStatus);
        }
        wipe(response);
    }

    private static byte[] exchange(IsoDep isoDep, byte[] command) throws IOException {
        byte[] response = isoDep.transceive(command);
        if (response == null || response.length < 2) throw new Type4DriverException(R.string.nfc_type4_error_apdu_short);
        return response;
    }

    private static boolean is9000(byte[] response) { return hasStatus(response, 0x90, 0x00); }
    private static boolean hasStatus(byte[] response, int sw1, int sw2) {
        return response != null && response.length >= 2
                && (response[response.length - 2] & 0xFF) == sw1
                && (response[response.length - 1] & 0xFF) == sw2;
    }
    private static String status(byte[] response) {
        if (response == null || response.length < 2) return "????";
        return String.format(java.util.Locale.ROOT, "%02X%02X",
                response[response.length - 2] & 0xFF, response[response.length - 1] & 0xFF);
    }
    private static byte[] body(byte[] response) { return Arrays.copyOf(response, response.length - 2); }
    private static long readUnsigned(byte[] bytes) {
        long value = 0;
        for (byte b : bytes) value = (value << 8) | (b & 0xFFL);
        return value;
    }
    private static byte[] unsignedBytes(long value, int length) {
        byte[] result = new byte[length];
        for (int i = length - 1; i >= 0; i--) { result[i] = (byte) value; value >>>= 8; }
        return result;
    }
    private static void storeSafeError(Inspection inspection, Exception error) {
        // Protocol exception messages are diagnostic-only. Preserve only the localized resource
        // identifier and safe formatting arguments; never store raw platform or APDU text in UI data.
        if (error instanceof Type4DriverException) {
            Type4DriverException typed = (Type4DriverException) error;
            inspection.setError(typed.resourceId(), typed.resourceArguments());
        } else {
            inspection.setError(R.string.nfc_type4_error_io);
        }
    }
    private static byte[] hex(String value) {
        byte[] result = new byte[value.length() / 2];
        for (int i = 0; i < result.length; i++) result[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return result;
    }
    private static void wipe(byte[] value) { if (value != null) Arrays.fill(value, (byte) 0); }
}
