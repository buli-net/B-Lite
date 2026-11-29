package wallet.nfc;

import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.NfcF;
import android.nfc.tech.NfcV;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MenuItem;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** User-confirmed, one-unit raw memory editor for supported NFC-A/Type-2, Classic, F and V tags. */
public final class NfcMemoryEditorActivity extends BaseActivity implements NfcAdapter.ReaderCallback {
    private enum Action { NONE, INSPECT, READ, WRITE, ERASE }

    private NfcAdapter adapter;
    private final Handler pendingHandler = new Handler(Looper.getMainLooper());
    private final Runnable pendingExpiry = () -> {
        clearPending();
        if (statusView != null) statusView.setText(R.string.nfc_memory_request_expired);
    };
    private TextView statusView;
    private TextView tagView;
    private TextView outputView;
    private EditText addressInput;
    private EditText dataInput;
    private EditText credentialInput;
    private EditText serviceCodeInput;
    private Spinner keyTypeSpinner;

    private volatile Action pendingAction = Action.NONE;
    private volatile int pendingAddress;
    private volatile byte[] pendingData;
    private volatile String pendingCredential;
    private volatile String pendingServiceCode;
    private volatile boolean pendingKeyB;

    @Override protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nfc_memory_editor);
        Toolbar toolbar = findViewById(R.id.toolbar_nfc_memory);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.nfc_memory_title);
        }
        statusView = findViewById(R.id.nfc_memory_status);
        tagView = findViewById(R.id.nfc_memory_tag);
        outputView = findViewById(R.id.nfc_memory_output);
        addressInput = findViewById(R.id.nfc_memory_address);
        dataInput = findViewById(R.id.nfc_memory_data);
        credentialInput = findViewById(R.id.nfc_memory_credential);
        serviceCodeInput = findViewById(R.id.nfc_memory_service_code);
        keyTypeSpinner = findViewById(R.id.nfc_memory_key_type);
        ArrayAdapter<String> keyTypeAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                getResources().getStringArray(R.array.nfc_memory_key_types));
        keyTypeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        keyTypeSpinner.setAdapter(keyTypeAdapter);

        findViewById(R.id.nfc_memory_scan).setOnClickListener(v -> arm(Action.INSPECT));
        findViewById(R.id.nfc_memory_read).setOnClickListener(v -> arm(Action.READ));
        findViewById(R.id.nfc_memory_write).setOnClickListener(v -> confirmWrite(false));
        findViewById(R.id.nfc_memory_erase).setOnClickListener(v -> confirmWrite(true));
        findViewById(R.id.nfc_memory_format).setOnClickListener(v ->
                startActivity(new android.content.Intent(this, NfcSecurityActivity.class)));

        adapter = NfcAdapter.getDefaultAdapter(this);
        if (adapter == null) {
            statusView.setText(R.string.nfc_memory_unsupported);
            setButtonsEnabled(false);
        } else if (!adapter.isEnabled()) {
            statusView.setText(R.string.nfc_memory_disabled);
            setButtonsEnabled(false);
        }
    }

    private void setButtonsEnabled(boolean enabled) {
        findViewById(R.id.nfc_memory_scan).setEnabled(enabled);
        findViewById(R.id.nfc_memory_read).setEnabled(enabled);
        findViewById(R.id.nfc_memory_write).setEnabled(enabled);
        findViewById(R.id.nfc_memory_erase).setEnabled(enabled);
        findViewById(R.id.nfc_memory_format).setEnabled(enabled);
    }

    private void confirmWrite(boolean erase) {
        String title = getString(erase ? R.string.nfc_memory_erase_title : R.string.nfc_memory_write_title);
        String message = getString(erase ? R.string.nfc_memory_erase_confirm : R.string.nfc_memory_write_confirm);
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(erase ? R.string.nfc_memory_erase : R.string.nfc_memory_write,
                        (dialog, which) -> arm(erase ? Action.ERASE : Action.WRITE))
                .show();
    }

    private void arm(Action action) {
        int address;
        try {
            address = parseAddress(addressInput.getText().toString());
        } catch (IllegalArgumentException invalid) {
            statusView.setText(R.string.nfc_memory_invalid_address);
            return;
        }
        byte[] data = null;
        if (action == Action.WRITE) {
            data = parseHex(dataInput.getText().toString());
            if (data == null || data.length < 1 || data.length > 32) {
                statusView.setText(R.string.nfc_memory_invalid_data);
                return;
            }
        }
        clearPending();
        pendingAction = action;
        pendingAddress = address;
        pendingData = data;
        pendingCredential = credentialInput.getText().toString().trim();
        // Credentials are one-shot for one tag operation; do not leave them visible or
        // retained in the input widget while the NFC tap is pending.
        credentialInput.setText("");
        pendingServiceCode = serviceCodeInput.getText().toString().trim();
        pendingKeyB = keyTypeSpinner.getSelectedItemPosition() == 1;
        pendingHandler.removeCallbacks(pendingExpiry);
        pendingHandler.postDelayed(pendingExpiry, 30_000L);
        statusView.setText(action == Action.INSPECT ? R.string.nfc_memory_wait_scan
                : action == Action.READ ? R.string.nfc_memory_wait_read
                : action == Action.WRITE ? R.string.nfc_memory_wait_write
                : R.string.nfc_memory_wait_erase);
        outputView.setText("");
    }

    @Override protected void onResume() {
        super.onResume();
        if (adapter != null && adapter.isEnabled()) {
            adapter.enableReaderMode(this, this,
                    NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B
                            | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V
                            | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
            setButtonsEnabled(true);
        }
    }

    @Override protected void onPause() {
        if (adapter != null) adapter.disableReaderMode(this);
        clearPending();
        super.onPause();
    }

    @Override protected void onDestroy() {
        clearPending();
        super.onDestroy();
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        return super.onOptionsItemSelected(item);
    }

    @Override public void onTagDiscovered(Tag tag) {
        Action requestedAction = pendingAction;
        final Action action = requestedAction == Action.NONE ? Action.INSPECT : requestedAction;
        int address = pendingAddress;
        byte[] data = pendingData == null ? null : pendingData.clone();
        String credential = pendingCredential;
        String serviceCode = pendingServiceCode;
        boolean keyB = pendingKeyB;
        clearPending();
        String id = Nfc.toHex(tag.getId());
        String tech = String.join(", ", tag.getTechList());
        String result;
        try {
            result = execute(tag, action, address, data, credential, serviceCode, keyB);
        } catch (Exception failure) {
            result = getString(R.string.nfc_memory_operation_failed, safeMessage(failure));
        } finally {
            if (data != null) Arrays.fill(data, (byte) 0);
        }
        final String finalResult = result;
        runOnUiThread(() -> {
            tagView.setText(getString(R.string.nfc_memory_detected, id, tech));
            outputView.setText(finalResult);
            boolean succeeded = finalResult.startsWith(getString(R.string.nfc_memory_success_prefix));
            statusView.setText(!succeeded ? R.string.nfc_memory_operation_failed_status
                    : action == Action.INSPECT ? R.string.nfc_memory_inspected
                    : action == Action.READ ? R.string.nfc_memory_read_complete
                    : R.string.nfc_memory_write_complete);
            Toast.makeText(this, succeeded ? R.string.nfc_memory_success_toast
                    : R.string.nfc_memory_result_toast, Toast.LENGTH_SHORT).show();
        });
    }

    private String execute(Tag tag, Action action, int address, byte[] data,
                           String credential, String serviceCodeText, boolean keyB) throws IOException {
        MifareUltralight ultralight = MifareUltralight.get(tag);
        MifareClassic classic = MifareClassic.get(tag);
        NfcV nfcv = NfcV.get(tag);
        NfcF nfcf = NfcF.get(tag);

        if (ultralight != null) {
            if (action == Action.INSPECT) {
                NfcHardwareSecurity.TagInfo info = NfcHardwareSecurity.identify(tag);
                return success(getString(R.string.nfc_memory_type2_info, getString(type2FamilyName(info.family)),
                        info.family == NfcHardwareSecurity.Family.MIFARE_ULTRALIGHT_C ? 39
                                : info.family == NfcHardwareSecurity.Family.MIFARE_ULTRALIGHT_OTHER ? 15
                                : type2LastPage(info.family)));
            }
            if (action == Action.READ) {
                byte[] page = NfcHardwareSecurity.readType2UserPage(tag, address, credential);
                try { return success(getString(R.string.nfc_memory_read_hex, address, Nfc.toHex(page))); }
                finally { Arrays.fill(page, (byte) 0); }
            }
            byte[] write = action == Action.ERASE ? new byte[4] : data;
            try {
                if (write == null || write.length != 4) {
                    return getString(R.string.nfc_memory_expected_bytes, 4, write == null ? 0 : write.length);
                }
                if (!NfcHardwareSecurity.writeType2UserPage(tag, address, write, credential)) {
                    return getString(R.string.nfc_memory_write_failed_detail,
                            getString(R.string.nfc_memory_classic_verify_failed),
                            getString(R.string.nfc_memory_rollback_unknown));
                }
                return success(getString(R.string.nfc_memory_type2_written, address, Nfc.toHex(write)));
            } finally { if (action == Action.ERASE) Arrays.fill(write, (byte) 0); }
        }

        if (classic != null) {
            MifareAdvancedReader.Result profile = MifareAdvancedReader.inspect(tag);
            boolean plus = profile != null && profile.family == MifareAdvancedReader.Result.FAMILY_PLUS
                    && profile.versionConfirmed;
            if (plus) {
                if (!profile.plusClassicInterfaceAvailable) {
                    return getString(R.string.nfc_memory_plus_sl2_sl3_read_only);
                }
                return executePlusSl1(tag, profile, classic, action, address, data, credential, keyB);
            }
            if (classic.getType() != MifareClassic.TYPE_CLASSIC) {
                return getString(R.string.nfc_memory_classic_interface_unsupported);
            }
            if (action == Action.INSPECT) {
                return success(getString(R.string.nfc_memory_classic_info,
                        classic.getSize(), classic.getSectorCount(), classic.getBlockCount()));
            }
            return executeClassic(tag, classic, action, address, data, credential, keyB);
        }

        if (nfcv != null) {
            NfcVProtocolReader.Inspection inspection = NfcVProtocolReader.inspect(tag);
            if (!inspection.isAvailable() || inspection.systemInformation == null) {
                return getString(R.string.nfc_memory_protocol_info_unavailable);
            }
            NfcVProtocolReader.SystemInformation info = inspection.systemInformation;
            if (action == Action.INSPECT) return success(getString(R.string.nfc_memory_nfcv_info,
                    info.blockCount == null ? -1 : info.blockCount,
                    info.blockSize == null ? -1 : info.blockSize, Nfc.toHex(info.uid)));
            if (action == Action.READ) {
                NfcVProtocolReader.Block block = NfcVProtocolReader.readRawBlock(tag, info.uid, address);
                if (!block.isReadable()) return getString(R.string.nfc_memory_block_read_failed, address);
                try { return success(getString(R.string.nfc_memory_read_hex, address, Nfc.toHex(block.data))); }
                finally { Arrays.fill(block.data, (byte) 0); }
            }
            byte[] payload = action == Action.ERASE ? new byte[info.blockSize == null ? 0 : info.blockSize] : data;
            try {
                if (info.blockSize == null || payload == null || payload.length != info.blockSize) {
                    return getString(R.string.nfc_memory_expected_bytes,
                            info.blockSize == null ? 0 : info.blockSize, payload == null ? 0 : payload.length);
                }
                NfcVProtocolReader.RawWriteResult written = NfcVProtocolReader.writeRawBlock(
                        tag, info.uid, address, payload);
                return written.success ? getString(R.string.nfc_memory_success_prefix) + " "
                        + getString(R.string.nfc_memory_nfcv_written, address)
                        : getString(R.string.nfc_memory_write_failed_detail, written.error,
                                written.rollbackVerified ? getString(R.string.nfc_memory_rollback_verified)
                                        : getString(R.string.nfc_memory_rollback_unknown));
            } finally { if (action == Action.ERASE) Arrays.fill(payload, (byte) 0); }
        }

        if (nfcf != null) {
            NfcFProtocolReader.Inspection inspection = NfcFProtocolReader.inspect(tag);
            if (!inspection.isAvailable()) return getString(R.string.nfc_memory_protocol_info_unavailable);
            if (action == Action.INSPECT) return success(getString(R.string.nfc_memory_felica_info,
                    Nfc.toHex(inspection.idm), inspection.polledSystemCode == null
                            ? "----" : Nfc.toHex(inspection.polledSystemCode)));
            int serviceCode = parseServiceCode(serviceCodeText);
            if (action == Action.READ) {
                byte[] block = NfcFProtocolReader.readRawBlock(tag, inspection.idm, serviceCode, address);
                try { return success(getString(R.string.nfc_memory_read_hex, address, Nfc.toHex(block))); }
                finally { Arrays.fill(block, (byte) 0); }
            }
            byte[] payload = action == Action.ERASE ? new byte[16] : data;
            try {
                if (payload == null || payload.length != 16) {
                    return getString(R.string.nfc_memory_expected_bytes, 16, payload == null ? 0 : payload.length);
                }
                NfcFProtocolReader.RawWriteResult written = NfcFProtocolReader.writeRawBlock(
                        tag, inspection.idm, serviceCode, address, payload);
                return written.success ? getString(R.string.nfc_memory_success_prefix) + " "
                        + getString(R.string.nfc_memory_felica_written, address, serviceCode)
                        : getString(R.string.nfc_memory_write_failed_detail, written.error,
                                written.rollbackVerified ? getString(R.string.nfc_memory_rollback_verified)
                                        : getString(R.string.nfc_memory_rollback_unknown));
            } finally { if (action == Action.ERASE) Arrays.fill(payload, (byte) 0); }
        }

        if (IsoDep.get(tag) != null) {
            return getString(R.string.nfc_memory_isodep_guidance);
        }
        return getString(R.string.nfc_memory_unsupported_tag);
    }

    private String executePlusSl1(Tag tag, MifareAdvancedReader.Result profile, MifareClassic classic,
                                  Action action, int block, byte[] data, String keyText, boolean keyB) {
        if (action == Action.INSPECT) return success(getString(R.string.nfc_memory_plus_sl1_info,
                profile.plusClassicSectorCount, profile.plusClassicBlockCount));
        int sector;
        try {
            if (block < 0 || block >= classic.getBlockCount()) return getString(R.string.nfc_memory_invalid_address);
            sector = classic.blockToSector(block);
        } catch (RuntimeException badAddress) { return getString(R.string.nfc_memory_invalid_address); }
        byte[] key = parseHex(keyText, 6);
        if (key == null) return getString(R.string.nfc_memory_classic_key_required);
        if (action == Action.READ) {
            MifareAdvancedReader.PlusSl1ReadResult read = MifareAdvancedReader.readPlusSl1Sector(
                    tag, profile, sector, keyB, key);
            try {
                if (!read.isSuccess()) return getString(R.string.nfc_memory_block_read_failed, block);
                for (int i = 0; i < read.blockNumbers.length; i++) {
                    if (read.blockNumbers[i] == block) return success(getString(R.string.nfc_memory_read_hex,
                            block, Nfc.toHex(read.blocks[i])));
                }
                return getString(R.string.nfc_memory_reserved_block);
            } finally { read.clear(); }
        }
        int firstBlock = classic.sectorToBlock(sector);
        int offset = block - firstBlock;
        byte[] payload = action == Action.ERASE ? new byte[16] : data;
        if (payload == null || payload.length != 16) {
            Arrays.fill(key, (byte) 0);
            return getString(R.string.nfc_memory_expected_bytes, 16, payload == null ? 0 : payload.length);
        }
        try {
            MifareAdvancedReader.PlusSl1WriteResult written = MifareAdvancedReader.writePlusSl1DataBlock(
                    tag, profile, sector, offset, keyB, key, payload.clone());
            return written.isSuccess() ? getString(R.string.nfc_memory_success_prefix) + " "
                    + getString(R.string.nfc_memory_classic_written, block)
                    : getString(R.string.nfc_memory_write_failed_detail,
                            getString(R.string.nfc_memory_plus_sl1_write_failed),
                            written.rollbackVerified ? getString(R.string.nfc_memory_rollback_verified)
                                    : getString(R.string.nfc_memory_rollback_unknown));
        } finally { if (action == Action.ERASE) Arrays.fill(payload, (byte) 0); }
    }

    private String executeClassic(Tag tag, MifareClassic classic, Action action, int block,
                                  byte[] data, String keyText, boolean keyB) throws IOException {
        if (block < 0 || block >= classic.getBlockCount()) return getString(R.string.nfc_memory_invalid_address);
        int sector = classic.blockToSector(block);
        int first = classic.sectorToBlock(sector);
        int blocksInSector = classic.getBlockCountInSector(sector);
        int trailer = first + blocksInSector - 1;
        if (block == trailer || (sector == 0 && block == 0)) {
            return getString(R.string.nfc_memory_reserved_block);
        }
        byte[] key = parseHex(keyText, 6);
        if (key == null) return getString(R.string.nfc_memory_classic_key_required);
        boolean connected = false;
        byte[] old = null;
        byte[] check = null;
        byte[] payload = action == Action.ERASE ? new byte[16] : data;
        try {
            classic.connect(); connected = true;
            boolean authenticated = keyB ? classic.authenticateSectorWithKeyB(sector, key)
                    : classic.authenticateSectorWithKeyA(sector, key);
            if (!authenticated) return getString(R.string.nfc_memory_classic_auth_failed);
            old = classic.readBlock(block);
            if (old == null || old.length != 16) return getString(R.string.nfc_memory_block_read_failed, block);
            if (action == Action.READ) return success(getString(R.string.nfc_memory_read_hex, block, Nfc.toHex(old)));
            if (payload == null || payload.length != 16) {
                return getString(R.string.nfc_memory_expected_bytes, 16, payload == null ? 0 : payload.length);
            }
            try {
                classic.writeBlock(block, payload);
            } catch (IOException | RuntimeException ignored) {
                // A lost RF acknowledgement does not prove the card rejected the write.
            }
            try {
                // Read actual memory before deciding whether the operation failed.
                check = classic.readBlock(block);
            } catch (IOException | RuntimeException readBackFailure) {
                check = null;
            }
            if (check != null && check.length == 16 && MessageDigest.isEqual(check, payload)) {
                return getString(R.string.nfc_memory_success_prefix) + " "
                        + getString(R.string.nfc_memory_classic_written, block);
            }
            boolean restored = check != null && check.length == 16 && MessageDigest.isEqual(check, old);
            byte[] rollbackCheck = null;
            if (!restored) {
                try {
                    // Rewriting the snapshot is safe whether the original command was
                    // rejected, partially applied, or committed with its ACK lost.
                    classic.writeBlock(block, old);
                    rollbackCheck = classic.readBlock(block);
                    restored = rollbackCheck != null && rollbackCheck.length == 16
                            && MessageDigest.isEqual(rollbackCheck, old);
                } catch (IOException | RuntimeException ignored) {
                    restored = false;
                } finally {
                    if (rollbackCheck != null) Arrays.fill(rollbackCheck, (byte) 0);
                }
            }
            return getString(R.string.nfc_memory_write_failed_detail,
                    getString(R.string.nfc_memory_classic_verify_failed),
                    restored ? getString(R.string.nfc_memory_rollback_verified)
                            : getString(R.string.nfc_memory_rollback_unknown));
        } catch (IOException | RuntimeException failure) {
            return getString(R.string.nfc_memory_operation_failed, safeMessage(failure));
        } finally {
            Arrays.fill(key, (byte) 0);
            if (old != null) Arrays.fill(old, (byte) 0);
            if (check != null) Arrays.fill(check, (byte) 0);
            if (action == Action.ERASE && payload != null) Arrays.fill(payload, (byte) 0);
            if (connected) try { classic.close(); } catch (IOException ignored) { }
        }
    }

    private int type2LastPage(NfcHardwareSecurity.Family family) {
        switch (family) {
            case NTAG210: return 0x0F;
            case NTAG212: case MIFARE_ULTRALIGHT_EV1_128: return 0x23;
            case NTAG213: return 0x27;
            case NTAG215: return 0x81;
            case NTAG216: return 0xE1;
            case MIFARE_ULTRALIGHT_EV1_48: return 0x0F;
            case MIFARE_ULTRALIGHT_C: return 39;
            default: return 15;
        }
    }

    private int type2FamilyName(NfcHardwareSecurity.Family family) {
        switch (family) {
            case NTAG210: return R.string.nfc_memory_family_ntag210;
            case NTAG212: return R.string.nfc_memory_family_ntag212;
            case NTAG213: return R.string.nfc_memory_family_ntag213;
            case NTAG215: return R.string.nfc_memory_family_ntag215;
            case NTAG216: return R.string.nfc_memory_family_ntag216;
            case MIFARE_ULTRALIGHT_C: return R.string.nfc_memory_family_ultralight_c;
            case MIFARE_ULTRALIGHT_EV1_48: return R.string.nfc_memory_family_ultralight_ev1_48;
            case MIFARE_ULTRALIGHT_EV1_128: return R.string.nfc_memory_family_ultralight_ev1_128;
            default: return R.string.nfc_memory_family_type2;
        }
    }

    private static int parseAddress(String value) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("empty address");
        try {
            int result = text.startsWith("0x") || text.startsWith("0X")
                    ? Integer.parseInt(text.substring(2), 16) : Integer.parseInt(text, 10);
            if (result < 0 || result > 65535) throw new IllegalArgumentException("address out of range");
            return result;
        } catch (NumberFormatException e) { throw new IllegalArgumentException("invalid address"); }
    }

    private static int parseServiceCode(String text) {
        String value = text == null ? "" : text.replace(" ", "").replace("0x", "").replace("0X", "");
        if (!value.matches("(?i)[0-9a-f]{4}")) throw new IllegalArgumentException("service code must be four hex digits");
        return Integer.parseInt(value, 16);
    }

    private static byte[] parseHex(String value, int expectedBytes) {
        byte[] result = parseHex(value);
        if (result == null || result.length != expectedBytes) {
            if (result != null) Arrays.fill(result, (byte) 0);
            return null;
        }
        return result;
    }

    private static byte[] parseHex(String value) {
        String normalized = value == null ? "" : value.replaceAll("[\\s:_-]", "");
        if (normalized.isEmpty() || normalized.length() % 2 != 0 || normalized.length() > 64
                || !normalized.matches("(?i)[0-9a-f]+")) return null;
        byte[] bytes = new byte[normalized.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(normalized.substring(i * 2, i * 2 + 2), 16);
        return bytes;
    }

    private String success(String detail) {
        return getString(R.string.nfc_memory_success_prefix) + " " + detail;
    }

    private static String safeMessage(Throwable failure) {
        String message = failure == null ? null : failure.getMessage();
        return message == null || message.trim().isEmpty()
                ? failure == null ? "unknown error" : failure.getClass().getSimpleName()
                : message;
    }

    private void clearPending() {
        byte[] data = pendingData; pendingData = null;
        if (data != null) Arrays.fill(data, (byte) 0);
        pendingHandler.removeCallbacks(pendingExpiry);
        pendingCredential = null;
        pendingServiceCode = null;
        pendingAction = Action.NONE;
    }
}
