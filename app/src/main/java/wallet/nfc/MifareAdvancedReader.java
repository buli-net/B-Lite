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
 * Bounded MIFARE DESFire / MIFARE Plus discovery and DESFire AES authentication.
 *
 * EV1 performs AES mutual authentication. EV2/EV3 perform EV2First, verify MAC-protected
 * file settings, and can read bounded Standard/Backup Data Files and Linear/Cyclic Record
 * Files in CommMode.MAC or CommMode.Full. EV2/EV3 also support one bounded authenticated
 * Standard/Backup Data File prefix write with verified read-back and transaction handling.
 * Session keys are never retained after the tap. A separate, narrowly guarded MIFARE Plus SL1
 * helper can write one explicitly selected data block with
 * read-before-write, readback verification and best-effort rollback; it does not change keys
 * or application/file settings.
 */
final class MifareAdvancedReader {
    private static final int FAMILY_DESFIRE = 0x1;
    private static final int FAMILY_PLUS = 0x2;
    private static final int FAMILY_DESFIRE_LIGHT = 0x8;
    private static final int MAX_CHAIN_FRAMES = 8;
    private static final int MAX_APPLICATIONS = 32;
    private static final int MAX_FILES_PER_APPLICATION = 32;
    private static final int MAX_DESFIRE_READ_BYTES = 1024;
    private static final int MAX_DESFIRE_WRITE_BYTES = 128;
    private static final int DESFIRE_READ_CHUNK_BYTES = 128;
    private static final int MAX_READ_CHAIN_FRAMES = 20;
    // A hard upper bound for any accumulated DESFire 91AF response. Individual
    // operations below use much smaller, command-specific budgets.
    private static final int MAX_CHAINED_RESPONSE_BYTES = 4096;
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
    private static final int INS_AUTHENTICATE_EV2_FIRST = 0x71;
    // ISO/IEC 7816-4 wrapped DESFire command codes (not native command codes).
    private static final int INS_READ_DATA = 0xAD;
    private static final int INS_READ_RECORDS = 0xAB;
    private static final int INS_GET_VALUE = 0x6C;
    private static final int INS_COMMIT_TRANSACTION = 0xC7;
    private static final int INS_ABORT_TRANSACTION = 0xA7;
    private static final int SW_NO_CHANGES = 0x910C;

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
        int plusGeneration;
        int plusStorageCode = -1;
        int plusStorageBytes = -1;
        int plusProtocolCode = -1;
        boolean plusClassicInterfaceAvailable;
        int plusClassicSectorCount = -1;
        int plusClassicBlockCount = -1;

        Result(int family, byte[] version) {
            this.family = family;
            this.version = version == null ? new byte[0] : version.clone();
            if (family == FAMILY_PLUS) {
                if (this.version.length > 3) {
                    this.plusGeneration = mifarePlusGeneration(this.version[3] & 0xFF);
                }
                if (this.version.length > 5) {
                    this.plusStorageCode = this.version[5] & 0xFF;
                    this.plusStorageBytes = mifarePlusStorageBytes(this.plusStorageCode);
                }
                if (this.version.length > 6) {
                    this.plusProtocolCode = this.version[6] & 0xFF;
                }
            }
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
        final List<Integer> fileIds = new ArrayList<>();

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
        final boolean freeGetValueAllowed;
        final boolean transactionMacSettingsValid;
        final boolean transactionMacLimitEnabled;
        final boolean transactionMacExcludeUnauthenticated;
        final int transactionMacKeyType;
        final int transactionMacKeyVersion;
        final long transactionMacCounterLimit;
        final int transactionMacCounterLimitBytes;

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
            int valueOptions = fileType == 2 && settings.length > 16 ? settings[16] & 0xFF : 0;
            limitedCreditEnabled = fileType == 2 && (valueOptions & 0x01) != 0;
            freeGetValueAllowed = fileType == 2 && (valueOptions & 0x02) != 0;

            boolean tmacLimit = fileType == 5 && settings.length > 1
                    && ((settings[1] & 0x20) != 0);
            transactionMacLimitEnabled = tmacLimit;
            transactionMacExcludeUnauthenticated = fileType == 5 && settings.length > 1
                    && ((settings[1] & 0x10) != 0);
            transactionMacKeyType = fileType == 5 && settings.length > 4
                    ? settings[4] & 0x03 : -1;
            transactionMacKeyVersion = fileType == 5 && settings.length > 5
                    ? settings[5] & 0xFF : -1;
            int limitBytes = fileType == 5 && tmacLimit ? settings.length - 6 : 0;
            transactionMacCounterLimitBytes = limitBytes == 2 || limitBytes == 4 ? limitBytes : 0;
            long parsedTmcLimit = tmacLimit && (limitBytes == 2 || limitBytes == 4)
                    ? littleEndianUnsigned(settings, 6, limitBytes) : -1L;
            transactionMacSettingsValid = fileType == 5 && settings.length >= 6
                    && (settings[1] & 0xCC) == 0 && (settings[4] & 0xFC) == 0
                    && transactionMacKeyType == 2
                    && ((!tmacLimit && settings.length == 6)
                        || (tmacLimit && (limitBytes == 2 || limitBytes == 4)
                            && parsedTmcLimit > 0L));
            transactionMacCounterLimit = transactionMacSettingsValid && tmacLimit
                    ? parsedTmcLimit : -1L;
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
        static final int AUTHENTICATED_NO_FILE = 9;
        static final int SECURE_MESSAGING_FAILED = 10;
        static final int FILE_READ_FAILED = 11;
        static final int FILE_WRITE_FAILED = 12;
        static final int FILE_WRITE_UNVERIFIED = 13;

        final int code;
        final int statusWord;
        final int hardwareVersion;
        final boolean ev2First;
        final boolean secureMessagingVerified;
        final int verifiedFileId;
        final boolean fileDataRead;
        final boolean fileDataTruncated;
        final long fileSize;
        final int communicationMode;
        final boolean recordFile;
        final long recordSize;
        final long recordsRead;
        final long totalRecords;
        final boolean valueFile;
        final long value;
        final long valueLowerLimit;
        final long valueUpperLimit;
        final long valueLimitedCredit;
        final boolean valueLimitedCreditEnabled;
        final boolean valueFreeGetValueAllowed;
        byte[] fileData;
        boolean fileDataWritten;
        boolean fileDataWriteVerified;
        boolean fileDataWriteRolledBack;
        boolean transactionMacFile;
        boolean transactionMacSettingsValid;
        boolean transactionMacLimitEnabled;
        boolean transactionMacExcludeUnauthenticated;
        int transactionMacKeyType = -1;
        int transactionMacKeyVersion = -1;
        int transactionMacReadAccess = -1;
        int transactionMacWriteAccess = -1;
        int transactionMacReadWriteAccess = -1;
        int transactionMacChangeAccess = -1;
        long transactionMacCounterLimit = -1L;
        int transactionMacCounterLimitBytes;

        AuthenticationResult(int code, int statusWord, int hardwareVersion) {
            this(code, statusWord, hardwareVersion, false, false, -1);
        }

        AuthenticationResult(int code, int statusWord, int hardwareVersion,
                             boolean ev2First, boolean secureMessagingVerified, int verifiedFileId) {
            this(code, statusWord, hardwareVersion, ev2First, secureMessagingVerified,
                    verifiedFileId, null, 0L, -1, false);
        }

        AuthenticationResult(int code, int statusWord, int hardwareVersion,
                             boolean ev2First, boolean secureMessagingVerified, int verifiedFileId,
                             byte[] fileData, long fileSize, int communicationMode,
                             boolean fileDataTruncated) {
            this(code, statusWord, hardwareVersion, ev2First, secureMessagingVerified,
                    verifiedFileId, fileData, fileSize, communicationMode, fileDataTruncated,
                    false, 0L, 0L, 0L, false, 0L, Long.MIN_VALUE, Long.MIN_VALUE,
                    Long.MIN_VALUE, false, false);
        }

        AuthenticationResult(int code, int statusWord, int hardwareVersion,
                             boolean ev2First, boolean secureMessagingVerified, int verifiedFileId,
                             byte[] fileData, long fileSize, int communicationMode,
                             boolean fileDataTruncated, boolean recordFile,
                             long recordSize, long recordsRead, long totalRecords) {
            this(code, statusWord, hardwareVersion, ev2First, secureMessagingVerified,
                    verifiedFileId, fileData, fileSize, communicationMode, fileDataTruncated,
                    recordFile, recordSize, recordsRead, totalRecords,
                    false, 0L, Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE, false, false);
        }

        AuthenticationResult(int code, int statusWord, int hardwareVersion,
                             boolean ev2First, boolean secureMessagingVerified, int verifiedFileId,
                             byte[] fileData, long fileSize, int communicationMode,
                             boolean fileDataTruncated, boolean recordFile,
                             long recordSize, long recordsRead, long totalRecords,
                             boolean valueFile, long value, long valueLowerLimit,
                             long valueUpperLimit, long valueLimitedCredit,
                             boolean valueLimitedCreditEnabled, boolean valueFreeGetValueAllowed) {
            this.code = code;
            this.statusWord = statusWord;
            this.hardwareVersion = hardwareVersion;
            this.ev2First = ev2First;
            this.secureMessagingVerified = secureMessagingVerified;
            this.verifiedFileId = verifiedFileId;
            this.fileData = fileData == null ? null : fileData.clone();
            this.fileDataRead = fileData != null;
            this.fileDataTruncated = fileDataTruncated;
            this.fileSize = fileSize;
            this.communicationMode = communicationMode;
            this.recordFile = recordFile;
            this.recordSize = recordSize;
            this.recordsRead = recordsRead;
            this.totalRecords = totalRecords;
            this.valueFile = valueFile;
            this.value = value;
            this.valueLowerLimit = valueLowerLimit;
            this.valueUpperLimit = valueUpperLimit;
            this.valueLimitedCredit = valueLimitedCredit;
            this.valueLimitedCreditEnabled = valueLimitedCreditEnabled;
            this.valueFreeGetValueAllowed = valueFreeGetValueAllowed;
        }

        void clearFileData() { clear(fileData); fileData = null; }
        boolean isSuccess() { return code == SUCCESS || code == AUTHENTICATED_NO_FILE; }
    }

    private static final class FileReadOutcome {
        final byte[] data;
        final int status;
        final boolean success;
        final boolean integrityFailure;
        FileReadOutcome(byte[] data, int status, boolean success, boolean integrityFailure) {
            this.data = data;
            this.status = status;
            this.success = success;
            this.integrityFailure = integrityFailure;
        }
    }

    private static final class Response {
        final byte[] data;
        final int status;
        Response(byte[] data, int status) { this.data = data; this.status = status; }
    }

    /** Result of a transaction-management command in an already authenticated EV2 session. */
    static final class TransactionCommandOutcome {
        final int command;
        final int status;
        final boolean success;
        final boolean noChanges;
        final boolean responseMacVerified;
        final int nextCommandCounter;
        final long transactionCounter;
        final byte[] transactionMacValue;

        TransactionCommandOutcome(int command, int status, boolean success, boolean noChanges,
                                  boolean responseMacVerified, int nextCommandCounter,
                                  long transactionCounter, byte[] transactionMacValue) {
            this.command = command;
            this.status = status;
            this.success = success;
            this.noChanges = noChanges;
            this.responseMacVerified = responseMacVerified;
            this.nextCommandCounter = nextCommandCounter;
            this.transactionCounter = transactionCounter;
            this.transactionMacValue = transactionMacValue == null
                    ? null : transactionMacValue.clone();
        }

        void clear() { MifareAdvancedReader.clear(transactionMacValue); }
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
     * Discover a DESFire-family or MIFARE Plus product. The read-only DESFire GetVersion
     * probe is used for ISO-DEP discovery; no unrelated application-selection or transaction
     * APDU is sent. Native NFC-A GetVersion is used only when Android explicitly reports
     * MIFARE Plus, never for an arbitrary NFC-A tag.
     */
    static Result inspect(Tag tag) {
        if (tag == null) return null;
        IsoDep isoDep = IsoDep.get(tag);
        Result result;
        if (isoDep != null) {
            result = inspectIsoDep(isoDep);
        } else {
            MifareClassic classic = MifareClassic.get(tag);
            if (classic == null) return null;
            int classicType = classic.getType();
            if (classicType != MifareClassic.TYPE_PLUS
                    && classicType != MifareClassic.TYPE_CLASSIC) return null;
            result = inspectNativePlus(tag);
            // In Plus SL1, Android may classify the Classic-compatible SAK as TYPE_CLASSIC.
            // Only expose it as MIFARE Plus when the read-only GetVersion probe confirms the
            // Plus product-family byte; a failed probe must not relabel an ordinary Classic tag.
            if (classicType == MifareClassic.TYPE_CLASSIC
                    && (result == null || !result.versionConfirmed)) return null;
        }
        attachPlusClassicMetadata(tag, result);
        return result;
    }

    static void attachPlusClassicMetadata(Tag tag, Result result) {
        if (tag == null || result == null || result.family != Result.FAMILY_PLUS
                || !result.versionConfirmed || result.version.length < 7
                || (result.version[1] & 0x0F) != FAMILY_PLUS) return;
        MifareClassic classic = MifareClassic.get(tag);
        if (classic == null) return;
        int classicType = classic.getType();
        // Android maps SAK 0x10/0x11 to TYPE_PLUS and documents those as an SL2 profile.
        // This implementation only supports the Classic-compatible SL1 path (TYPE_CLASSIC);
        // Plus-specific AES/SL2/SL3 authentication must not be approximated with Crypto1.
        if (classicType != MifareClassic.TYPE_CLASSIC) return;
        result.plusClassicInterfaceAvailable = true;
        try {
            result.plusClassicSectorCount = classic.getSectorCount();
            result.plusClassicBlockCount = classic.getBlockCount();
        } catch (RuntimeException ignored) {
            result.plusClassicSectorCount = -1;
            result.plusClassicBlockCount = -1;
        }
    }

    static final class PlusSl1ReadResult {
        static final int SUCCESS = 0;
        static final int UNSUPPORTED_TAG = 1;
        static final int UNSUPPORTED_INTERFACE = 2;
        static final int INVALID_REQUEST = 3;
        static final int AUTHENTICATION_REJECTED = 4;
        static final int READ_FAILED = 5;

        final int code;
        final int sector;
        final boolean keyB;
        final int[] blockNumbers;
        final byte[][] blocks;

        PlusSl1ReadResult(int code, int sector, boolean keyB,
                          int[] blockNumbers, byte[][] blocks) {
            this.code = code;
            this.sector = sector;
            this.keyB = keyB;
            this.blockNumbers = blockNumbers == null ? new int[0] : blockNumbers;
            this.blocks = blocks == null ? new byte[0][] : blocks;
        }

        boolean isSuccess() { return code == SUCCESS; }

        void clear() {
            for (byte[] block : blocks) MifareAdvancedReader.clear(block);
        }
    }

    static final class PlusSl1WriteResult {
        static final int SUCCESS = 0;
        static final int UNSUPPORTED_TAG = 1;
        static final int UNSUPPORTED_INTERFACE = 2;
        static final int INVALID_REQUEST = 3;
        static final int AUTHENTICATION_REJECTED = 4;
        static final int READ_FAILED = 5;
        static final int WRITE_FAILED = 6;
        static final int VERIFY_FAILED = 7;

        final int code;
        final int sector;
        final int blockNumber;
        final boolean keyB;
        final boolean rollbackVerified;

        PlusSl1WriteResult(int code, int sector, int blockNumber, boolean keyB,
                           boolean rollbackVerified) {
            this.code = code;
            this.sector = sector;
            this.blockNumber = blockNumber;
            this.keyB = keyB;
            this.rollbackVerified = rollbackVerified;
        }

        boolean isSuccess() { return code == SUCCESS; }
    }

    /**
     * Writes one explicitly selected data block through the MIFARE Plus Classic-compatible
     * SL1 interface. This never attempts Plus AES authentication, never writes a sector trailer,
     * and never writes sector 0's manufacturer block. The old block must be readable first so a
     * failed or unverifiable write can attempt a best-effort rollback. The caller-supplied key is
     * consumed and cleared on every return path.
     */
    static PlusSl1WriteResult writePlusSl1DataBlock(Tag tag, Result verifiedPlus, int sector,
                                                     int blockOffset, boolean keyB,
                                                     byte[] suppliedKey, byte[] suppliedData) {
        int absoluteBlock = -1;
        byte[] data = suppliedData == null ? null : suppliedData.clone();
        byte[] previous = null;
        byte[] verification = null;
        try {
            if (tag == null || verifiedPlus == null
                    || verifiedPlus.family != Result.FAMILY_PLUS
                    || !verifiedPlus.versionConfirmed || verifiedPlus.version == null
                    || verifiedPlus.version.length < 7
                    || (verifiedPlus.version[1] & 0x0F) != FAMILY_PLUS) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.UNSUPPORTED_TAG,
                        sector, -1, keyB, false);
            }
            if (suppliedKey == null || suppliedKey.length != 6 || data == null
                    || data.length != MifareClassic.BLOCK_SIZE || sector < 0 || blockOffset < 0) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.INVALID_REQUEST,
                        sector, -1, keyB, false);
            }

            MifareClassic classic = MifareClassic.get(tag);
            // Android TYPE_PLUS represents the SL2-style interface, not Classic-compatible SL1.
            if (classic == null || classic.getType() != MifareClassic.TYPE_CLASSIC) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.UNSUPPORTED_INTERFACE,
                        sector, -1, keyB, false);
            }
            int sectorCount = classic.getSectorCount();
            int totalBlocks = classic.getBlockCount();
            if (sector >= sectorCount || totalBlocks < 1) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.INVALID_REQUEST,
                        sector, -1, keyB, false);
            }
            int blocksInSector = classic.getBlockCountInSector(sector);
            int firstBlock = classic.sectorToBlock(sector);
            if (blocksInSector < 2 || blocksInSector > 16 || firstBlock < 0
                    || firstBlock + blocksInSector > totalBlocks
                    || blockOffset >= blocksInSector - 1) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.INVALID_REQUEST,
                        sector, -1, keyB, false);
            }
            absoluteBlock = firstBlock + blockOffset;
            if (sector == 0 && absoluteBlock == 0) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.INVALID_REQUEST,
                        sector, absoluteBlock, keyB, false);
            }

            boolean connected = false;
            try {
                classic.connect();
                connected = true;
                boolean authenticated = keyB
                        ? classic.authenticateSectorWithKeyB(sector, suppliedKey)
                        : classic.authenticateSectorWithKeyA(sector, suppliedKey);
                if (!authenticated) {
                    return new PlusSl1WriteResult(PlusSl1WriteResult.AUTHENTICATION_REJECTED,
                            sector, absoluteBlock, keyB, false);
                }
                try {
                    previous = classic.readBlock(absoluteBlock);
                } catch (IOException | RuntimeException readFailure) {
                    return new PlusSl1WriteResult(PlusSl1WriteResult.READ_FAILED,
                            sector, absoluteBlock, keyB, false);
                }
                if (previous == null || previous.length != MifareClassic.BLOCK_SIZE) {
                    return new PlusSl1WriteResult(PlusSl1WriteResult.READ_FAILED,
                            sector, absoluteBlock, keyB, false);
                }
                try {
                    classic.writeBlock(absoluteBlock, data);
                } catch (IOException | RuntimeException writeFailure) {
                    boolean restored = restorePlusSl1Block(classic, absoluteBlock, previous);
                    return new PlusSl1WriteResult(PlusSl1WriteResult.WRITE_FAILED,
                            sector, absoluteBlock, keyB, restored);
                }
                try {
                    verification = classic.readBlock(absoluteBlock);
                } catch (IOException | RuntimeException verifyFailure) {
                    verification = null;
                }
                if (verification != null && verification.length == MifareClassic.BLOCK_SIZE
                        && constantTimeEquals(verification, data)) {
                    return new PlusSl1WriteResult(PlusSl1WriteResult.SUCCESS,
                            sector, absoluteBlock, keyB, false);
                }
                boolean restored = restorePlusSl1Block(classic, absoluteBlock, previous);
                return new PlusSl1WriteResult(PlusSl1WriteResult.VERIFY_FAILED,
                        sector, absoluteBlock, keyB, restored);
            } catch (IOException | RuntimeException failure) {
                return new PlusSl1WriteResult(PlusSl1WriteResult.WRITE_FAILED,
                        sector, absoluteBlock, keyB, false);
            } finally {
                if (connected) {
                    try { classic.close(); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException failure) {
            return new PlusSl1WriteResult(PlusSl1WriteResult.WRITE_FAILED,
                    sector, absoluteBlock, keyB, false);
        } finally {
            clear(suppliedKey);
            clear(suppliedData);
            clear(data);
            clear(previous);
            clear(verification);
        }
    }

    private static boolean restorePlusSl1Block(MifareClassic classic, int blockNumber,
                                                byte[] previous) {
        if (classic == null || previous == null || previous.length != MifareClassic.BLOCK_SIZE) return false;
        byte[] check = null;
        try {
            classic.writeBlock(blockNumber, previous);
            check = classic.readBlock(blockNumber);
            return check != null && check.length == MifareClassic.BLOCK_SIZE
                    && constantTimeEquals(check, previous);
        } catch (IOException | RuntimeException ignored) {
            return false;
        } finally {
            clear(check);
        }
    }

    /**
     * Authenticate exactly once against one MIFARE Plus sector using the Classic-compatible
     * SL1 interface exposed by Android, then read only data blocks. The sector trailer is
     * always skipped; block 0 of sector 0 (manufacturer data) is also skipped. This method
     * never writes, guesses keys, or attempts AES/SL3 authentication. The supplied six-byte
     * key is consumed and cleared on every return path. A successful Classic-compatible read
     * proves access through that interface for this sector, but does not classify other sectors
     * or prove that the whole card is configured as SL1.
     */
    static PlusSl1ReadResult readPlusSl1Sector(Tag tag, Result verifiedPlus, int sector,
                                                   boolean keyB, byte[] suppliedKey) {
        try {
            if (tag == null || verifiedPlus == null
                    || verifiedPlus.family != Result.FAMILY_PLUS
                    || !verifiedPlus.versionConfirmed || verifiedPlus.version == null
                    || verifiedPlus.version.length < 7
                    || (verifiedPlus.version[1] & 0x0F) != FAMILY_PLUS) {
                return new PlusSl1ReadResult(PlusSl1ReadResult.UNSUPPORTED_TAG, sector, keyB, null, null);
            }
            if (suppliedKey == null || suppliedKey.length != 6 || sector < 0) {
                return new PlusSl1ReadResult(PlusSl1ReadResult.INVALID_REQUEST, sector, keyB, null, null);
            }

            MifareClassic classic = MifareClassic.get(tag);
            // TYPE_PLUS is not accepted here: Android maps SAK 0x10/0x11 to that type and
            // marks it as SL2 in AOSP. Do not substitute Classic Crypto1 for Plus AES auth.
            if (classic == null || classic.getType() != MifareClassic.TYPE_CLASSIC) {
                return new PlusSl1ReadResult(PlusSl1ReadResult.UNSUPPORTED_INTERFACE, sector, keyB, null, null);
            }

            int sectorCount = classic.getSectorCount();
            int totalBlocks = classic.getBlockCount();
            if (sector >= sectorCount || totalBlocks < 1) {
                return new PlusSl1ReadResult(PlusSl1ReadResult.INVALID_REQUEST, sector, keyB, null, null);
            }
            int blocksInSector = classic.getBlockCountInSector(sector);
            int firstBlock = classic.sectorToBlock(sector);
            if (blocksInSector < 2 || blocksInSector > 16 || firstBlock < 0
                    || firstBlock + blocksInSector > totalBlocks) {
                return new PlusSl1ReadResult(PlusSl1ReadResult.INVALID_REQUEST, sector, keyB, null, null);
            }

            boolean connected = false;
            List<Integer> blockNumbers = new ArrayList<>();
            List<byte[]> blockData = new ArrayList<>();
            try {
                classic.connect();
                connected = true;
                boolean authenticated = keyB
                        ? classic.authenticateSectorWithKeyB(sector, suppliedKey)
                        : classic.authenticateSectorWithKeyA(sector, suppliedKey);
                if (!authenticated) {
                    return new PlusSl1ReadResult(PlusSl1ReadResult.AUTHENTICATION_REJECTED,
                            sector, keyB, null, null);
                }

                // The last block in every sector is a trailer containing keys/access bits.
                // Never read it. Sector 0 block 0 is the manufacturer's protected data.
                for (int offset = 0; offset < blocksInSector - 1; offset++) {
                    int blockNumber = firstBlock + offset;
                    if (sector == 0 && blockNumber == 0) continue;
                    byte[] block = classic.readBlock(blockNumber);
                    if (block == null || block.length != MifareClassic.BLOCK_SIZE) {
                        clear(block);
                        for (byte[] read : blockData) clear(read);
                        return new PlusSl1ReadResult(PlusSl1ReadResult.READ_FAILED,
                                sector, keyB, null, null);
                    }
                    blockNumbers.add(blockNumber);
                    blockData.add(block.clone());
                    clear(block);
                }

                int[] numbers = new int[blockNumbers.size()];
                byte[][] data = new byte[blockData.size()][];
                for (int i = 0; i < blockNumbers.size(); i++) {
                    numbers[i] = blockNumbers.get(i);
                    data[i] = blockData.get(i);
                }
                return new PlusSl1ReadResult(PlusSl1ReadResult.SUCCESS, sector, keyB, numbers, data);
            } catch (IOException | RuntimeException failure) {
                for (byte[] read : blockData) clear(read);
                return new PlusSl1ReadResult(PlusSl1ReadResult.READ_FAILED, sector, keyB, null, null);
            } finally {
                if (connected) {
                    try { classic.close(); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException failure) {
            return new PlusSl1ReadResult(PlusSl1ReadResult.READ_FAILED, sector, keyB, null, null);
        } finally {
            clear(suppliedKey);
        }
    }

    private static Result inspectIsoDep(IsoDep isoDep) {
        boolean connected = false;
        Result result = null;
        long deadlineNanos = System.nanoTime() + MAX_DISCOVERY_MILLIS * 1_000_000L;
        try {
            isoDep.setTimeout(remainingTimeoutMillis(deadlineNanos));
            isoDep.connect();
            connected = true;
            Chained versionFrames = exchangeChained(isoDep, INS_GET_VERSION, null, 3, 64, deadlineNanos);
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
                    && desfireGeneration(hardwareMajor) != 0;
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

            Chained appResponse = exchangeChained(isoDep, INS_GET_APPLICATION_IDS, null, MAX_CHAIN_FRAMES,
                    MAX_APPLICATIONS * 3, deadlineNanos);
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
        Chained fileIds = exchangeChained(isoDep, INS_GET_FILE_IDS, null, MAX_CHAIN_FRAMES,
                MAX_FILES_PER_APPLICATION, deadlineNanos);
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
            app.fileIds.add(fileId);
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
     * Authenticates one DESFire application using EV1 AuthenticateAES or EV2First,
     * depending on the detected hardware revision. On EV2/EV3, it proves the session MAC
     * with GetFileSettings and, for supported Standard/Backup Data Files, reads at most
     * MAX_DESFIRE_READ_BYTES using CommMode.MAC or CommMode.Full, or reads a Value File
     * with GetValue. The ordinary authentication path is read-only; the explicit write entry
     * point permits a separate bounded EV2/EV3 data-file operation after checking file rights.
     *
     * Only a caller-supplied AES-128 key is used. No default keys or retries are attempted.
     * Key, challenge, transaction and session material are cleared before returning.
     */
    static AuthenticationResult authenticateAes(Tag tag, byte[] aid, int keyNumber, byte[] suppliedKey) {
        return authenticateAes(tag, aid, keyNumber, suppliedKey, -1);
    }

    static AuthenticationResult authenticateAes(Tag tag, byte[] aid, int keyNumber,
                                                  byte[] suppliedKey, int fileId) {
        return authenticateAesInternal(tag, aid, keyNumber, suppliedKey, fileId, null);
    }

    /**
     * Authenticates with a caller-provided AES key and overwrites the beginning of an existing
     * DESFire Standard/Backup Data File. Only EV2/EV3 AES sessions and MAC/Full file modes are
     * accepted. The previous bytes are read first, the write response MAC is verified, the new
     * bytes are read back, and a failed verification triggers AbortTransaction (Backup) or a
     * best-effort verified restore (Standard). No key, file settings or application metadata is
     * changed. The payload is limited to one bounded secure WriteData command (128 bytes).
     */
    static AuthenticationResult writeAesDataFile(Tag tag, byte[] aid, int keyNumber,
                                                   byte[] suppliedKey, int fileId, byte[] data) {
        if (data == null || data.length < 1 || data.length > MAX_DESFIRE_WRITE_BYTES) {
            clear(suppliedKey);
            clear(data);
            return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID, -1, -1);
        }
        return authenticateAesInternal(tag, aid, keyNumber, suppliedKey, fileId, data);
    }

    private static AuthenticationResult authenticateAesInternal(Tag tag, byte[] aid, int keyNumber,
                                                                  byte[] suppliedKey, int fileId,
                                                                  byte[] requestedWriteData) {
        if (tag == null || aid == null || aid.length != 3 || suppliedKey == null || suppliedKey.length != 16) {
            clear(requestedWriteData);
            return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID, -1, -1);
        }
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) {
            clear(requestedWriteData);
            return new AuthenticationResult(AuthenticationResult.UNSUPPORTED_TAG, -1, -1);
        }

        boolean connected = false;
        long deadlineNanos = System.nanoTime() + 25_000_000_000L;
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
        byte[] keySettings = null;
        byte[] ev1SessionKey = null;
        try {
            isoDep.setTimeout(remainingTimeoutMillis(deadlineNanos));
            isoDep.connect();
            connected = true;

            Chained version = exchangeChained(isoDep, INS_GET_VERSION, null, 3, 64, deadlineNanos);
            if (!version.complete || version.data.length < 7
                    || mapFamily(version.data[1] & 0x0F) != Result.FAMILY_DESFIRE) {
                return new AuthenticationResult(AuthenticationResult.UNSUPPORTED_TAG, version.status, -1);
            }
            int hardwareMajor = version.data[3] & 0xFF;
            int generation = desfireGeneration(hardwareMajor);
            if (generation == 0) {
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

            if (generation >= 2) {
                return authenticateEv2First(isoDep, key, keyNumber, fileId, hardwareMajor,
                        deadlineNanos, requestedWriteData);
            }
            if (requestedWriteData != null) {
                return new AuthenticationResult(AuthenticationResult.FILE_WRITE_FAILED,
                        -1, hardwareMajor);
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

            if (fileId < 0) {
                return new AuthenticationResult(AuthenticationResult.SUCCESS, second.status, hardwareMajor);
            }

            // DESFire EV1 uses a legacy AES session key and a chained CMAC state, not
            // the EV2 TI/CmdCtr construction. EV1 Plain, MAC and AES Full file modes
            // are handled by the dedicated chained-CMAC / CRC32-CBC session below.
            ev1SessionKey = deriveEv1SessionKey(rndA, rndB);
            try (Ev1SecureSession ev1Session = new Ev1SecureSession(ev1SessionKey)) {
                return readEv1DataFile(isoDep, ev1Session, keyNumber, fileId,
                        hardwareMajor, deadlineNanos);
            }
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
            clear(keySettings);
            clear(ev1SessionKey);
            clear(requestedWriteData);
        }
    }

    private static AuthenticationResult readEv1DataFile(IsoDep isoDep, Ev1SecureSession session,
                                                              int authenticatedKeyNumber, int fileId,
                                                              int hardwareMajor, long deadlineNanos) {
        byte[] settingsCommand = null;
        byte[] settingsResponseData = null;
        byte[] settings = null;
        byte[] readBuffer = null;
        try {
            if (fileId < 0 || fileId > 31 || session == null) {
                return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED, -1, hardwareMajor);
            }

            // GetFileSettings is sent in plain mode, but its response is still chained-MACed
            // after AES authentication. Authenticate both directions before parsing rights.
            settingsCommand = session.prepareCommand(INS_GET_FILE_SETTINGS,
                    new byte[] {(byte) fileId}, false);
            Response settingsResponse = exchange(isoDep, INS_GET_FILE_SETTINGS,
                    settingsCommand, deadlineNanos);
            if (settingsResponse.status != 0x9100) {
                clear(settingsResponse.data);
                return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                        settingsResponse.status, hardwareMajor);
            }
            settingsResponseData = session.verifyResponse(settingsResponse.data, settingsResponse.status);
            clear(settingsResponse.data);
            if (settingsResponseData == null || settingsResponseData.length < 7) {
                return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                        settingsResponse.status, hardwareMajor);
            }
            settings = settingsResponseData.clone();
            FileInfo file = new FileInfo(fileId, settings);

            if (file.communication != 0 && file.communication != 1 && file.communication != 3) {
                return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                        settingsResponse.status, hardwareMajor);
            }

            if (file.fileType == 2) {
                if (settings.length < 17 || file.lowerLimit > file.upperLimit) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settingsResponse.status, hardwareMajor);
                }
                boolean valueReadAllowed = file.freeGetValueAllowed
                        || file.readAccess == 0x0E || file.readWriteAccess == 0x0E
                        || file.readAccess == authenticatedKeyNumber
                        || file.readWriteAccess == authenticatedKeyNumber;
                if (!valueReadAllowed) {
                    return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                            settingsResponse.status, hardwareMajor);
                }
                byte[] valueCommand = null;
                Response valueResponse = null;
                byte[] valueData = null;
                try {
                    valueCommand = session.prepareCommand(INS_GET_VALUE,
                            new byte[] {(byte) fileId}, file.communication == 1);
                    valueResponse = exchange(isoDep, INS_GET_VALUE, valueCommand, deadlineNanos);
                    if (valueResponse.status != 0x9100) {
                        return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                                valueResponse.status, hardwareMajor);
                    }
                    valueData = file.communication == 3
                            ? session.decryptFullResponse(valueResponse.data, 4, valueResponse.status)
                            : session.verifyResponse(valueResponse.data, valueResponse.status);
                    if (valueData == null || valueData.length != 4) {
                        return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                                valueResponse.status, hardwareMajor);
                    }
                    long currentValue = littleEndianSigned32(valueData, 0);
                    if (currentValue < file.lowerLimit || currentValue > file.upperLimit) {
                        return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                                valueResponse.status, hardwareMajor);
                    }
                    return new AuthenticationResult(AuthenticationResult.SUCCESS,
                            valueResponse.status, hardwareMajor, false, true, fileId,
                            null, 4L, file.communication, false,
                            false, 0L, 0L, 0L, true, currentValue,
                            file.lowerLimit, file.upperLimit, file.limitedCreditValue,
                            file.limitedCreditEnabled, file.freeGetValueAllowed);
                } finally {
                    clear(valueCommand);
                    if (valueResponse != null) clear(valueResponse.data);
                    clear(valueData);
                }
            }

            if (file.fileType == 3 || file.fileType == 4) {
                if (settings.length < 13 || file.recordSize <= 0L
                        || file.maxRecords <= 0L || file.currentRecords > file.maxRecords) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settingsResponse.status, hardwareMajor);
                }
                boolean recordReadAllowed = file.readAccess == 0x0E
                        || file.readWriteAccess == 0x0E
                        || file.readAccess == authenticatedKeyNumber
                        || file.readWriteAccess == authenticatedKeyNumber;
                if (!recordReadAllowed) {
                    return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                            settingsResponse.status, hardwareMajor);
                }
                if (file.currentRecords == 0L) {
                    return new AuthenticationResult(AuthenticationResult.SUCCESS,
                            settingsResponse.status, hardwareMajor, false, true, fileId,
                            null, 0L, file.communication, false, true,
                            file.recordSize, 0L, 0L);
                }
                long recordsByLimit = MAX_DESFIRE_READ_BYTES / file.recordSize;
                int recordsToRead = (int) Math.min(file.currentRecords, recordsByLimit);
                if (recordsToRead <= 0) {
                    return new AuthenticationResult(AuthenticationResult.SUCCESS,
                            settingsResponse.status, hardwareMajor, false, true, fileId,
                            null, file.recordSize * file.currentRecords,
                            file.communication, true, true, file.recordSize,
                            0L, file.currentRecords);
                }
                long outputLengthLong = file.recordSize * (long) recordsToRead;
                if (outputLengthLong <= 0L || outputLengthLong > MAX_DESFIRE_READ_BYTES) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settingsResponse.status, hardwareMajor);
                }
                byte[] recordHeader = new byte[7];
                byte[] recordCommand = null;
                Chained recordResponse = null;
                byte[] recordData = null;
                try {
                    recordHeader[0] = (byte) fileId;
                    // RecordNo=0 selects from the newest record. A zero RecordCount
                    // requests all records only when the bounded selection is complete.
                    writeLittleEndian24(recordHeader, 1, 0);
                    writeLittleEndian24(recordHeader, 4,
                            recordsToRead == file.currentRecords ? 0 : recordsToRead);
                    recordCommand = session.prepareCommand(0xBB, recordHeader,
                            file.communication == 1);
                    int expectedBytes = (int) outputLengthLong;
                    int maxRecordResponse = file.communication == 3
                            ? ((expectedBytes + 4 + 15) / 16) * 16
                            : expectedBytes + 8;
                    recordResponse = exchangeChained(isoDep, INS_READ_RECORDS, recordCommand,
                            MAX_READ_CHAIN_FRAMES, maxRecordResponse, deadlineNanos);
                    if (!recordResponse.complete || recordResponse.status != 0x9100) {
                        return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                                recordResponse.status, hardwareMajor);
                    }
                    recordData = file.communication == 3
                            ? session.decryptFullResponse(recordResponse.data, expectedBytes, recordResponse.status)
                            : session.verifyResponse(recordResponse.data, recordResponse.status);
                    if (recordData == null || recordData.length != expectedBytes) {
                        return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                                recordResponse.status, hardwareMajor);
                    }
                    return new AuthenticationResult(AuthenticationResult.SUCCESS,
                            recordResponse.status, hardwareMajor, false, true, fileId,
                            recordData, file.recordSize * file.currentRecords,
                            file.communication, file.currentRecords > recordsToRead,
                            true, file.recordSize, recordsToRead, file.currentRecords);
                } finally {
                    clear(recordHeader);
                    clear(recordCommand);
                    if (recordResponse != null) clear(recordResponse.data);
                    clear(recordData);
                }
            }

            if ((file.fileType != 0 && file.fileType != 1) || file.dataSize < 0L
                    || file.dataSize > 0xFFFFFFL) {
                return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                        settingsResponse.status, hardwareMajor);
            }
            boolean readAllowed = file.readAccess == 0x0E || file.readWriteAccess == 0x0E
                    || file.readAccess == authenticatedKeyNumber
                    || file.readWriteAccess == authenticatedKeyNumber;
            if (!readAllowed) {
                return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                        settingsResponse.status, hardwareMajor);
            }

            int totalLength = (int) Math.min(file.dataSize, (long) MAX_DESFIRE_READ_BYTES);
            readBuffer = new byte[totalLength];
            int maxTransceive = isoDep.getMaxTransceiveLength();
            int chunkLimit;
            if (file.communication == 3 && maxTransceive > 0) {
                // Reserve response SW1/SW2 and one CRC32 plus AES block padding.
                int maxCiphertext = ((maxTransceive - 2) / 16) * 16;
                chunkLimit = Math.min(96, maxCiphertext - 4);
            } else {
                chunkLimit = maxTransceive > 0
                        ? Math.min(96, maxTransceive - 10) : 96;
            }
            if (chunkLimit < 1) {
                return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                        -1, hardwareMajor);
            }
            int offset = 0;
            while (offset < totalLength) {
                int chunkLength = Math.min(chunkLimit, totalLength - offset);
                byte[] header = new byte[7];
                byte[] commandData = null;
                byte[] responseData = null;
                byte[] plainChunk = null;
                try {
                    header[0] = (byte) fileId;
                    writeLittleEndian24(header, 1, offset);
                    writeLittleEndian24(header, 4, chunkLength);
                    commandData = session.prepareCommand(0xBD, header, file.communication == 1);
                    Response readResponse = exchange(isoDep, INS_READ_DATA, commandData, deadlineNanos);
                    if (readResponse.status != 0x9100) {
                        clear(readResponse.data);
                        clear(readBuffer);
                        return new AuthenticationResult(AuthenticationResult.FILE_READ_FAILED,
                                readResponse.status, hardwareMajor);
                    }
                    responseData = file.communication == 3
                            ? session.decryptFullResponse(readResponse.data, chunkLength, readResponse.status)
                            : session.verifyResponse(readResponse.data, readResponse.status);
                    clear(readResponse.data);
                    if (responseData == null || responseData.length != chunkLength) {
                        clear(readBuffer);
                        return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                                readResponse.status, hardwareMajor);
                    }
                    plainChunk = responseData;
                    System.arraycopy(plainChunk, 0, readBuffer, offset, chunkLength);
                    offset += chunkLength;
                } finally {
                    clear(header);
                    clear(commandData);
                    clear(responseData);
                    if (plainChunk != responseData) clear(plainChunk);
                }
            }
            boolean truncated = file.dataSize > totalLength;
            return new AuthenticationResult(AuthenticationResult.SUCCESS, 0x9100, hardwareMajor,
                    false, true, fileId, readBuffer, file.dataSize, file.communication, truncated);

        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            clear(readBuffer);
            return new AuthenticationResult(AuthenticationResult.COMMUNICATION_FAILED, -1, hardwareMajor);
        } finally {
            clear(settingsCommand);
            clear(settingsResponseData);
            clear(settings);
            clear(readBuffer);
        }
    }

    private static final class WriteCommandOutcome {
        final int status;
        final boolean success;
        final boolean integrityFailure;
        final boolean writeOutcomeUnverified;
        WriteCommandOutcome(int status, boolean success, boolean integrityFailure,
                            boolean writeOutcomeUnverified) {
            this.status = status;
            this.success = success;
            this.integrityFailure = integrityFailure;
            this.writeOutcomeUnverified = writeOutcomeUnverified;
        }
    }

    private static final class FileWriteOutcome {
        final int status;
        final boolean success;
        final boolean integrityFailure;
        final boolean writeOutcomeUnverified;
        final boolean rollbackVerified;
        final byte[] readBack;
        FileWriteOutcome(int status, boolean success, boolean integrityFailure,
                         boolean writeOutcomeUnverified, boolean rollbackVerified, byte[] readBack) {
            this.status = status;
            this.success = success;
            this.integrityFailure = integrityFailure;
            this.writeOutcomeUnverified = writeOutcomeUnverified;
            this.rollbackVerified = rollbackVerified;
            this.readBack = readBack == null ? null : readBack.clone();
        }
    }

    private static FileWriteOutcome writeAndVerifyEv2DataFile(
            IsoDep isoDep, int fileId, byte[] data, int fileSize, boolean backupFile,
            int communicationMode, byte[] transactionId, byte[] sessionMacKey,
            byte[] sessionEncKey, int initialCommandCounter, long deadlineNanos)
            throws IOException, GeneralSecurityException {
        if (isoDep == null || data == null || data.length < 1
                || data.length > MAX_DESFIRE_WRITE_BYTES || fileId < 0 || fileId > 31
                || fileSize < data.length || fileSize > 0xFFFFFF
                || (communicationMode != 1 && communicationMode != 3)
                || transactionId == null || transactionId.length != 4
                || sessionMacKey == null || sessionMacKey.length != 16
                || (communicationMode == 3 && (sessionEncKey == null || sessionEncKey.length != 16))
                || initialCommandCounter < 0 || initialCommandCounter > 0xFFFB) {
            return new FileWriteOutcome(-1, false, false, false, false, null);
        }

        FileReadOutcome previous = readDataFile(isoDep, fileId, data.length, communicationMode,
                transactionId, sessionMacKey, sessionEncKey, initialCommandCounter, deadlineNanos);
        if (!previous.success || previous.data == null || previous.data.length != data.length) {
            clear(previous.data);
            return new FileWriteOutcome(previous.status, false, previous.integrityFailure,
                    false, false, null);
        }
        byte[] oldData = previous.data;
        clear(previous.data);

        WriteCommandOutcome write = writeDataFileEv2(isoDep, fileId, 0, data,
                communicationMode, transactionId, sessionMacKey, sessionEncKey,
                initialCommandCounter + 1, deadlineNanos);
        if (!write.success) {
            clear(oldData);
            return new FileWriteOutcome(write.status, false, write.integrityFailure,
                    write.writeOutcomeUnverified, false, null);
        }

        FileReadOutcome verification = readDataFile(isoDep, fileId, data.length,
                communicationMode, transactionId, sessionMacKey, sessionEncKey,
                initialCommandCounter + 2, deadlineNanos);
        // Do not issue rollback/transaction commands after a failed or unauthenticated read.
        // The command counter/session state is not trustworthy in that case. Recovery is only
        // attempted when a complete secure read-back succeeded but returned different bytes.
        if (!verification.success || verification.data == null) {
            FileWriteOutcome result = new FileWriteOutcome(verification.status, false,
                    verification.integrityFailure, true, false, null);
            clear(oldData);
            clear(verification.data);
            return result;
        }
        boolean verified = constantTimeEquals(data, verification.data);
        if (verified) {
            if (backupFile) {
                TransactionCommandOutcome committed = commitTransactionEv2(isoDep,
                        transactionId, sessionMacKey, initialCommandCounter + 3,
                        false, deadlineNanos);
                boolean commitOk = committed.success && committed.responseMacVerified;
                byte[] accepted = commitOk ? verification.data : null;
                FileWriteOutcome result = new FileWriteOutcome(committed.status, commitOk,
                        !commitOk, !commitOk, false, accepted);
                clear(accepted);
                clear(oldData);
                clear(verification.data);
                clear(committed.transactionMacValue);
                return result;
            }
            FileWriteOutcome result = new FileWriteOutcome(verification.status, true,
                    false, false, false, verification.data);
            clear(oldData);
            clear(verification.data);
            return result;
        }

        // A successful response with a mismatching payload is a verification failure, not a
        // card status-word failure. Do not display 0x9100 as though it explained the mismatch.
        int failureStatus = verification.success ? -1 : verification.status;
        clear(verification.data);
        if (backupFile) {
            TransactionCommandOutcome aborted = abortTransactionEv2(isoDep, transactionId,
                    sessionMacKey, initialCommandCounter + 3, deadlineNanos);
            boolean rollbackVerified = false;
            FileReadOutcome restoredRead = null;
            if (aborted.success && aborted.responseMacVerified) {
                restoredRead = readDataFile(isoDep, fileId, oldData.length,
                        communicationMode, transactionId, sessionMacKey, sessionEncKey,
                        initialCommandCounter + 4, deadlineNanos);
                rollbackVerified = restoredRead.success && restoredRead.data != null
                        && constantTimeEquals(oldData, restoredRead.data);
            }
            FileWriteOutcome result = new FileWriteOutcome(failureStatus, false,
                    verification.integrityFailure, true, rollbackVerified, null);
            clear(oldData);
            if (restoredRead != null) clear(restoredRead.data);
            clear(aborted.transactionMacValue);
            return result;
        }

        WriteCommandOutcome restore = writeDataFileEv2(isoDep, fileId, 0, oldData,
                communicationMode, transactionId, sessionMacKey, sessionEncKey,
                initialCommandCounter + 3, deadlineNanos);
        boolean restored = false;
        if (restore.success) {
            FileReadOutcome restoredRead = readDataFile(isoDep, fileId, oldData.length,
                    communicationMode, transactionId, sessionMacKey, sessionEncKey,
                    initialCommandCounter + 4, deadlineNanos);
            restored = restoredRead.success && restoredRead.data != null
                    && constantTimeEquals(oldData, restoredRead.data);
            clear(restoredRead.data);
        }
        clear(oldData);
        return new FileWriteOutcome(failureStatus, false,
                verification.integrityFailure || restore.integrityFailure,
                true, restored, null);
    }

    private static WriteCommandOutcome writeDataFileEv2(
            IsoDep isoDep, int fileId, int offset, byte[] plainData, int communicationMode,
            byte[] transactionId, byte[] sessionMacKey, byte[] sessionEncKey,
            int commandCounter, long deadlineNanos) throws IOException, GeneralSecurityException {
        byte[] header = new byte[7];
        byte[] wireData = null;
        byte[] padded = null;
        byte[] ivInput = null;
        byte[] iv = null;
        byte[] commandMacInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] commandData = null;
        byte[] response = null;
        byte[] responseMacInput = null;
        byte[] responseMacFull = null;
        byte[] expectedMac = null;
        try {
            if (fileId < 0 || fileId > 31 || offset < 0 || offset > 0xFFFFFF
                    || plainData == null || plainData.length < 1 || plainData.length > MAX_DESFIRE_WRITE_BYTES
                    || offset + (long) plainData.length > 0x1000000L
                    || (communicationMode != 1 && communicationMode != 3)
                    || transactionId == null || transactionId.length != 4
                    || sessionMacKey == null || sessionMacKey.length != 16
                    || (communicationMode == 3 && (sessionEncKey == null || sessionEncKey.length != 16))
                    || commandCounter < 0 || commandCounter >= 0xFFFF) {
                return new WriteCommandOutcome(-1, false, false, false);
            }
            header[0] = (byte) fileId;
            writeLittleEndian24(header, 1, offset);
            writeLittleEndian24(header, 4, plainData.length);
            wireData = plainData.clone();
            if (communicationMode == 3) {
                int paddedLength = iso9797Method2PaddedLength(plainData.length);
                padded = new byte[paddedLength];
                System.arraycopy(plainData, 0, padded, 0, plainData.length);
                padded[plainData.length] = (byte) 0x80;
                ivInput = buildEv2EncryptionIvInput((byte) 0xA5, (byte) 0x5A,
                        transactionId, commandCounter);
                iv = aesEcbEncryptBlock(sessionEncKey, ivInput);
                clear(wireData);
                wireData = aesCbc(true, sessionEncKey, iv, padded);
            }
            commandMacInput = buildEv2CommandMacInput(0x8D, commandCounter,
                    transactionId, header, wireData);
            commandMacFull = aesCmac(sessionMacKey, commandMacInput);
            commandMac = truncateEv2Mac(commandMacFull);
            commandData = new byte[header.length + wireData.length + commandMac.length];
            System.arraycopy(header, 0, commandData, 0, header.length);
            System.arraycopy(wireData, 0, commandData, header.length, wireData.length);
            System.arraycopy(commandMac, 0, commandData,
                    header.length + wireData.length, commandMac.length);

            int maxTransceive = isoDep.getMaxTransceiveLength();
            if (maxTransceive > 0 && commandData.length + 6 > maxTransceive) {
                return new WriteCommandOutcome(-1, false, false, false);
            }
            Response result;
            try {
                result = exchange(isoDep, 0x8D, commandData, deadlineNanos);
            } catch (IOException | RuntimeException transportFailure) {
                // The RF command may have reached the card before the transport failed.
                return new WriteCommandOutcome(-1, false, false, true);
            }
            response = result.data;
            if (result.status == -1) {
                return new WriteCommandOutcome(result.status, false, true, true);
            }
            if (result.status != 0x9100) {
                return new WriteCommandOutcome(result.status, false, false, false);
            }
            if (response.length != 8) {
                return new WriteCommandOutcome(result.status, false, true, true);
            }
            responseMacInput = buildEv2ResponseMacInput(result.status, commandCounter + 1,
                    transactionId, null);
            responseMacFull = aesCmac(sessionMacKey, responseMacInput);
            expectedMac = truncateEv2Mac(responseMacFull);
            boolean verified = constantTimeEquals(expectedMac, response);
            return new WriteCommandOutcome(result.status, verified, !verified, !verified);
        } finally {
            clear(header);
            clear(wireData);
            clear(padded);
            clear(ivInput);
            clear(iv);
            clear(commandMacInput);
            clear(commandMacFull);
            clear(commandMac);
            clear(commandData);
            clear(response);
            clear(responseMacInput);
            clear(responseMacFull);
            clear(expectedMac);
        }
    }

    private static byte[] desfireCrc32(byte[] data) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        if (data != null) crc.update(data, 0, data.length);
        long value = crc.getValue();
        byte[] result = new byte[4];
        for (int i = 0; i < result.length; i++) {
            result[i] = (byte) ~(value & 0xFFL);
            value >>>= 8;
        }
        return result;
    }

    private static byte[] deriveEv1SessionKey(byte[] rndA, byte[] rndB) {
        if (rndA == null || rndB == null || rndA.length != 16 || rndB.length != 16) {
            throw new IllegalArgumentException("Invalid DESFire EV1 authentication randoms");
        }
        byte[] sessionKey = new byte[16];
        System.arraycopy(rndA, 0, sessionKey, 0, 4);
        System.arraycopy(rndB, 0, sessionKey, 4, 4);
        System.arraycopy(rndA, 12, sessionKey, 8, 4);
        System.arraycopy(rndB, 12, sessionKey, 12, 4);
        return sessionKey;
    }

    /**
     * DESFire EV1 AES secure-messaging chain. EV1 uses the leading eight CMAC bytes and
     * carries the full previous CMAC as the next chaining IV; unlike EV2 it has no TI/CmdCtr.
     * Full mode uses the resulting chain value as the AES-CBC IV and verifies encrypted CRC32.
     */
    private static final class Ev1SecureSession implements AutoCloseable {
        private byte[] key;
        private byte[] iv = new byte[16];

        Ev1SecureSession(byte[] sessionKey) {
            if (sessionKey == null || sessionKey.length != 16) {
                throw new IllegalArgumentException("DESFire EV1 session key must be AES-128");
            }
            key = sessionKey.clone();
        }

        byte[] prepareCommand(int nativeInstruction, byte[] parameters, boolean appendMac)
                throws GeneralSecurityException {
            if (key == null || nativeInstruction < 0 || nativeInstruction > 0xFF) {
                throw new GeneralSecurityException("DESFire EV1 session is closed");
            }
            int length = parameters == null ? 0 : parameters.length;
            byte[] macInput = new byte[1 + length];
            byte[] fullMac = null;
            try {
                macInput[0] = (byte) nativeInstruction;
                if (length > 0) System.arraycopy(parameters, 0, macInput, 1, length);
                fullMac = aesCmacWithIv(key, iv, macInput);
                clear(iv);
                iv = fullMac.clone();
                if (!appendMac) return parameters == null ? new byte[0] : parameters.clone();
                byte[] command = new byte[length + 8];
                if (length > 0) System.arraycopy(parameters, 0, command, 0, length);
                System.arraycopy(fullMac, 0, command, length, 8);
                return command;
            } finally {
                clear(macInput);
                clear(fullMac);
            }
        }

        byte[] verifyResponse(byte[] responseData, int status) throws GeneralSecurityException {
            if (key == null || responseData == null || responseData.length < 8
                    || ((status >>> 8) != 0x91 && (status >>> 8) != 0x90)
                    || (status & 0xFF) != 0x00) return null;
            int bodyLength = responseData.length - 8;
            byte[] macInput = new byte[bodyLength + 1];
            byte[] fullMac = null;
            byte[] expected = null;
            byte[] received = null;
            try {
                if (bodyLength > 0) System.arraycopy(responseData, 0, macInput, 0, bodyLength);
                macInput[bodyLength] = (byte) status;
                fullMac = aesCmacWithIv(key, iv, macInput);
                clear(iv);
                iv = fullMac.clone();
                expected = Arrays.copyOf(fullMac, 8);
                received = Arrays.copyOfRange(responseData, bodyLength, responseData.length);
                if (!constantTimeEquals(expected, received)) return null;
                return Arrays.copyOf(responseData, bodyLength);
            } finally {
                clear(macInput);
                clear(fullMac);
                clear(expected);
                clear(received);
            }
        }

        byte[] decryptFullResponse(byte[] encryptedResponse, int expectedPlainLength, int status)
                throws GeneralSecurityException {
            if (key == null || iv == null || encryptedResponse == null
                    || expectedPlainLength < 0
                    || ((status >>> 8) != 0x91 && (status >>> 8) != 0x90)
                    || (status & 0xFF) != 0x00) return null;
            long requiredLength = (long) expectedPlainLength + 4L;
            int paddedLength = (int) (((requiredLength + 15L) / 16L) * 16L);
            if (paddedLength <= 0 || encryptedResponse.length != paddedLength
                    || (encryptedResponse.length & 15) != 0) return null;

            byte[] responseIv = iv.clone();
            byte[] decrypted = null;
            byte[] crcInput = null;
            byte[] expectedCrc = null;
            byte[] actualCrc = null;
            try {
                decrypted = aesCbc(false, key, responseIv, encryptedResponse);
                // EV1 AES CommMode.Full appends CRC32(data || SW2=0x00), little-endian
                // complemented as defined by the DESFire CRC32 procedure, then zero pads.
                crcInput = new byte[expectedPlainLength + 1];
                if (expectedPlainLength > 0) {
                    System.arraycopy(decrypted, 0, crcInput, 0, expectedPlainLength);
                }
                crcInput[expectedPlainLength] = (byte) status;
                expectedCrc = desfireCrc32(crcInput);
                actualCrc = Arrays.copyOfRange(decrypted, expectedPlainLength,
                        expectedPlainLength + 4);
                if (!constantTimeEquals(expectedCrc, actualCrc)) return null;
                for (int i = expectedPlainLength + 4; i < decrypted.length; i++) {
                    if (decrypted[i] != 0) return null;
                }
                clear(iv);
                iv = Arrays.copyOfRange(encryptedResponse,
                        encryptedResponse.length - 16, encryptedResponse.length);
                return Arrays.copyOf(decrypted, expectedPlainLength);
            } finally {
                clear(responseIv);
                clear(decrypted);
                clear(crcInput);
                clear(expectedCrc);
                clear(actualCrc);
            }
        }

        @Override public void close() {
            clear(key);
            clear(iv);
            key = null;
            iv = null;
        }
    }

    private static byte[] aesCmacWithIv(byte[] key, byte[] initialIv, byte[] message)
            throws GeneralSecurityException {
        if (key == null || key.length != 16 || initialIv == null || initialIv.length != 16
                || message == null) throw new GeneralSecurityException("Invalid chained CMAC input");
        byte[] l = aesEcbEncryptBlock(key, new byte[16]);
        byte[] k1 = cmacDouble(l);
        if ((l[0] & 0x80) != 0) k1[15] ^= (byte) 0x87;
        byte[] k2 = cmacDouble(k1);
        if ((k1[0] & 0x80) != 0) k2[15] ^= (byte) 0x87;
        int blockCount = Math.max(1, (message.length + 15) / 16);
        boolean completeLastBlock = message.length != 0 && (message.length % 16) == 0;
        byte[] lastBlock = new byte[16];
        int lastOffset = (blockCount - 1) * 16;
        int lastLength = message.length - lastOffset;
        if (lastLength > 0) System.arraycopy(message, lastOffset, lastBlock, 0, lastLength);
        if (completeLastBlock) {
            for (int i = 0; i < 16; i++) lastBlock[i] ^= k1[i];
        } else {
            lastBlock[lastLength] = (byte) 0x80;
            for (int i = 0; i < 16; i++) lastBlock[i] ^= k2[i];
        }
        byte[] state = initialIv.clone();
        byte[] block = new byte[16];
        byte[] encrypted = null;
        try {
            for (int index = 0; index < blockCount - 1; index++) {
                for (int j = 0; j < 16; j++) block[j] = (byte) (state[j] ^ message[index * 16 + j]);
                encrypted = aesEcbEncryptBlock(key, block);
                System.arraycopy(encrypted, 0, state, 0, 16);
                clear(encrypted);
                encrypted = null;
            }
            for (int j = 0; j < 16; j++) block[j] = (byte) (state[j] ^ lastBlock[j]);
            return aesEcbEncryptBlock(key, block);
        } finally {
            clear(l); clear(k1); clear(k2); clear(lastBlock); clear(state); clear(block); clear(encrypted);
        }
    }

    private static AuthenticationResult authenticateEv2First(IsoDep isoDep, byte[] key,
                                                                  int keyNumber, int fileId,
                                                                  int hardwareMajor, long deadlineNanos,
                                                                  byte[] requestedWriteData) {
        byte[] zeroIv = new byte[16];
        byte[] firstCommand = new byte[] {(byte) keyNumber, 0x00}; // LenCap=0: no PCDcap2 supplied.
        byte[] encryptedRndB = null;
        byte[] rndB = null;
        byte[] rndA = new byte[16];
        byte[] rotatedRndB = null;
        byte[] challenge = null;
        byte[] encryptedChallenge = null;
        byte[] encryptedResponse = null;
        byte[] plaintextResponse = null;
        byte[] rotatedRndA = null;
        byte[] transactionId = null;
        byte[] sessionEncKey = null;
        byte[] sessionMacKey = null;
        byte[] sv1 = null;
        byte[] sv2 = null;
        byte[] commandMacInput = null;
        byte[] commandMacFull = null;
        byte[] commandData = null;
        byte[] responseData = null;
        byte[] responseMacInput = null;
        byte[] responseMacFull = null;
        byte[] receivedResponseMac = null;
        byte[] fileData = null;
        try {
            Response first = exchange(isoDep, INS_AUTHENTICATE_EV2_FIRST, firstCommand, deadlineNanos);
            if (first.status != 0x91AF || first.data.length != 16) {
                int status = first.status;
                clear(first.data);
                return new AuthenticationResult(status == 0x91AE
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
            // EV2First uses a zero IV independently for each authentication cryptogram.
            encryptedChallenge = aesCbc(true, key, zeroIv, challenge);

            Response second = exchange(isoDep, INS_ADDITIONAL_FRAME, encryptedChallenge, deadlineNanos);
            if (second.status != 0x9100 || second.data.length != 32) {
                int status = second.status;
                clear(second.data);
                return new AuthenticationResult(status == 0x91AE
                        ? AuthenticationResult.AUTHENTICATION_REJECTED
                        : AuthenticationResult.CARD_RESPONSE_INVALID, status, hardwareMajor);
            }
            encryptedResponse = second.data;
            plaintextResponse = aesCbc(false, key, zeroIv, encryptedResponse);
            transactionId = Arrays.copyOfRange(plaintextResponse, 0, 4);
            rotatedRndA = rotateLeftOne(rndA);
            byte[] receivedRotatedRndA = Arrays.copyOfRange(plaintextResponse, 4, 20);
            boolean challengeVerified = constantTimeEquals(receivedRotatedRndA, rotatedRndA);
            clear(receivedRotatedRndA);
            if (!challengeVerified) {
                return new AuthenticationResult(AuthenticationResult.AUTHENTICATION_REJECTED,
                        second.status, hardwareMajor);
            }

            sv1 = deriveEv2SessionVector((byte) 0xA5, (byte) 0x5A, rndA, rndB);
            sv2 = deriveEv2SessionVector((byte) 0x5A, (byte) 0xA5, rndA, rndB);
            sessionEncKey = aesCmac(key, sv1);
            sessionMacKey = aesCmac(key, sv2);

            if (fileId < 0) {
                return new AuthenticationResult(AuthenticationResult.AUTHENTICATED_NO_FILE,
                        second.status, hardwareMajor, true, false, -1);
            }
            if (fileId > 31) {
                return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                        second.status, hardwareMajor, true, false, fileId);
            }

            // EV2 command MAC: Cmd || CmdCtr(LE=0) || TI || CmdHeader(file number).
            commandMacInput = new byte[] {
                    (byte) INS_GET_FILE_SETTINGS, 0x00, 0x00,
                    transactionId[0], transactionId[1], transactionId[2], transactionId[3],
                    (byte) fileId
            };
            commandMacFull = aesCmac(sessionMacKey, commandMacInput);
            byte[] commandMacTruncated = truncateEv2Mac(commandMacFull);
            commandData = new byte[1 + commandMacTruncated.length];
            commandData[0] = (byte) fileId;
            System.arraycopy(commandMacTruncated, 0, commandData, 1, commandMacTruncated.length);
            clear(commandMacTruncated);

            Response settings = exchange(isoDep, INS_GET_FILE_SETTINGS, commandData, deadlineNanos);
            if (settings.status != 0x9100 || settings.data.length < 14) {
                int status = settings.status;
                clear(settings.data);
                return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                        status, hardwareMajor, true, false, fileId);
            }
            int responsePayloadLength = settings.data.length - 8;
            responseData = Arrays.copyOfRange(settings.data, 0, responsePayloadLength);
            receivedResponseMac = Arrays.copyOfRange(settings.data, responsePayloadLength, settings.data.length);
            clear(settings.data);
            if (responseData.length < 6) {
                return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                        settings.status, hardwareMajor, true, false, fileId);
            }

            // The command counter advances after a valid command; this response uses CmdCtr=1.
            responseMacInput = buildEv2ResponseMacInput(settings.status, 1, transactionId, responseData);
            responseMacFull = aesCmac(sessionMacKey, responseMacInput);
            byte[] expectedResponseMac = truncateEv2Mac(responseMacFull);
            boolean macVerified = constantTimeEquals(expectedResponseMac, receivedResponseMac);
            clear(expectedResponseMac);
            if (!macVerified) {
                return new AuthenticationResult(AuthenticationResult.SECURE_MESSAGING_FAILED,
                        settings.status, hardwareMajor, true, false, fileId);
            }

            int fileType = responseData[0] & 0xFF;
            int communicationMode = responseData[1] & 0x03;

            // Never silently downgrade a requested write into a read of a Record, Value or
            // Transaction-MAC file. This entry point is deliberately limited to Data Files.
            if (requestedWriteData != null && fileType != 0 && fileType != 1) {
                return new AuthenticationResult(AuthenticationResult.FILE_WRITE_FAILED,
                        -1, hardwareMajor, true, true, fileId);
            }

            // Standard Data / Backup Data Files.
            if (fileType == 0 || fileType == 1) {
                if (responseData.length < 7) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                long fileSize = littleEndian24(responseData, 4);
                if (requestedWriteData != null) {
                    int readWriteAccess = (responseData[2] >>> 4) & 0x0F;
                    int readAccess = (responseData[3] >>> 4) & 0x0F;
                    int writeAccess = responseData[3] & 0x0F;
                    boolean canRead = readAccess == 0x0E || readWriteAccess == 0x0E
                            || readAccess == keyNumber || readWriteAccess == keyNumber;
                    boolean canWrite = writeAccess == 0x0E || readWriteAccess == 0x0E
                            || writeAccess == keyNumber || readWriteAccess == keyNumber;
                    if ((fileType != 0 && fileType != 1) || fileSize <= 0L
                            || requestedWriteData.length > MAX_DESFIRE_WRITE_BYTES
                            || requestedWriteData.length > fileSize
                            || (communicationMode != 1 && communicationMode != 3)
                            || !canRead || !canWrite) {
                        return new AuthenticationResult(AuthenticationResult.FILE_WRITE_FAILED,
                                -1, hardwareMajor, true, true, fileId);
                    }
                    FileWriteOutcome write = writeAndVerifyEv2DataFile(isoDep, fileId,
                            requestedWriteData, (int) fileSize, fileType == 1,
                            communicationMode, transactionId, sessionMacKey, sessionEncKey,
                            1, deadlineNanos);
                    if (!write.success) {
                        AuthenticationResult failed = new AuthenticationResult(
                                write.writeOutcomeUnverified ? AuthenticationResult.FILE_WRITE_UNVERIFIED
                                        : write.integrityFailure ? AuthenticationResult.SECURE_MESSAGING_FAILED
                                        : AuthenticationResult.FILE_WRITE_FAILED,
                                write.status, hardwareMajor, true, true, fileId);
                        failed.fileDataWriteRolledBack = write.rollbackVerified;
                        clear(write.readBack);
                        return failed;
                    }
                    AuthenticationResult written = new AuthenticationResult(
                            AuthenticationResult.SUCCESS, write.status, hardwareMajor,
                            true, true, fileId, write.readBack, requestedWriteData.length,
                            communicationMode, false);
                    written.fileDataWritten = true;
                    written.fileDataWriteVerified = true;
                    clear(write.readBack);
                    return written;
                }
                if ((communicationMode != 1 && communicationMode != 3) || fileSize <= 0L) {
                    return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                            hardwareMajor, true, true, fileId, null, Math.max(0L, fileSize),
                            communicationMode, false);
                }

                int bytesToRead = (int) Math.min(fileSize, (long) MAX_DESFIRE_READ_BYTES);
                FileReadOutcome read = readDataFile(isoDep, fileId, bytesToRead, communicationMode,
                        transactionId, sessionMacKey, sessionEncKey, 1, deadlineNanos);
                if (!read.success) {
                    clear(read.data);
                    int error = read.integrityFailure
                            ? AuthenticationResult.SECURE_MESSAGING_FAILED
                            : AuthenticationResult.FILE_READ_FAILED;
                    return new AuthenticationResult(error, read.status, hardwareMajor,
                            true, true, fileId, null, fileSize, communicationMode,
                            fileSize > bytesToRead);
                }
                fileData = read.data;
                return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                        hardwareMajor, true, true, fileId, fileData, fileSize,
                        communicationMode, fileSize > bytesToRead);
            }

            // Value Files (0x02) expose one signed 32-bit value. GetValue is read-only;
            // Credit, Debit and LimitedCredit are deliberately never issued here.
            if (fileType == 2) {
                if (responseData.length < 17) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                long lowerLimit = littleEndianSigned32(responseData, 4);
                long upperLimit = littleEndianSigned32(responseData, 8);
                long limitedCreditValue = littleEndianSigned32(responseData, 12);
                boolean limitedCreditEnabled = (responseData[16] & 0x01) != 0;
                if (lowerLimit > upperLimit) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                if (communicationMode != 1 && communicationMode != 3) {
                    return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                            hardwareMajor, true, true, fileId, null, 4L,
                            communicationMode, false, false, 0L, 0L, 0L,
                            true, Long.MIN_VALUE, lowerLimit, upperLimit, limitedCreditValue,
                            limitedCreditEnabled, (responseData[16] & 0x02) != 0);
                }

                FileReadOutcome read = readValueFile(isoDep, fileId, communicationMode,
                        transactionId, sessionMacKey, sessionEncKey, 1, deadlineNanos);
                if (!read.success || read.data == null || read.data.length != 4) {
                    clear(read.data);
                    int error = read.integrityFailure
                            ? AuthenticationResult.SECURE_MESSAGING_FAILED
                            : AuthenticationResult.FILE_READ_FAILED;
                    return new AuthenticationResult(error, read.status, hardwareMajor,
                            true, true, fileId);
                }
                long currentValue = littleEndianSigned32(read.data, 0);
                clear(read.data);
                if (currentValue < lowerLimit || currentValue > upperLimit) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                        hardwareMajor, true, true, fileId, null, 4L,
                        communicationMode, false, false, 0L, 0L, 0L,
                        true, currentValue, lowerLimit, upperLimit, limitedCreditValue,
                        limitedCreditEnabled, (responseData[16] & 0x02) != 0);
            }

            // Linear Record (0x03) and Cyclic Record (0x04) file settings contain:
            // RecordSize[3], MaxRecords[3], CurrentRecords[3], all little-endian.
            if (fileType == 3 || fileType == 4) {
                if (responseData.length < 13) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                long recordSize = littleEndian24(responseData, 4);
                long maxRecords = littleEndian24(responseData, 7);
                long currentRecords = littleEndian24(responseData, 10);
                if (recordSize <= 0L || maxRecords <= 0L || currentRecords > maxRecords) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                long totalFileBytes = recordSize * currentRecords;
                if ((communicationMode != 1 && communicationMode != 3) || currentRecords == 0L) {
                    return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                            hardwareMajor, true, true, fileId, null, totalFileBytes,
                            communicationMode, false, true, recordSize, 0L, currentRecords);
                }

                long maxRecordsByBytes = MAX_DESFIRE_READ_BYTES / recordSize;
                long recordsToReadLong = Math.min(currentRecords, maxRecordsByBytes);
                if (recordsToReadLong <= 0L || recordsToReadLong > 0xFFFFFFL) {
                    return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                            hardwareMajor, true, true, fileId, null, totalFileBytes,
                            communicationMode, currentRecords > 0L, true, recordSize, 0L, currentRecords);
                }
                int recordsToRead = (int) recordsToReadLong;
                FileReadOutcome read = readRecordsFile(isoDep, fileId, recordsToRead,
                        currentRecords, recordSize, communicationMode, transactionId,
                        sessionMacKey, sessionEncKey, 1, deadlineNanos);
                if (!read.success) {
                    clear(read.data);
                    int error = read.integrityFailure
                            ? AuthenticationResult.SECURE_MESSAGING_FAILED
                            : AuthenticationResult.FILE_READ_FAILED;
                    return new AuthenticationResult(error, read.status, hardwareMajor,
                            true, true, fileId, null, totalFileBytes, communicationMode,
                            currentRecords > recordsToRead, true, recordSize, 0L, currentRecords);
                }
                fileData = read.data;
                return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                        hardwareMajor, true, true, fileId, fileData, totalFileBytes,
                        communicationMode, currentRecords > recordsToRead, true,
                        recordSize, recordsToRead, currentRecords);
            }

            // Transaction MAC File (type 0x05): its 12-byte data area contains
            // TMC (4-byte unsigned little-endian) followed by TMV (8 bytes).
            // GetFileSettings is EV2-MAC protected above. The TMV is displayed as
            // stored evidence only; it is not recomputed without AppTransactionMACKey
            // and the complete transaction input (TMI).
            if (fileType == 5) {
                if (responseData.length < 6) {
                    return new AuthenticationResult(AuthenticationResult.CARD_RESPONSE_INVALID,
                            settings.status, hardwareMajor, true, true, fileId);
                }
                int fileOption = responseData[1] & 0xFF;
                boolean limitEnabled = (fileOption & 0x20) != 0;
                boolean excludeUnauthenticated = (fileOption & 0x10) != 0;
                int tmKeyOption = responseData[4] & 0xFF;
                int tmKeyType = tmKeyOption & 0x03;
                int tmKeyVersion = responseData[5] & 0xFF;
                int limitBytes = limitEnabled ? responseData.length - 6 : 0;
                long parsedTmcLimit = limitEnabled && (limitBytes == 2 || limitBytes == 4)
                        ? littleEndianUnsigned(responseData, 6, limitBytes) : -1L;
                boolean settingsValid = (fileOption & 0xCC) == 0
                        && (tmKeyOption & 0xFC) == 0 && tmKeyType == 2
                        && (limitEnabled
                            ? ((limitBytes == 2 || limitBytes == 4) && parsedTmcLimit > 0L)
                            : responseData.length == 6);
                long tmcLimit = settingsValid && limitEnabled ? parsedTmcLimit : -1L;

                byte[] tmacData = null;
                int tmacStatus = settings.status;
                boolean canRead = settingsValid && (communicationMode == 0
                        || communicationMode == 1 || communicationMode == 3);
                if (canRead) {
                    FileReadOutcome read;
                    if (communicationMode == 0) {
                        // Plain is a valid TMAC-file communication mode (common in
                        // NXP provisioning examples). It carries no per-file response MAC.
                        read = readPlainTmacFile(isoDep, fileId, 12, deadlineNanos);
                    } else {
                        read = readDataFile(isoDep, fileId, 12, communicationMode,
                                transactionId, sessionMacKey, sessionEncKey, 1, deadlineNanos);
                    }
                    tmacStatus = read.status;
                    if (!read.success || read.data == null || read.data.length != 12) {
                        clear(read.data);
                        AuthenticationResult failed = new AuthenticationResult(
                                read.integrityFailure ? AuthenticationResult.SECURE_MESSAGING_FAILED
                                        : AuthenticationResult.FILE_READ_FAILED,
                                read.status, hardwareMajor, true, true, fileId);
                        setTransactionMacMetadata(failed, settingsValid, limitEnabled,
                                excludeUnauthenticated, tmKeyType, tmKeyVersion,
                                (responseData[3] >>> 4) & 0x0F, responseData[3] & 0x0F,
                                (responseData[2] >>> 4) & 0x0F, responseData[2] & 0x0F,
                                tmcLimit, limitBytes);
                        return failed;
                    }
                    tmacData = read.data;
                }

                AuthenticationResult tmacResult = new AuthenticationResult(
                        AuthenticationResult.SUCCESS, tmacStatus, hardwareMajor,
                        true, true, fileId, tmacData, 12L, communicationMode, false);
                setTransactionMacMetadata(tmacResult, settingsValid, limitEnabled,
                        excludeUnauthenticated, tmKeyType, tmKeyVersion,
                        (responseData[3] >>> 4) & 0x0F, responseData[3] & 0x0F,
                        (responseData[2] >>> 4) & 0x0F, responseData[2] & 0x0F,
                        tmcLimit, limitBytes);
                clear(tmacData);
                return tmacResult;
            }

            return new AuthenticationResult(AuthenticationResult.SUCCESS, settings.status,
                    hardwareMajor, true, true, fileId, null, 0L, communicationMode, false);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new AuthenticationResult(AuthenticationResult.COMMUNICATION_FAILED,
                    -1, hardwareMajor, true, false, fileId);
        } finally {
            clear(zeroIv);
            clear(firstCommand);
            clear(encryptedRndB);
            clear(rndB);
            clear(rndA);
            clear(rotatedRndB);
            clear(challenge);
            clear(encryptedChallenge);
            clear(encryptedResponse);
            clear(plaintextResponse);
            clear(rotatedRndA);
            clear(transactionId);
            clear(sessionEncKey);
            clear(sessionMacKey);
            clear(sv1);
            clear(sv2);
            clear(commandMacInput);
            clear(commandMacFull);
            clear(commandData);
            clear(responseData);
            clear(responseMacInput);
            clear(responseMacFull);
            clear(receivedResponseMac);
            clear(fileData);
        }
    }

    private static void setTransactionMacMetadata(AuthenticationResult result,
                                                   boolean settingsValid,
                                                   boolean limitEnabled,
                                                   boolean excludeUnauthenticated,
                                                   int keyType, int keyVersion,
                                                   int readAccess, int writeAccess,
                                                   int readWriteAccess, int changeAccess,
                                                   long counterLimit, int counterLimitBytes) {
        result.transactionMacFile = true;
        result.transactionMacSettingsValid = settingsValid;
        result.transactionMacLimitEnabled = limitEnabled;
        result.transactionMacExcludeUnauthenticated = excludeUnauthenticated;
        result.transactionMacKeyType = keyType;
        result.transactionMacKeyVersion = keyVersion;
        result.transactionMacReadAccess = readAccess;
        result.transactionMacWriteAccess = writeAccess;
        result.transactionMacReadWriteAccess = readWriteAccess;
        result.transactionMacChangeAccess = changeAccess;
        result.transactionMacCounterLimit = counterLimit;
        result.transactionMacCounterLimitBytes = counterLimitBytes;
    }

    /** Reads the fixed 12-byte TMAC payload when its configured CommMode is Plain. */
    private static FileReadOutcome readPlainTmacFile(IsoDep isoDep, int fileId,
                                                      int bytesToRead, long deadlineNanos)
            throws IOException {
        if (fileId < 0 || fileId > 31 || bytesToRead != 12) {
            return new FileReadOutcome(null, -1, false, true);
        }
        byte[] commandHeader = new byte[7];
        commandHeader[0] = (byte) fileId;
        writeLittleEndian24(commandHeader, 1, 0);
        writeLittleEndian24(commandHeader, 4, bytesToRead);
        try {
            Chained response = exchangeChained(isoDep, INS_READ_DATA, commandHeader,
                    MAX_READ_CHAIN_FRAMES, bytesToRead, deadlineNanos);
            if (!response.complete || response.status != 0x9100) {
                clear(response.data);
                return new FileReadOutcome(null, response.status, false, false);
            }
            if (response.data == null || response.data.length != bytesToRead) {
                clear(response.data);
                return new FileReadOutcome(null, response.status, false, true);
            }
            return new FileReadOutcome(response.data, response.status, true, false);
        } finally {
            clear(commandHeader);
        }
    }

    private static FileReadOutcome readDataFile(IsoDep isoDep, int fileId, int bytesToRead,
                                                int communicationMode, byte[] transactionId,
                                                byte[] sessionMacKey, byte[] sessionEncKey,
                                                int initialCommandCounter, long deadlineNanos)
            throws IOException, GeneralSecurityException {
        if (fileId < 0 || fileId > 31 || bytesToRead < 0
                || bytesToRead > MAX_DESFIRE_READ_BYTES
                || (communicationMode != 1 && communicationMode != 3)
                || transactionId == null || transactionId.length != 4
                || sessionMacKey == null || sessionMacKey.length != 16
                || (communicationMode == 3 && (sessionEncKey == null || sessionEncKey.length != 16))
                || initialCommandCounter < 0 || initialCommandCounter >= 0xFFFF) {
            return new FileReadOutcome(null, -1, false, true);
        }
        byte[] output = new byte[bytesToRead];
        int written = 0;
        int commandCounter = initialCommandCounter;
        while (written < bytesToRead) {
            if (commandCounter < 0 || commandCounter >= 0xFFFF) {
                clear(output);
                return new FileReadOutcome(null, -1, false, true);
            }
            int chunkLength = Math.min(DESFIRE_READ_CHUNK_BYTES, bytesToRead - written);
            byte[] commandHeader = new byte[7];
            commandHeader[0] = (byte) fileId;
            writeLittleEndian24(commandHeader, 1, written);
            writeLittleEndian24(commandHeader, 4, chunkLength);
            byte[] commandMacInput = null;
            byte[] commandMacFull = null;
            byte[] commandMac = null;
            byte[] commandData = null;
            byte[] responsePayload = null;
            byte[] receivedMac = null;
            byte[] responseMacInput = null;
            byte[] responseMacFull = null;
            byte[] expectedMac = null;
            byte[] ivInput = null;
            byte[] responseIv = null;
            byte[] decrypted = null;
            byte[] plain = null;
            try {
                commandMacInput = buildEv2CommandMacInput(INS_READ_DATA, commandCounter,
                        transactionId, commandHeader, null);
                commandMacFull = aesCmac(sessionMacKey, commandMacInput);
                commandMac = truncateEv2Mac(commandMacFull);
                commandData = new byte[commandHeader.length + commandMac.length];
                System.arraycopy(commandHeader, 0, commandData, 0, commandHeader.length);
                System.arraycopy(commandMac, 0, commandData, commandHeader.length, commandMac.length);

                int protectedPayloadLimit = communicationMode == 3
                        ? iso9797Method2PaddedLength(chunkLength) : chunkLength;
                if (protectedPayloadLimit < 0) {
                    clear(output);
                    return new FileReadOutcome(null, -1, false, true);
                }
                Chained response = exchangeChained(isoDep, INS_READ_DATA, commandData,
                        MAX_READ_CHAIN_FRAMES, protectedPayloadLimit + 8, deadlineNanos);
                if (!response.complete || response.status != 0x9100) {
                    clear(response.data);
                    clear(output);
                    return new FileReadOutcome(null, response.status, false, false);
                }
                if (response.data.length < 8) {
                    clear(response.data);
                    clear(output);
                    return new FileReadOutcome(null, response.status, false, true);
                }
                int payloadLength = response.data.length - 8;
                responsePayload = Arrays.copyOfRange(response.data, 0, payloadLength);
                receivedMac = Arrays.copyOfRange(response.data, payloadLength, response.data.length);
                clear(response.data);

                // The response is authenticated with the incremented CmdCtr.
                int responseCounter = commandCounter + 1;
                responseMacInput = buildEv2ResponseMacInput(response.status, responseCounter,
                        transactionId, responsePayload);
                responseMacFull = aesCmac(sessionMacKey, responseMacInput);
                expectedMac = truncateEv2Mac(responseMacFull);
                if (!constantTimeEquals(expectedMac, receivedMac)) {
                    clear(output);
                    return new FileReadOutcome(null, response.status, false, true);
                }

                if (communicationMode == 3) {
                    // CommMode.Full encrypts response data with an IV derived from the new counter.
                    ivInput = buildEv2EncryptionIvInput((byte) 0x5A, (byte) 0xA5,
                            transactionId, responseCounter);
                    responseIv = aesEcbEncryptBlock(sessionEncKey, ivInput);
                    decrypted = aesCbc(false, sessionEncKey, responseIv, responsePayload);
                    plain = removeIso9797Method2Padding(decrypted);
                    if (plain == null || plain.length != chunkLength) {
                        clear(output);
                        return new FileReadOutcome(null, response.status, false, true);
                    }
                } else {
                    if (responsePayload.length != chunkLength) {
                        clear(output);
                        return new FileReadOutcome(null, response.status, false, true);
                    }
                    plain = responsePayload;
                }
                System.arraycopy(plain, 0, output, written, chunkLength);
                written += chunkLength;
                commandCounter = responseCounter;
            } finally {
                clear(commandHeader);
                clear(commandMacInput);
                clear(commandMacFull);
                clear(commandMac);
                clear(commandData);
                clear(responsePayload);
                clear(receivedMac);
                clear(responseMacInput);
                clear(responseMacFull);
                clear(expectedMac);
                clear(ivInput);
                clear(responseIv);
                clear(decrypted);
                if (communicationMode == 3) clear(plain);
            }
        }
        return new FileReadOutcome(output, 0x9100, true, false);
    }

    /**
     * Reads one DESFire Value File with EV2 Secure Messaging. The four-byte signed value is
     * returned only after verifying the response MAC. Full mode authenticates the ciphertext
     * first, then decrypts and validates ISO/IEC 7816 method-2 padding.
     */
    private static FileReadOutcome readValueFile(IsoDep isoDep, int fileId,
                                                  int communicationMode,
                                                  byte[] transactionId, byte[] sessionMacKey,
                                                  byte[] sessionEncKey, int commandCounter,
                                                  long deadlineNanos)
            throws IOException, GeneralSecurityException {
        if (fileId < 0 || fileId > 31
                || (communicationMode != 1 && communicationMode != 3)
                || transactionId == null || transactionId.length != 4
                || sessionMacKey == null || sessionMacKey.length != 16
                || (communicationMode == 3 && (sessionEncKey == null || sessionEncKey.length != 16))
                || commandCounter < 0 || commandCounter >= 0xFFFF) {
            return new FileReadOutcome(null, -1, false, true);
        }

        byte[] commandHeader = new byte[] {(byte) fileId};
        byte[] commandMacInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] commandData = null;
        byte[] responseData = null;
        byte[] responsePayload = null;
        byte[] receivedMac = null;
        byte[] responseMacInput = null;
        byte[] responseMacFull = null;
        byte[] expectedMac = null;
        byte[] ivInput = null;
        byte[] responseIv = null;
        byte[] decrypted = null;
        byte[] plain = null;
        try {
            commandMacInput = buildEv2CommandMacInput(INS_GET_VALUE, commandCounter,
                    transactionId, commandHeader, null);
            commandMacFull = aesCmac(sessionMacKey, commandMacInput);
            commandMac = truncateEv2Mac(commandMacFull);
            commandData = new byte[commandHeader.length + commandMac.length];
            System.arraycopy(commandHeader, 0, commandData, 0, commandHeader.length);
            System.arraycopy(commandMac, 0, commandData, commandHeader.length, commandMac.length);

            Response response = exchange(isoDep, INS_GET_VALUE, commandData, deadlineNanos);
            if (response.status != 0x9100) {
                clear(response.data);
                return new FileReadOutcome(null, response.status, false, false);
            }
            responseData = response.data;
            int expectedPayloadLength = communicationMode == 3 ? 16 : 4;
            if (responseData.length != expectedPayloadLength + 8) {
                return new FileReadOutcome(null, response.status, false, true);
            }
            responsePayload = Arrays.copyOfRange(responseData, 0, expectedPayloadLength);
            receivedMac = Arrays.copyOfRange(responseData, expectedPayloadLength, responseData.length);
            clear(responseData);
            responseData = null;

            int responseCounter = commandCounter + 1;
            responseMacInput = buildEv2ResponseMacInput(response.status, responseCounter,
                    transactionId, responsePayload);
            responseMacFull = aesCmac(sessionMacKey, responseMacInput);
            expectedMac = truncateEv2Mac(responseMacFull);
            if (!constantTimeEquals(expectedMac, receivedMac)) {
                return new FileReadOutcome(null, response.status, false, true);
            }

            if (communicationMode == 3) {
                ivInput = buildEv2EncryptionIvInput((byte) 0x5A, (byte) 0xA5,
                        transactionId, responseCounter);
                responseIv = aesEcbEncryptBlock(sessionEncKey, ivInput);
                decrypted = aesCbc(false, sessionEncKey, responseIv, responsePayload);
                plain = removeIso9797Method2Padding(decrypted);
                if (plain == null || plain.length != 4) {
                    return new FileReadOutcome(null, response.status, false, true);
                }
            } else {
                if (responsePayload.length != 4) {
                    return new FileReadOutcome(null, response.status, false, true);
                }
                plain = responsePayload;
            }
            byte[] accepted = Arrays.copyOf(plain, 4);
            return new FileReadOutcome(accepted, response.status, true, false);
        } finally {
            clear(commandHeader);
            clear(commandMacInput);
            clear(commandMacFull);
            clear(commandMac);
            clear(commandData);
            clear(responseData);
            clear(responsePayload);
            clear(receivedMac);
            clear(responseMacInput);
            clear(responseMacFull);
            clear(expectedMac);
            clear(ivInput);
            clear(responseIv);
            clear(decrypted);
            if (communicationMode == 3) clear(plain);
        }
    }

    /**
     * Reads the newest bounded set of complete records. RecordNo=0 addresses the latest
     * record; the card returns the requested set in chronological order. A zero RecordCount
     * is used when the bounded set includes every current record, as specified by NXP.
     */
    private static FileReadOutcome readRecordsFile(IsoDep isoDep, int fileId,
                                                    int recordsToRead, long totalRecords,
                                                    long recordSize, int communicationMode,
                                                    byte[] transactionId, byte[] sessionMacKey,
                                                    byte[] sessionEncKey, int initialCommandCounter,
                                                    long deadlineNanos)
            throws IOException, GeneralSecurityException {
        long expectedBytesLong = recordSize * (long) recordsToRead;
        if (fileId < 0 || fileId > 31 || recordsToRead <= 0
                || recordsToRead > totalRecords || recordSize <= 0L
                || expectedBytesLong <= 0L || expectedBytesLong > MAX_DESFIRE_READ_BYTES
                || (communicationMode != 1 && communicationMode != 3)
                || transactionId == null || transactionId.length != 4
                || sessionMacKey == null || sessionMacKey.length != 16
                || (communicationMode == 3 && (sessionEncKey == null || sessionEncKey.length != 16))) {
            return new FileReadOutcome(null, -1, false, true);
        }
        int expectedBytes = (int) expectedBytesLong;
        int commandCounter = initialCommandCounter;
        if (commandCounter < 0 || commandCounter >= 0xFFFF) {
            return new FileReadOutcome(null, -1, false, true);
        }

        byte[] output = null;
        byte[] commandHeader = new byte[7];
        byte[] commandMacInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] commandData = null;
        byte[] responseData = null;
        byte[] responsePayload = null;
        byte[] receivedMac = null;
        byte[] responseMacInput = null;
        byte[] responseMacFull = null;
        byte[] expectedMac = null;
        byte[] ivInput = null;
        byte[] responseIv = null;
        byte[] decrypted = null;
        byte[] plain = null;
        try {
            output = new byte[expectedBytes];
            commandHeader[0] = (byte) fileId;
            // RecNo=0 selects the latest record. If the selected set is the complete
            // current file, RecCount=0 requests all records; otherwise request an explicit
            // count so the response cannot exceed the 1024-byte safety ceiling.
            int wireRecordCount = recordsToRead == totalRecords ? 0 : recordsToRead;
            writeLittleEndian24(commandHeader, 1, 0);
            writeLittleEndian24(commandHeader, 4, wireRecordCount);

            commandMacInput = buildEv2CommandMacInput(INS_READ_RECORDS, commandCounter,
                    transactionId, commandHeader, null);
            commandMacFull = aesCmac(sessionMacKey, commandMacInput);
            commandMac = truncateEv2Mac(commandMacFull);
            commandData = new byte[commandHeader.length + commandMac.length];
            System.arraycopy(commandHeader, 0, commandData, 0, commandHeader.length);
            System.arraycopy(commandMac, 0, commandData, commandHeader.length, commandMac.length);

            int protectedPayloadLimit = communicationMode == 3
                    ? iso9797Method2PaddedLength(expectedBytes) : expectedBytes;
            if (protectedPayloadLimit < 0 || protectedPayloadLimit > MAX_CHAINED_RESPONSE_BYTES - 8) {
                clear(output);
                output = null;
                return new FileReadOutcome(null, -1, false, true);
            }
            Chained response = exchangeChained(isoDep, INS_READ_RECORDS, commandData,
                    MAX_READ_CHAIN_FRAMES, protectedPayloadLimit + 8, deadlineNanos);
            if (!response.complete || response.status != 0x9100) {
                clear(response.data);
                clear(output);
                output = null;
                return new FileReadOutcome(null, response.status, false, false);
            }
            responseData = response.data;
            if (responseData.length < 8) {
                clear(output);
                output = null;
                return new FileReadOutcome(null, response.status, false, true);
            }

            int payloadLength = responseData.length - 8;
            responsePayload = Arrays.copyOfRange(responseData, 0, payloadLength);
            receivedMac = Arrays.copyOfRange(responseData, payloadLength, responseData.length);
            clear(responseData);
            responseData = null;

            // In CommMode.Full the response MAC covers the encrypted response bytes.
            int responseCounter = commandCounter + 1;
            responseMacInput = buildEv2ResponseMacInput(0x9100, responseCounter,
                    transactionId, responsePayload);
            responseMacFull = aesCmac(sessionMacKey, responseMacInput);
            expectedMac = truncateEv2Mac(responseMacFull);
            if (!constantTimeEquals(expectedMac, receivedMac)) {
                clear(output);
                output = null;
                return new FileReadOutcome(null, 0x9100, false, true);
            }

            if (communicationMode == 3) {
                ivInput = buildEv2EncryptionIvInput((byte) 0x5A, (byte) 0xA5,
                        transactionId, responseCounter);
                responseIv = aesEcbEncryptBlock(sessionEncKey, ivInput);
                decrypted = aesCbc(false, sessionEncKey, responseIv, responsePayload);
                plain = removeIso9797Method2Padding(decrypted);
                if (plain == null || plain.length != expectedBytes) {
                    clear(output);
                    output = null;
                    return new FileReadOutcome(null, 0x9100, false, true);
                }
            } else {
                if (responsePayload.length != expectedBytes) {
                    clear(output);
                    output = null;
                    return new FileReadOutcome(null, 0x9100, false, true);
                }
                plain = responsePayload;
            }

            System.arraycopy(plain, 0, output, 0, expectedBytes);
            byte[] accepted = output;
            output = null;
            return new FileReadOutcome(accepted, 0x9100, true, false);
        } finally {
            clear(output);
            clear(commandHeader);
            clear(commandMacInput);
            clear(commandMacFull);
            clear(commandMac);
            clear(commandData);
            clear(responseData);
            clear(responsePayload);
            clear(receivedMac);
            clear(responseMacInput);
            clear(responseMacFull);
            clear(expectedMac);
            clear(ivInput);
            clear(responseIv);
            clear(decrypted);
            if (communicationMode == 3) clear(plain);
        }
    }

    /**
     * Execute CommitTransaction in an existing EV2First secure-messaging session.
     * The caller must have selected the target application and must pass its current CmdCtr.
     * This method deliberately does not open a card session or select an application: doing
     * either here would reset the transaction being committed. The caller must also ensure
     * that preceding data-management commands belong to this same live ISO-DEP session.
     */
    static TransactionCommandOutcome commitTransactionEv2(IsoDep isoDep, byte[] transactionId,
                                                            byte[] sessionMacKey, int commandCounter,
                                                            boolean returnTransactionMac,
                                                            long deadlineNanos) {
        return executeTransactionCommandEv2(isoDep, INS_COMMIT_TRANSACTION, transactionId,
                sessionMacKey, commandCounter, returnTransactionMac, deadlineNanos);
    }

    /**
     * Execute AbortTransaction in an existing EV2First secure-messaging session.
     * This discards pending backup-file changes and any in-progress TMAC calculation.
     */
    static TransactionCommandOutcome abortTransactionEv2(IsoDep isoDep, byte[] transactionId,
                                                           byte[] sessionMacKey, int commandCounter,
                                                           long deadlineNanos) {
        return executeTransactionCommandEv2(isoDep, INS_ABORT_TRANSACTION, transactionId,
                sessionMacKey, commandCounter, false, deadlineNanos);
    }

    private static TransactionCommandOutcome executeTransactionCommandEv2(
            IsoDep isoDep, int command, byte[] transactionId, byte[] sessionMacKey,
            int commandCounter, boolean returnTransactionMac, long deadlineNanos) {
        byte[] commandHeader = null;
        byte[] commandMacInput = null;
        byte[] commandMacFull = null;
        byte[] commandMac = null;
        byte[] commandData = null;
        byte[] responseData = null;
        byte[] responseMacInput = null;
        byte[] responseMacFull = null;
        byte[] expectedResponseMac = null;
        byte[] responsePayload = null;
        byte[] transactionMacValue = null;
        try {
            if (isoDep == null || transactionId == null || transactionId.length != 4
                    || sessionMacKey == null || sessionMacKey.length != 16
                    || commandCounter < 0 || commandCounter >= 0xFFFF
                    || (command != INS_COMMIT_TRANSACTION && command != INS_ABORT_TRANSACTION)
                    || (command == INS_ABORT_TRANSACTION && returnTransactionMac)) {
                return new TransactionCommandOutcome(command, -1, false, false,
                        false, -1, -1L, null);
            }

            // CommitTransaction's Option byte is present only when requesting TMC/TMV.
            // With no request, Lc is absent (the EV2 CMAC is still sent as command data).
            // AbortTransaction has no command header.
            commandHeader = command == INS_COMMIT_TRANSACTION && returnTransactionMac
                    ? new byte[] {0x01} : new byte[0];
            commandMacInput = buildEv2CommandMacInput(command, commandCounter,
                    transactionId, commandHeader, null);
            commandMacFull = aesCmac(sessionMacKey, commandMacInput);
            commandMac = truncateEv2Mac(commandMacFull);
            commandData = new byte[commandHeader.length + commandMac.length];
            if (commandHeader.length > 0) {
                System.arraycopy(commandHeader, 0, commandData, 0, commandHeader.length);
            }
            System.arraycopy(commandMac, 0, commandData, commandHeader.length, commandMac.length);

            Response response = exchange(isoDep, command, commandData, deadlineNanos);
            responseData = response.data;
            if (response.status == SW_NO_CHANGES) {
                // NO_CHANGES is a valid card response, not a successful commit/abort. Do not
                // claim a response MAC was verified unless the card returned one and it passed.
                return new TransactionCommandOutcome(command, response.status, false,
                        responseData.length == 0, false, -1, -1L, null);
            }
            if (response.status != 0x9100) {
                return new TransactionCommandOutcome(command, response.status, false,
                        false, false, -1, -1L, null);
            }

            int expectedPayloadLength = command == INS_COMMIT_TRANSACTION && returnTransactionMac
                    ? 12 : 0;
            if (responseData.length != expectedPayloadLength + 8) {
                return new TransactionCommandOutcome(command, response.status, false,
                        false, false, -1, -1L, null);
            }
            responsePayload = Arrays.copyOfRange(responseData, 0, expectedPayloadLength);
            byte[] receivedMac = Arrays.copyOfRange(responseData, expectedPayloadLength,
                    responseData.length);
            responseMacInput = buildEv2ResponseMacInput(response.status, commandCounter + 1,
                    transactionId, responsePayload);
            responseMacFull = aesCmac(sessionMacKey, responseMacInput);
            expectedResponseMac = truncateEv2Mac(responseMacFull);
            boolean verified = constantTimeEquals(expectedResponseMac, receivedMac);
            clear(receivedMac);
            if (!verified) {
                return new TransactionCommandOutcome(command, response.status, false,
                        false, false, -1, -1L, null);
            }

            long tmc = -1L;
            if (expectedPayloadLength == 12) {
                tmc = littleEndianUnsigned(responsePayload, 0, 4);
                transactionMacValue = Arrays.copyOfRange(responsePayload, 4, 12);
            }
            return new TransactionCommandOutcome(command, response.status, true,
                    false, true, commandCounter + 1, tmc, transactionMacValue);
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            return new TransactionCommandOutcome(command, -1, false, false,
                    false, -1, -1L, null);
        } finally {
            clear(commandHeader);
            clear(commandMacInput);
            clear(commandMacFull);
            clear(commandMac);
            clear(commandData);
            clear(responseData);
            clear(responseMacInput);
            clear(responseMacFull);
            clear(expectedResponseMac);
            clear(responsePayload);
            clear(transactionMacValue);
        }
    }

    /**
     * Compare two independently read TMC snapshots. This reports only counter movement;
     * it cannot tell whether an unchanged counter represents an abort, no changes, or a
     * transaction which was not covered by the same TMAC application/configuration.
     */
    static int compareTransactionCounters(long previousCounter, long currentCounter) {
        if (previousCounter < 0L || previousCounter > 0xFFFFFFFFL
                || currentCounter < 0L || currentCounter > 0xFFFFFFFFL) return 0;
        if (currentCounter > previousCounter) return 1; // At least one successful TMAC commit.
        if (currentCounter == previousCounter) return 2; // No increase observed.
        return 3; // Counter reset, wrap, different application/card, or changed baseline.
    }

    private static byte[] buildEv2CommandMacInput(int command, int counter, byte[] transactionId,
                                                   byte[] commandHeader, byte[] commandData) {
        int dataLength = commandData == null ? 0 : commandData.length;
        byte[] input = new byte[1 + 2 + 4 + commandHeader.length + dataLength];
        input[0] = (byte) command;
        input[1] = (byte) counter;
        input[2] = (byte) (counter >>> 8);
        System.arraycopy(transactionId, 0, input, 3, 4);
        System.arraycopy(commandHeader, 0, input, 7, commandHeader.length);
        if (dataLength > 0) System.arraycopy(commandData, 0, input, 7 + commandHeader.length, dataLength);
        return input;
    }

    private static byte[] buildEv2ResponseMacInput(int status, int counter, byte[] transactionId,
                                                   byte[] responseData) {
        int dataLength = responseData == null ? 0 : responseData.length;
        byte[] input = new byte[1 + 2 + 4 + dataLength];
        input[0] = (byte) (status & 0xFF); // DESFire response code is SW2.
        input[1] = (byte) counter;
        input[2] = (byte) (counter >>> 8);
        System.arraycopy(transactionId, 0, input, 3, 4);
        if (dataLength > 0) System.arraycopy(responseData, 0, input, 7, dataLength);
        return input;
    }

    private static byte[] buildEv2EncryptionIvInput(byte label0, byte label1,
                                                    byte[] transactionId, int counter) {
        byte[] input = new byte[16];
        input[0] = label0;
        input[1] = label1;
        System.arraycopy(transactionId, 0, input, 2, 4);
        input[6] = (byte) counter;
        input[7] = (byte) (counter >>> 8);
        return input;
    }

    private static int iso9797Method2PaddedLength(int plainLength) {
        if (plainLength < 0) return -1;
        long padded = ((long) plainLength / 16L + 1L) * 16L;
        return padded > Integer.MAX_VALUE ? -1 : (int) padded;
    }

    private static byte[] removeIso9797Method2Padding(byte[] padded) {
        if (padded == null || padded.length == 0 || (padded.length & 15) != 0) return null;
        int index = padded.length - 1;
        while (index >= 0 && padded[index] == 0) index--;
        if (index < 0 || (padded[index] & 0xFF) != 0x80) return null;
        return Arrays.copyOf(padded, index);
    }

    private static void writeLittleEndian24(byte[] target, int offset, int value) {
        target[offset] = (byte) value;
        target[offset + 1] = (byte) (value >>> 8);
        target[offset + 2] = (byte) (value >>> 16);
    }

    private static byte[] deriveEv2SessionVector(byte prefix0, byte prefix1, byte[] rndA, byte[] rndB) {
        byte[] vector = new byte[32];
        vector[0] = prefix0;
        vector[1] = prefix1;
        vector[2] = 0x00;
        vector[3] = 0x01;
        vector[4] = 0x00;
        vector[5] = (byte) 0x80;
        System.arraycopy(rndA, 0, vector, 6, 2);
        for (int i = 0; i < 6; i++) vector[8 + i] = (byte) (rndA[2 + i] ^ rndB[i]);
        System.arraycopy(rndB, 6, vector, 14, 10);
        System.arraycopy(rndA, 8, vector, 24, 8);
        return vector;
    }

    private static byte[] aesCmac(byte[] key, byte[] message) throws GeneralSecurityException {
        if (key == null || key.length != 16 || message == null) {
            throw new GeneralSecurityException("Invalid AES-CMAC input");
        }
        byte[] zero = new byte[16];
        byte[] l = aesEcbEncryptBlock(key, zero);
        byte[] k1 = cmacDouble(l);
        if ((l[0] & 0x80) != 0) k1[15] ^= (byte) 0x87;
        byte[] k2 = cmacDouble(k1);
        if ((k1[0] & 0x80) != 0) k2[15] ^= (byte) 0x87;

        int blockCount = Math.max(1, (message.length + 15) / 16);
        boolean completeLastBlock = message.length != 0 && (message.length % 16) == 0;
        byte[] lastBlock = new byte[16];
        int lastOffset = (blockCount - 1) * 16;
        int lastLength = message.length - lastOffset;
        if (lastLength > 0) System.arraycopy(message, lastOffset, lastBlock, 0, lastLength);
        if (completeLastBlock) {
            for (int i = 0; i < 16; i++) lastBlock[i] ^= k1[i];
        } else {
            lastBlock[lastLength] = (byte) 0x80;
            for (int i = 0; i < 16; i++) lastBlock[i] ^= k2[i];
        }

        byte[] state = new byte[16];
        byte[] block = new byte[16];
        byte[] encrypted = null;
        try {
            for (int index = 0; index < blockCount - 1; index++) {
                for (int j = 0; j < 16; j++) block[j] = (byte) (state[j] ^ message[index * 16 + j]);
                encrypted = aesEcbEncryptBlock(key, block);
                System.arraycopy(encrypted, 0, state, 0, 16);
                clear(encrypted);
                encrypted = null;
            }
            for (int j = 0; j < 16; j++) block[j] = (byte) (state[j] ^ lastBlock[j]);
            return aesEcbEncryptBlock(key, block);
        } finally {
            clear(zero);
            clear(l);
            clear(k1);
            clear(k2);
            clear(lastBlock);
            clear(state);
            clear(block);
            clear(encrypted);
        }
    }

    private static byte[] aesEcbEncryptBlock(byte[] key, byte[] input) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/ECB/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        return cipher.doFinal(input);
    }

    private static byte[] cmacDouble(byte[] block) {
        byte[] result = new byte[16];
        int carry = 0;
        for (int i = 15; i >= 0; i--) {
            int value = block[i] & 0xFF;
            result[i] = (byte) ((value << 1) | carry);
            carry = (value >>> 7) & 0x01;
        }
        return result;
    }

    private static byte[] truncateEv2Mac(byte[] fullMac) {
        if (fullMac == null || fullMac.length != 16) {
            throw new IllegalArgumentException("EV2 CMAC must be exactly 16 bytes");
        }
        byte[] truncated = new byte[8];
        for (int i = 0; i < 8; i++) truncated[i] = fullMac[i * 2 + 1];
        return truncated;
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

    /**
     * Exchanges a DESFire command that may return application-level 91AF additional frames.
     * This is separate from ISO/IEC 14443-4 block chaining: Android's IsoDep.transceive()
     * owns the lower-level RF block exchange, while this method issues the DESFire AF APDU
     * only when the card's final status byte is 0xAF. Secure Messaging is checked by the
     * calling command handler only after all response data frames have been reassembled.
     *
     * On every incomplete/error path the accumulated response is erased and an empty payload
     * is returned. Each caller supplies the maximum response size implied by that command.
     */
    private static Chained exchangeChained(IsoDep isoDep, int command, byte[] data,
                                            int maxFrames, int maxResponseBytes,
                                            long deadlineNanos) throws IOException {
        if (isoDep == null || command < 0 || command > 0xFF
                || maxFrames < 1 || maxFrames > MAX_READ_CHAIN_FRAMES
                || maxResponseBytes < 0 || maxResponseBytes > MAX_CHAINED_RESPONSE_BYTES) {
            return new Chained(new byte[0], -1, false);
        }

        Response first = exchange(isoDep, command, data, deadlineNanos);
        int status = first.status;
        if (status != 0x91AF && status != 0x9100) {
            clear(first.data);
            return new Chained(new byte[0], status, false);
        }

        byte[] aggregate = first.data;
        try {
            if (aggregate.length > maxResponseBytes) {
                clear(aggregate);
                return new Chained(new byte[0], status, false);
            }

            int frames = 1;
            while (status == 0x91AF) {
                if (frames >= maxFrames) {
                    clear(aggregate);
                    return new Chained(new byte[0], status, false);
                }

                Response next = exchange(isoDep, INS_ADDITIONAL_FRAME, null, deadlineNanos);
                status = next.status;
                if (status != 0x91AF && status != 0x9100) {
                    clear(aggregate);
                    clear(next.data);
                    return new Chained(new byte[0], status, false);
                }
                if (next.data.length > maxResponseBytes - aggregate.length) {
                    clear(aggregate);
                    clear(next.data);
                    return new Chained(new byte[0], status, false);
                }

                aggregate = concat(aggregate, next.data);
                frames++;
            }

            return new Chained(aggregate, status, true);
        } catch (IOException | RuntimeException failure) {
            clear(aggregate);
            throw failure;
        }
    }

    private static Response exchange(IsoDep isoDep, int command, byte[] data,
                                     long deadlineNanos) throws IOException {
        if (isoDep == null || command < 0 || command > 0xFF) {
            throw new IOException("Invalid DESFire APDU command");
        }
        int length = data == null ? 0 : data.length;
        // This implementation intentionally emits short ISO/IEC 7816-4 wrapped APDUs.
        // Reject rather than truncate Lc if a future caller supplies an oversized payload.
        if (length > 0xFF) throw new IOException("DESFire short APDU data exceeds 255 bytes");

        byte[] apdu = length == 0 ? new byte[5] : new byte[6 + length];
        byte[] raw = null;
        try {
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

            int maxTransceiveLength = isoDep.getMaxTransceiveLength();
            if (maxTransceiveLength > 0 && apdu.length > maxTransceiveLength) {
                throw new IOException("DESFire APDU exceeds this NFC device transceive limit");
            }
            isoDep.setTimeout(remainingTimeoutMillis(deadlineNanos));
            raw = isoDep.transceive(apdu);
            if (raw == null || raw.length < 2
                    || raw.length - 2 > MAX_CHAINED_RESPONSE_BYTES) {
                return new Response(new byte[0], -1);
            }
            int status = ((raw[raw.length - 2] & 0xFF) << 8)
                    | (raw[raw.length - 1] & 0xFF);
            byte[] payload = Arrays.copyOf(raw, raw.length - 2);
            return new Response(payload, status);
        } finally {
            clear(apdu);
            clear(raw);
        }
    }

    /**
     * MIFARE Plus generation is encoded in GetVersion byte 4. NXP AN10833 lists
     * 0x11 for EV1, 0x22 for EV2, and 0x33 for EV3; unknown values are
     * deliberately not guessed. Product-family validation is performed separately.
     */
    static int mifarePlusGeneration(int hardwareMajor) {
        if (hardwareMajor == 0x11) return 1;
        if (hardwareMajor == 0x22) return 2;
        if (hardwareMajor == 0x33) return 3;
        return 0;
    }

    /**
     * MIFARE Plus GetVersion storage-size codes documented for 2 kB and 4 kB
     * products. Other values remain unknown rather than being extrapolated.
     */
    static int mifarePlusStorageBytes(int storageCode) {
        if (storageCode == 0x16) return 2048;
        if (storageCode == 0x18) return 4096;
        return -1;
    }

    /**
     * Returns the DESFire generation encoded by the low nibble of GetVersion byte 4
     * (HWMajorVersion), or 0 when the generation is not covered by this reader profile.
     *
     * NXP AN10833 Rev. 3.9 describes the DESFire generation suffixes as 0xy1 (EV1),
     * 0xy2 (EV2), and 0xy3 (EV3). Checking the suffix, rather than three hard-coded
     * whole-byte values, covers the published EV1/EV2/EV3 variants such as 0x01,
     * 0x12, 0x22, 0x42, 0x33 and 0x43. Product-family validation is always performed
     * separately from this helper; e.g. MIFARE Plus is not routed through this logic.
     */
    static int desfireGeneration(int hardwareMajor) {
        if (hardwareMajor < 0 || hardwareMajor > 0xFF) return 0;
        switch (hardwareMajor & 0x0F) {
            case 0x01: return 1;
            case 0x02: return 2;
            case 0x03: return 3;
            default: return 0;
        }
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

    private static long littleEndianUnsigned(byte[] bytes, int offset, int length) {
        if (bytes == null || offset < 0 || (length != 2 && length != 4)
                || offset + length > bytes.length) return -1L;
        long value = 0L;
        for (int i = 0; i < length; i++) value |= (bytes[offset + i] & 0xFFL) << (8 * i);
        return value;
    }

    private static long littleEndianSigned32(byte[] bytes, int offset) {
        if (bytes == null || offset < 0 || offset + 3 >= bytes.length) return Long.MIN_VALUE;
        return (bytes[offset] & 0xFFL) | ((bytes[offset + 1] & 0xFFL) << 8)
                | ((bytes[offset + 2] & 0xFFL) << 16) | ((long) bytes[offset + 3] << 24);
    }
}
