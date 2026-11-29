package wallet.nfc;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.nfc.FormatException;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.IsoDep;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.MifareUltralight;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import android.nfc.tech.NfcA;
import android.nfc.tech.NfcB;
import android.nfc.tech.NfcF;
import android.nfc.tech.NfcV;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;

import androidx.appcompat.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;

import wallet.ui.BaseActivity;
import wallet.main.R;

/** Reads NFC tag metadata, public NDEF content and bounded NFC protocol diagnostics and operations. */
public class NfcReaderActivity extends BaseActivity implements NfcAdapter.ReaderCallback {
    private static final int MAX_PAYLOAD_HEX_BYTES = 2048;
    private static final int MAX_MEMORY_PREVIEW_PAGES = 64;
    private static final byte[] PPSE_SELECT = new byte[] {
            0x00, (byte) 0xA4, 0x04, 0x00, 0x0E,
            0x32, 0x50, 0x41, 0x59, 0x2E, 0x53, 0x59, 0x53,
            0x2E, 0x44, 0x44, 0x46, 0x30, 0x31, 0x00
    };

    private NfcAdapter nfcAdapter;
    private TextView statusView;
    private TextView idView;
    private TextView technologiesView;
    private LinearLayout ndefView;
    private LinearLayout decodedFieldsContainer;
    private View memoryPreviewCard;
    private TextView memoryPreviewCountView;
    private LinearLayout memoryPreviewFieldsContainer;
    private TextView desfireCatalogView;
    private TextView protocolView;
    private Button copyButton;
    private View protocolCard;
    private View ndefCard;
    private Button protocolTechnicalToggleButton;
    private Button ndefTechnicalToggleButton;
    private boolean protocolTechnicalExpanded;
    private boolean ndefTechnicalExpanded;
    private View decodedCard;
    private View emvCard;
    private TextView emvSummaryView;
    private TextView emvResultView;
    private View emvTechnicalScrollView;
    private TextView emvHumanHintView;
    private TextView emvFieldsTruncatedView;
    private LinearLayout emvDecodedFieldsContainer;
    private Button emvTechnicalToggleButton;
    private boolean emvTechnicalExpanded;
    private Button emvReadButton;
    private Button emvFullReadButton;
    private volatile boolean emvReadArmed;
    private volatile boolean emvFullDataArmed;
    private boolean latestTagSupportsIsoDep;
    private volatile boolean latestTagHasEmvApp;
    private String lastReport = "";
    private boolean lastReportContainsSensitiveData;
    private volatile String pendingProtectedReadPassword;
    private volatile String pendingProtectedReadTagId;
    private volatile boolean protectedReadPromptOpen;
    private View desfireAuthCard;
    private TextView desfireAuthSummaryView;
    private TextView desfireAuthResultView;
    private Button desfireAuthButton;
    private AlertDialog desfireAuthDialog;
    private View mifarePlusSl1Card;
    private TextView mifarePlusSl1SummaryView;
    private TextView mifarePlusSl1ResultView;
    private Button mifarePlusSl1ReadButton;
    private Button mifarePlusSl1WriteButton;
    private Button mifarePlusSl3AuthButton;
    private AlertDialog mifarePlusSl1Dialog;
    private AlertDialog mifarePlusSl3Dialog;
    private volatile boolean mifarePlusSl1PromptOpen;
    private volatile boolean mifarePlusSl3PromptOpen;
    private volatile MifareAdvancedReader.Result latestMifareAdvancedResult;
    private volatile String latestDesfireTagId;
    private volatile byte[] pendingDesfireAesKey;
    private volatile byte[] pendingDesfireAid;
    private volatile int pendingDesfireKeyNumber = -1;
    private volatile int pendingDesfireFileId = -1;
    private volatile byte[] pendingDesfireWriteData;
    private volatile String pendingDesfireTagId;
    private volatile long pendingDesfireAuthExpiresAt;
    private volatile byte[] pendingMifarePlusKey;
    private volatile int pendingMifarePlusSector = -1;
    private volatile boolean pendingMifarePlusKeyB;
    private volatile boolean pendingMifarePlusWrite;
    private volatile int pendingMifarePlusBlockOffset = -1;
    private volatile byte[] pendingMifarePlusWriteData;
    private volatile String pendingMifarePlusTagId;
    private volatile long pendingMifarePlusExpiresAt;
    private volatile byte[] pendingMifarePlusSl3Key;
    private volatile byte[] pendingMifarePlusSl3KeyReference;
    private volatile int pendingMifarePlusSl3BlockAddress = -1;
    private volatile int pendingMifarePlusSl3BlockCount;
    private volatile String pendingMifarePlusSl3TagId;
    private volatile long pendingMifarePlusSl3ExpiresAt;
    private volatile String latestMifarePlusTagId;
    private volatile String latestNfcVTagId;
    private volatile boolean pendingNfcVRead;
    private volatile String pendingNfcVTagId;
    private volatile byte[] pendingNfcVUid;
    private volatile long pendingNfcVExpiresAt;
    private volatile NfcVProtocolReader.Inspection latestNfcVInspection;
    private volatile NfcFProtocolReader.Inspection latestFelicaInspection;
    private volatile String latestFelicaTagId;
    private volatile boolean pendingFelicaRead;
    private volatile String pendingFelicaTagId;
    private volatile byte[] pendingFelicaIdm;
    private volatile int pendingFelicaServiceCode;
    private volatile int pendingFelicaFirstBlock;
    private volatile int pendingFelicaBlockCount;
    private volatile long pendingFelicaExpiresAt;
    private volatile String latestType3NdefTagId;
    private volatile boolean pendingType3NdefRead;
    private volatile String pendingType3NdefTagId;
    private volatile byte[] pendingType3NdefIdm;
    private volatile long pendingType3NdefExpiresAt;
    private volatile boolean pendingType1Read;
    private volatile String pendingType1TagId;
    private volatile long pendingType1ExpiresAt;
    private volatile String latestType1TagId;
    private View type1Card;
    private TextView type1SummaryView;
    private TextView type1ResultView;
    private Button type1ReadButton;
    private View felicaCard;
    private Button type3NdefReadButton;
    private TextView type3NdefResultView;
    private TextView felicaSummaryView;
    private TextView felicaResultView;
    private Button felicaReadButton;
    private View nfcVCard;
    private TextView nfcVSummaryView;
    private TextView nfcVResultView;
    private Button nfcVReadButton;
    private View ntag424SdmCard;
    private Button ntag424SdmButton;
    private Button ntag424AuthButton;
    private TextView ntag424SdmResultView;
    private boolean ntag424SdmSensitiveResult;
    private AlertDialog ntag424AuthDialog;
    private volatile boolean ntag424AuthPromptOpen;
    private volatile byte[] pendingNtag424AesKey;
    private volatile int pendingNtag424KeyNumber = -1;
    private volatile String pendingNtag424TagId;
    private volatile long pendingNtag424ExpiresAt;
    private volatile String latestNtag424TagId;
    private volatile boolean desfireAuthPromptOpen;
    // In-memory only: compare authenticated TMC snapshots during this screen session.
    private final Map<String, Long> desfireTmcSnapshots = new LinkedHashMap<>();
    private final Handler desfireAuthHandler = new Handler(Looper.getMainLooper());
    private final Runnable desfireAuthExpiryRunnable = () -> {
        if (pendingDesfireAesKey != null && pendingDesfireAuthExpiresAt > 0L
                && SystemClock.elapsedRealtime() >= pendingDesfireAuthExpiresAt) {
            clearPendingDesfireAuthentication();
            if (desfireAuthResultView != null) {
                desfireAuthResultView.setText(R.string.nfc_desfire_auth_expired);
                desfireAuthResultView.setVisibility(View.VISIBLE);
            }
            if (statusView != null) statusView.setText(R.string.nfc_desfire_auth_expired);
        }
    };
    private final Runnable ntag424AuthExpiryRunnable = () -> {
        if (pendingNtag424AesKey != null && pendingNtag424ExpiresAt > 0L
                && SystemClock.elapsedRealtime() >= pendingNtag424ExpiresAt) {
            clearPendingNtag424Authentication();
            if (ntag424SdmResultView != null) {
                ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_expired);
                ntag424SdmResultView.setVisibility(View.VISIBLE);
            }
            if (statusView != null) statusView.setText(R.string.nfc_ntag424_auth_expired);
        }
    };
    private final Runnable mifarePlusSl1ExpiryRunnable = () -> {
        if (pendingMifarePlusKey != null && pendingMifarePlusExpiresAt > 0L
                && SystemClock.elapsedRealtime() >= pendingMifarePlusExpiresAt) {
            clearPendingMifarePlusAuthentication();
            if (mifarePlusSl1ResultView != null) {
                mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_expired);
                mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            }
            if (statusView != null) statusView.setText(R.string.nfc_mifare_plus_sl1_expired);
        }
    };
    private final Runnable mifarePlusSl3ExpiryRunnable = () -> {
        if (pendingMifarePlusSl3Key != null && pendingMifarePlusSl3ExpiresAt > 0L
                && SystemClock.elapsedRealtime() >= pendingMifarePlusSl3ExpiresAt) {
            clearPendingMifarePlusSl3Authentication();
            if (mifarePlusSl1ResultView != null) {
                mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl3_expired);
                mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            }
            if (statusView != null) statusView.setText(R.string.nfc_mifare_plus_sl3_expired);
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_nfc_reader);

        Toolbar toolbar = findViewById(R.id.toolbar_nfc_reader);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.nfc_reader_title);
        }

        statusView = findViewById(R.id.nfc_reader_status);
        idView = findViewById(R.id.nfc_reader_id);
        technologiesView = findViewById(R.id.nfc_reader_technologies_value);
        ndefView = findViewById(R.id.nfc_reader_ndef_value);
        decodedFieldsContainer = findViewById(R.id.nfc_reader_decoded_fields);
        decodedCard = findViewById(R.id.nfc_reader_decoded_card);
        memoryPreviewCard = findViewById(R.id.nfc_reader_memory_card);
        memoryPreviewCountView = findViewById(R.id.nfc_reader_memory_count);
        memoryPreviewFieldsContainer = findViewById(R.id.nfc_reader_memory_fields);
        desfireCatalogView = findViewById(R.id.nfc_reader_desfire_catalog);
        protocolView = findViewById(R.id.nfc_reader_protocol_value);
        protocolCard = findViewById(R.id.nfc_reader_protocol_card);
        protocolTechnicalToggleButton = findViewById(R.id.nfc_reader_protocol_toggle);
        ndefTechnicalToggleButton = findViewById(R.id.nfc_reader_ndef_toggle);
        protocolTechnicalToggleButton.setOnClickListener(v -> toggleProtocolTechnicalDetails());
        ndefTechnicalToggleButton.setOnClickListener(v -> toggleNdefTechnicalDetails());
        nfcVCard = findViewById(R.id.nfc_reader_nfcv_card);
        nfcVSummaryView = findViewById(R.id.nfc_reader_nfcv_summary);
        nfcVResultView = findViewById(R.id.nfc_reader_nfcv_result);
        nfcVReadButton = findViewById(R.id.nfc_reader_nfcv_read_button);
        nfcVReadButton.setOnClickListener(v -> promptForNfcVBlockRead());
        type1Card = findViewById(R.id.nfc_reader_type1_card);
        type1SummaryView = findViewById(R.id.nfc_reader_type1_summary);
        type1ResultView = findViewById(R.id.nfc_reader_type1_result);
        type1ReadButton = findViewById(R.id.nfc_reader_type1_read_button);
        type1ReadButton.setOnClickListener(v -> promptForType1Read());
        ntag424SdmCard = findViewById(R.id.nfc_reader_ntag424_sdm_card);
        ntag424SdmButton = findViewById(R.id.nfc_reader_ntag424_sdm_button);
        ntag424AuthButton = findViewById(R.id.nfc_reader_ntag424_auth_button);
        ntag424SdmResultView = findViewById(R.id.nfc_reader_ntag424_sdm_result);
        ntag424SdmButton.setOnClickListener(v -> promptForNtag424SdmVerification());
        ntag424AuthButton.setOnClickListener(v -> promptForNtag424Authentication());
        felicaCard = findViewById(R.id.nfc_reader_felica_card);
        felicaSummaryView = findViewById(R.id.nfc_reader_felica_summary);
        felicaResultView = findViewById(R.id.nfc_reader_felica_result);
        felicaReadButton = findViewById(R.id.nfc_reader_felica_read_button);
        felicaReadButton.setOnClickListener(v -> promptForFelicaRead());
        type3NdefReadButton = findViewById(R.id.nfc_reader_type3_ndef_read_button);
        type3NdefResultView = findViewById(R.id.nfc_reader_type3_ndef_result);
        type3NdefReadButton.setOnClickListener(v -> prepareType3NdefRead());
        ndefCard = findViewById(R.id.nfc_reader_ndef_card);
        emvCard = findViewById(R.id.nfc_reader_emv_card);
        desfireAuthCard = findViewById(R.id.nfc_reader_desfire_auth_card);
        desfireAuthSummaryView = findViewById(R.id.nfc_reader_desfire_auth_summary);
        desfireAuthResultView = findViewById(R.id.nfc_reader_desfire_auth_result);
        desfireAuthButton = findViewById(R.id.nfc_reader_desfire_auth_button);
        desfireAuthButton.setOnClickListener(v -> promptForDesfireAesKey());
        mifarePlusSl1Card = findViewById(R.id.nfc_reader_mifare_plus_sl1_card);
        mifarePlusSl1SummaryView = findViewById(R.id.nfc_reader_mifare_plus_sl1_summary);
        mifarePlusSl1ResultView = findViewById(R.id.nfc_reader_mifare_plus_sl1_result);
        mifarePlusSl1ReadButton = findViewById(R.id.nfc_reader_mifare_plus_sl1_read_button);
        mifarePlusSl1ReadButton.setOnClickListener(v -> promptForMifarePlusSl1Read());
        mifarePlusSl1WriteButton = findViewById(R.id.nfc_reader_mifare_plus_sl1_write_button);
        mifarePlusSl1WriteButton.setOnClickListener(v -> promptForMifarePlusSl1Write());
        mifarePlusSl3AuthButton = findViewById(R.id.nfc_reader_mifare_plus_sl3_auth_button);
        mifarePlusSl3AuthButton.setOnClickListener(v -> promptForMifarePlusSl3Authentication());
        emvSummaryView = findViewById(R.id.nfc_reader_emv_summary);
        emvResultView = findViewById(R.id.nfc_reader_emv_result);
        emvTechnicalScrollView = findViewById(R.id.nfc_reader_emv_technical_scroll);
        emvHumanHintView = findViewById(R.id.nfc_reader_emv_human_hint);
        emvFieldsTruncatedView = findViewById(R.id.nfc_reader_emv_fields_truncated);
        emvDecodedFieldsContainer = findViewById(R.id.nfc_reader_emv_decoded_fields);
        emvTechnicalToggleButton = findViewById(R.id.nfc_reader_emv_technical_toggle);
        emvTechnicalToggleButton.setOnClickListener(v -> toggleEmvTechnicalDetails());
        emvReadButton = findViewById(R.id.nfc_reader_emv_read);
        emvFullReadButton = findViewById(R.id.nfc_reader_emv_read_full);
        emvReadButton.setOnClickListener(v -> confirmEmvRead());
        emvFullReadButton.setOnClickListener(v -> confirmFullEmvRead());
        copyButton = findViewById(R.id.nfc_reader_copy);
        Button clearButton = findViewById(R.id.nfc_reader_clear);
        copyButton.setEnabled(false);
        copyButton.setOnClickListener(v -> copyReport());
        clearButton.setOnClickListener(v -> clearResults());

        nfcAdapter = NfcAdapter.getDefaultAdapter(this);
        if (nfcAdapter == null) {
            statusView.setText(R.string.nfc_reader_unsupported);
        } else if (!nfcAdapter.isEnabled()) {
            statusView.setText(R.string.nfc_reader_disabled);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Full EMV values are cleared in onPause. Remove screenshot protection only after
        // returning to a screen that no longer contains the sensitive report.
        if (!lastReportContainsSensitiveData) {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        if (nfcAdapter == null) return;
        if (!nfcAdapter.isEnabled()) {
            statusView.setText(R.string.nfc_reader_disabled);
            return;
        }
        int flags = NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B
                | NfcAdapter.FLAG_READER_NFC_F | NfcAdapter.FLAG_READER_NFC_V
                | NfcAdapter.FLAG_READER_NFC_BARCODE;
        nfcAdapter.enableReaderMode(this, this, flags, null);
        if (lastReport.isEmpty()) statusView.setText(R.string.nfc_reader_waiting);
    }

    @Override
    protected void onPause() {
        if (nfcAdapter != null) nfcAdapter.disableReaderMode(this);
        pendingProtectedReadPassword = null;
        pendingProtectedReadTagId = null;
        protectedReadPromptOpen = false;
        clearPendingDesfireAuthentication();
        clearPendingNtag424Authentication();
        clearPendingMifarePlusAuthentication();
        clearPendingMifarePlusSl3Authentication();
        clearPendingNfcVRead();
        clearPendingFelicaRead();
        clearPendingType3NdefRead();
        clearPendingType1Read();
        latestType1TagId = null;
        if (type1ReadButton != null) type1ReadButton.setEnabled(false);
        if (type1ResultView != null) {
            type1ResultView.setText("");
            type1ResultView.setVisibility(View.GONE);
        }
        if (type3NdefResultView != null) {
            type3NdefResultView.setText("");
            type3NdefResultView.setVisibility(View.GONE);
        }
        if (ntag424SdmResultView != null) {
            ntag424SdmResultView.setText("");
            ntag424SdmResultView.setVisibility(View.GONE);
        }
        ntag424SdmSensitiveResult = false;
        if (!lastReportContainsSensitiveData) getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        desfireTmcSnapshots.clear();
        desfireAuthPromptOpen = false;
        ntag424AuthPromptOpen = false;
        mifarePlusSl1PromptOpen = false;
        mifarePlusSl3PromptOpen = false;
        if (ntag424AuthDialog != null) {
            ntag424AuthDialog.dismiss();
            ntag424AuthDialog = null;
        }
        if (desfireAuthDialog != null) {
            desfireAuthDialog.dismiss();
            desfireAuthDialog = null;
        }
        if (mifarePlusSl1Dialog != null) {
            mifarePlusSl1Dialog.dismiss();
            mifarePlusSl1Dialog = null;
        }
        if (mifarePlusSl3Dialog != null) {
            mifarePlusSl3Dialog.dismiss();
            mifarePlusSl3Dialog = null;
        }
        emvReadArmed = false;
        emvFullDataArmed = false;
        latestTagSupportsIsoDep = false;
        latestTagHasEmvApp = false;
        if (emvReadButton != null) emvReadButton.setEnabled(false);
        if (emvFullReadButton != null) emvFullReadButton.setEnabled(false);
        // Sensitive report strings are intentionally not retained when the user leaves this screen.
        if (lastReportContainsSensitiveData) {
            lastReport = "";
            lastReportContainsSensitiveData = false;
            clearEmvPresentation();
            if (desfireAuthResultView != null) {
                desfireAuthResultView.setText("");
                desfireAuthResultView.setVisibility(View.GONE);
            }
            if (mifarePlusSl1ResultView != null) {
                mifarePlusSl1ResultView.setText("");
                mifarePlusSl1ResultView.setVisibility(View.GONE);
            }
            if (felicaResultView != null) {
                felicaResultView.setText("");
                felicaResultView.setVisibility(View.GONE);
            }
            if (nfcVResultView != null) {
                nfcVResultView.setText("");
                nfcVResultView.setVisibility(View.GONE);
            }
            // The protocol pane also contains appended block payloads; clear it with the report.
            if (protocolView != null) protocolView.setText("");
            if (emvSummaryView != null) emvSummaryView.setText(R.string.nfc_reader_emv_sensitive_cleared);
            if (copyButton != null) copyButton.setEnabled(false);
        }
        super.onPause();
    }

    @Override
    public void onTagDiscovered(Tag tag) {
        // ReaderCallback is already dispatched off the main thread by Android.
        String id = Nfc.toHex(tag.getId());
        // A newly presented tag invalidates the prior tag's SDM result and action card.
        runOnUiThread(() -> updateNtag424SdmCard(null));
        String technologies = buildTechnologyReport(tag);
        String rawTechnologies = buildRawTechnologyReport(tag);
        latestTagHasEmvApp = false;
        if (emvReadArmed && IsoDep.get(tag) == null) {
            emvReadArmed = false;
            emvFullDataArmed = false;
            runOnUiThread(() -> {
                emvSummaryView.setText(R.string.nfc_reader_emv_confirmation_cancelled);
                statusView.setText(R.string.nfc_reader_emv_confirmation_cancelled);
                emvReadButton.setEnabled(false);
                emvFullReadButton.setEnabled(false);
            });
        }
        if (protectedReadPromptOpen || desfireAuthPromptOpen || ntag424AuthPromptOpen
                || mifarePlusSl1PromptOpen || mifarePlusSl3PromptOpen) return;

        if (pendingNfcVRead) {
            if (pendingNfcVExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingNfcVExpiresAt) {
                clearPendingNfcVRead();
                runOnUiThread(() -> {
                    nfcVResultView.setText(R.string.nfc_reader_nfcv_read_expired);
                    nfcVResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_nfcv_read_expired);
                });
                return;
            }
            String expectedTag = pendingNfcVTagId;
            byte[] expectedUid = pendingNfcVUid == null ? null : pendingNfcVUid.clone();
            clearPendingNfcVRead();
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)) {
                if (expectedUid != null) Arrays.fill(expectedUid, (byte) 0);
                runOnUiThread(() -> {
                    if (nfcVResultView != null) {
                        nfcVResultView.setText(R.string.nfc_reader_nfcv_wrong_tag);
                        nfcVResultView.setVisibility(View.VISIBLE);
                    }
                    statusView.setText(R.string.nfc_reader_nfcv_wrong_tag);
                });
                return;
            }
            readNfcVBlocksOnTap(tag, expectedUid);
            if (expectedUid != null) Arrays.fill(expectedUid, (byte) 0);
            return;
        }

        if (pendingType1Read) {
            if (pendingType1ExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingType1ExpiresAt) {
                clearPendingType1Read();
                runOnUiThread(() -> {
                    type1ResultView.setText(R.string.nfc_reader_type1_rall_expired);
                    type1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_type1_rall_expired);
                });
                return;
            }
            String expectedTag = pendingType1TagId;
            clearPendingType1Read();
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)
                    || Ndef.get(tag) == null
                    || !Ndef.NFC_FORUM_TYPE_1.equals(Ndef.get(tag).getType())) {
                runOnUiThread(() -> {
                    type1ResultView.setText(R.string.nfc_reader_type1_rall_wrong_tag);
                    type1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_type1_rall_wrong_tag);
                });
                return;
            }
            readType1StaticMemoryOnTap(tag);
            return;
        }

        if (pendingFelicaRead) {
            if (pendingFelicaExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingFelicaExpiresAt) {
                clearPendingFelicaRead();
                runOnUiThread(() -> {
                    felicaResultView.setText(R.string.nfc_reader_felica_read_expired);
                    felicaResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_felica_read_expired);
                });
                return;
            }
            String expectedTag = pendingFelicaTagId;
            byte[] expectedIdm = pendingFelicaIdm == null ? null : pendingFelicaIdm.clone();
            int serviceCode = pendingFelicaServiceCode;
            int firstBlock = pendingFelicaFirstBlock;
            int blockCount = pendingFelicaBlockCount;
            clearPendingFelicaRead();
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)) {
                if (expectedIdm != null) Arrays.fill(expectedIdm, (byte) 0);
                runOnUiThread(() -> {
                    felicaResultView.setText(R.string.nfc_reader_felica_wrong_tag);
                    felicaResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_felica_wrong_tag);
                });
                return;
            }
            readFelicaBlocksOnTap(tag, expectedIdm, serviceCode, firstBlock, blockCount);
            if (expectedIdm != null) Arrays.fill(expectedIdm, (byte) 0);
            return;
        }

        if (pendingType3NdefRead) {
            if (pendingType3NdefExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingType3NdefExpiresAt) {
                clearPendingType3NdefRead();
                runOnUiThread(() -> {
                    type3NdefResultView.setText(R.string.nfc_reader_type3_ndef_expired);
                    type3NdefResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_type3_ndef_expired);
                });
                return;
            }
            String expectedTag = pendingType3NdefTagId;
            byte[] expectedIdm = pendingType3NdefIdm == null ? null : pendingType3NdefIdm.clone();
            clearPendingType3NdefRead();
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)) {
                if (expectedIdm != null) Arrays.fill(expectedIdm, (byte) 0);
                runOnUiThread(() -> {
                    type3NdefResultView.setText(R.string.nfc_reader_type3_ndef_wrong_tag);
                    type3NdefResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_type3_ndef_wrong_tag);
                });
                return;
            }
            readType3NdefOnTap(tag, expectedIdm);
            if (expectedIdm != null) Arrays.fill(expectedIdm, (byte) 0);
            return;
        }

        byte[] pendingNtag424Key = pendingNtag424AesKey;
        if (pendingNtag424Key != null) {
            if (pendingNtag424ExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingNtag424ExpiresAt) {
                clearPendingNtag424Authentication();
                runOnUiThread(() -> {
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_expired);
                    ntag424SdmResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_ntag424_auth_expired);
                });
                return;
            }
            desfireAuthHandler.removeCallbacks(ntag424AuthExpiryRunnable);
            pendingNtag424AesKey = null;
            int keyNumber = pendingNtag424KeyNumber;
            pendingNtag424KeyNumber = -1;
            String expectedTag = pendingNtag424TagId;
            pendingNtag424TagId = null;
            pendingNtag424ExpiresAt = 0L;
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)) {
                Arrays.fill(pendingNtag424Key, (byte) 0);
                runOnUiThread(() -> {
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_wrong_tag);
                    ntag424SdmResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_ntag424_auth_wrong_tag);
                });
                return;
            }
            authenticateNtag424OnTap(tag, keyNumber, pendingNtag424Key);
            return;
        }

        byte[] pendingDesfireKey = pendingDesfireAesKey;
        if (pendingDesfireKey != null) {
            if (pendingDesfireAuthExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingDesfireAuthExpiresAt) {
                clearPendingDesfireAuthentication();
                runOnUiThread(() -> {
                    desfireAuthResultView.setText(R.string.nfc_desfire_auth_expired);
                    desfireAuthResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_desfire_auth_expired);
                });
                return;
            }
            desfireAuthHandler.removeCallbacks(desfireAuthExpiryRunnable);
            pendingDesfireAesKey = null;
            byte[] pendingAid = pendingDesfireAid;
            pendingDesfireAid = null;
            int pendingKeyNumber = pendingDesfireKeyNumber;
            pendingDesfireKeyNumber = -1;
            int pendingFileId = pendingDesfireFileId;
            pendingDesfireFileId = -1;
            byte[] pendingWriteData = pendingDesfireWriteData;
            pendingDesfireWriteData = null;
            String expectedDesfireTag = pendingDesfireTagId;
            pendingDesfireTagId = null;
            pendingDesfireAuthExpiresAt = 0L;
            if (expectedDesfireTag == null || !expectedDesfireTag.equalsIgnoreCase(id)) {
                Arrays.fill(pendingDesfireKey, (byte) 0);
                if (pendingAid != null) Arrays.fill(pendingAid, (byte) 0);
                if (pendingWriteData != null) Arrays.fill(pendingWriteData, (byte) 0);
                runOnUiThread(() -> {
                    desfireAuthResultView.setText(R.string.nfc_desfire_auth_wrong_tag);
                    desfireAuthResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_desfire_auth_wrong_tag);
                });
                return;
            }
            authenticateDesfireOnTap(tag, pendingAid, pendingKeyNumber, pendingFileId,
                    pendingDesfireKey, pendingWriteData);
            return;
        }

        byte[] pendingPlusSl3Key = pendingMifarePlusSl3Key;
        if (pendingPlusSl3Key != null) {
            if (pendingMifarePlusSl3ExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingMifarePlusSl3ExpiresAt) {
                clearPendingMifarePlusSl3Authentication();
                runOnUiThread(() -> {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl3_expired);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_mifare_plus_sl3_expired);
                });
                return;
            }
            desfireAuthHandler.removeCallbacks(mifarePlusSl3ExpiryRunnable);
            pendingMifarePlusSl3Key = null;
            byte[] keyReference = pendingMifarePlusSl3KeyReference;
            pendingMifarePlusSl3KeyReference = null;
            String expectedTag = pendingMifarePlusSl3TagId;
            pendingMifarePlusSl3TagId = null;
            int readBlockAddress = pendingMifarePlusSl3BlockAddress;
            int readBlockCount = pendingMifarePlusSl3BlockCount;
            pendingMifarePlusSl3BlockAddress = -1;
            pendingMifarePlusSl3BlockCount = 0;
            pendingMifarePlusSl3ExpiresAt = 0L;
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)) {
                Arrays.fill(pendingPlusSl3Key, (byte) 0);
                if (keyReference != null) Arrays.fill(keyReference, (byte) 0);
                runOnUiThread(() -> {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl3_wrong_tag);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_mifare_plus_sl3_wrong_tag);
                });
                return;
            }
            authenticateMifarePlusSl3OnTap(tag, latestMifareAdvancedResult,
                    keyReference, pendingPlusSl3Key, readBlockAddress, readBlockCount);
            return;
        }

        byte[] pendingPlusKey = pendingMifarePlusKey;
        if (pendingPlusKey != null) {
            if (pendingMifarePlusExpiresAt <= 0L
                    || SystemClock.elapsedRealtime() >= pendingMifarePlusExpiresAt) {
                clearPendingMifarePlusAuthentication();
                runOnUiThread(() -> {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_expired);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_mifare_plus_sl1_expired);
                });
                return;
            }
            desfireAuthHandler.removeCallbacks(mifarePlusSl1ExpiryRunnable);
            pendingMifarePlusKey = null;
            int sector = pendingMifarePlusSector;
            pendingMifarePlusSector = -1;
            boolean keyB = pendingMifarePlusKeyB;
            boolean write = pendingMifarePlusWrite;
            pendingMifarePlusWrite = false;
            int blockOffset = pendingMifarePlusBlockOffset;
            pendingMifarePlusBlockOffset = -1;
            byte[] pendingData = pendingMifarePlusWriteData;
            pendingMifarePlusWriteData = null;
            String expectedTag = pendingMifarePlusTagId;
            pendingMifarePlusTagId = null;
            pendingMifarePlusExpiresAt = 0L;
            if (expectedTag == null || !expectedTag.equalsIgnoreCase(id)) {
                Arrays.fill(pendingPlusKey, (byte) 0);
                if (pendingData != null) Arrays.fill(pendingData, (byte) 0);
                runOnUiThread(() -> {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_wrong_tag);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_mifare_plus_sl1_wrong_tag);
                });
                return;
            }
            if (write) writeMifarePlusSl1OnTap(tag, sector, blockOffset, keyB, pendingPlusKey, pendingData);
            else readMifarePlusSl1OnTap(tag, sector, keyB, pendingPlusKey);
            return;
        }

        String pendingPassword = pendingProtectedReadPassword;
        if (pendingPassword != null) {
            pendingProtectedReadPassword = null;
            String expectedTagId = pendingProtectedReadTagId;
            pendingProtectedReadTagId = null;
            if (expectedTagId == null || !expectedTagId.equalsIgnoreCase(id)) {
                runOnUiThread(() -> statusView.setText(R.string.nfc_reader_protected_wrong_tag));
                return;
            }
            readProtectedTag(tag, id, technologies, pendingPassword);
            return;
        }

        if (NfcHardwareSecurity.requiresPasswordForNdefRead(tag)) {
            promptForProtectedReadPassword(id, technologies);
            return;
        }

        latestMifareAdvancedResult = null;
        latestDesfireTagId = id;
        latestMifarePlusTagId = id;
        boolean runAdvancedEmv = emvReadArmed && IsoDep.get(tag) != null;
        boolean runFullEmv = runAdvancedEmv && emvFullDataArmed;
        if (runAdvancedEmv) {
            emvReadArmed = false;
            emvFullDataArmed = false;
        }
        NfcType4TagDriver.ReadResult type4Read = null;
        if (IsoDep.get(tag) != null) {
            if (Ndef.get(tag) == null) {
                type4Read = NfcType4TagDriver.read(tag);
            } else {
                NfcType4TagDriver.Inspection type4Info = NfcType4TagDriver.inspect(tag);
                if (type4Info != null) type4Read = new NfcType4TagDriver.ReadResult(type4Info, null);
            }
        }
        latestNtag424TagId = type4Read != null && type4Read.inspection != null
                && type4Read.inspection.ntag424Dna ? id : null;
        Ndef detectedNdef = Ndef.get(tag);
        boolean isType1Tag = detectedNdef != null
                && Ndef.NFC_FORUM_TYPE_1.equals(detectedNdef.getType());
        String ndefText = readNdef(tag, type4Read);
        List<DecodedRecord> decodedRecords = readDecodedContent(tag, type4Read);
        String protocolText = readProtocolDetails(tag, null, type4Read);
        final MifareAdvancedReader.Result finalMifareResult = latestMifareAdvancedResult;
        final NfcType4TagDriver.ReadResult finalType4Read = type4Read;
        EmvContactlessReader.Report emvReport = runAdvancedEmv
                ? EmvContactlessReader.read(this, tag, runFullEmv) : null;
        String emvText = emvReport == null ? "" : emvReport.toDisplayText(this);
        String emvTechnicalText = emvReport != null && emvReport.includesSensitiveData
                ? emvReport.toTechnicalText(this) : "";
        boolean hasNdef = Ndef.get(tag) != null
                || (type4Read != null && type4Read.inspection.ndefApplicationFound);
        boolean isMifareClassic = MifareClassic.get(tag) != null;
        boolean hasIsoDep = IsoDep.get(tag) != null;
        boolean hasProtocolDetails = hasIsoDep || NfcA.get(tag) != null || NfcB.get(tag) != null
                || NfcF.get(tag) != null || NfcV.get(tag) != null || isMifareClassic
                || MifareUltralight.get(tag) != null || NdefFormatable.get(tag) != null;
        String report = getString(R.string.nfc_reader_report_id, id.isEmpty() ? getString(R.string.nfc_reader_unknown) : id)
                + "\n\n" + getString(R.string.nfc_reader_report_technologies) + "\n" + rawTechnologies
                + "\n\n" + getString(R.string.nfc_reader_report_ndef) + "\n" + ndefText
                + "\n\n" + getString(R.string.nfc_reader_report_protocol) + "\n" + protocolText
                + (emvText.isEmpty() ? "" : "\n\n" + getString(R.string.nfc_reader_emv_title) + "\n" + emvText);
        final String finalEmvText = emvText;
        final String finalEmvTechnicalText = emvTechnicalText;
        final EmvContactlessReader.Report finalEmvReport = emvReport;
        final boolean finalRunFullEmv = runFullEmv;

        runOnUiThread(() -> {
            clearEmvPresentation();
            resetTechnicalDisclosure();
            lastReport = report;
            lastReportContainsSensitiveData = finalEmvReport != null && finalEmvReport.includesSensitiveData;
            // Adapt the screen to the detected technology instead of showing every section for every tag.
            statusView.setText(isMifareClassic ? R.string.nfc_reader_found_mifare
                    : hasNdef ? R.string.nfc_reader_found_ndef
                    : hasIsoDep ? R.string.nfc_reader_found_isodep : R.string.nfc_reader_found_generic);
            ndefCard.setVisibility(hasNdef ? View.VISIBLE : View.GONE);
            // Keep protocol details visible for NDEF tags too (for example ISO15693/NFC-V tags).
            protocolCard.setVisibility(hasProtocolDetails ? View.VISIBLE : View.GONE);
            idView.setText(id.isEmpty() ? getString(R.string.nfc_reader_unknown) : id);
            technologiesView.setText(technologies);
            renderNdefDetails(ndefText);
            renderDecodedRecords(decodedRecords);
            decodedCard.setVisibility(decodedRecords.isEmpty() ? View.GONE : View.VISIBLE);
            renderType2MemoryPreview(tag, protocolText);
            protocolView.setText(protocolText);
            updateDesfireAuthenticationCard(finalMifareResult, id);
            updateMifarePlusSl1Card(finalMifareResult, id, hasIsoDep);
            updateNfcVCard(latestNfcVInspection, id);
            updateFelicaCard(latestFelicaInspection, id);
            updateType1Card(isType1Tag, id);
            updateNtag424SdmCard(finalType4Read);
            latestTagSupportsIsoDep = hasIsoDep;
            emvCard.setVisibility(hasIsoDep && latestTagHasEmvApp ? View.VISIBLE : View.GONE);
            emvReadButton.setEnabled(hasIsoDep && latestTagHasEmvApp);
            emvFullReadButton.setEnabled(hasIsoDep && latestTagHasEmvApp);
            emvSummaryView.setText(runAdvancedEmv
                    ? (finalRunFullEmv && finalEmvReport != null && finalEmvReport.includesSensitiveData
                        ? R.string.nfc_reader_emv_full_complete : R.string.nfc_reader_emv_complete)
                    : latestTagHasEmvApp ? R.string.nfc_reader_emv_summary
                    : R.string.nfc_reader_emv_not_present);
            renderEmvReport(finalEmvReport, finalEmvText, finalEmvTechnicalText);
            copyButton.setEnabled(true);
        });
    }

    private void promptForProtectedReadPassword(String tagId, String technologies) {
        protectedReadPromptOpen = true;
        runOnUiThread(() -> {
            View passwordView = getLayoutInflater().inflate(R.layout.dialog_password, null);
            EditText passwordInput = passwordView.findViewById(R.id.dialogPasswordInput);
            passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            passwordInput.setHint(R.string.nfc_hardware_password_hint);
            passwordInput.setFilters(new android.text.InputFilter[] {
                    new android.text.InputFilter.LengthFilter(128)
            });
            new AlertDialog.Builder(this)
                    .setTitle(R.string.nfc_reader_protected_prompt_title)
                    .setMessage(R.string.nfc_reader_protected_prompt_message)
                    .setView(passwordView)
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> {
                        protectedReadPromptOpen = false;
                        pendingProtectedReadPassword = null;
                        pendingProtectedReadTagId = null;
                        statusView.setText(R.string.nfc_reader_waiting);
                    })
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        String password = passwordInput.getText().toString();
                        if (password.trim().length() < 4) {
                            protectedReadPromptOpen = false;
                            statusView.setText(R.string.nfc_reader_protected_bad_password_format);
                            return;
                        }
                        pendingProtectedReadPassword = password;
                        pendingProtectedReadTagId = tagId;
                        protectedReadPromptOpen = false;
                        idView.setText(tagId);
                        technologiesView.setText(technologies);
                        statusView.setText(R.string.nfc_reader_protected_retap);
                    }).show();
        });
    }

    private void readProtectedTag(Tag tag, String id, String technologies, String password) {
        String rawTechnologies = buildRawTechnologyReport(tag);
        String ndefText;
        List<DecodedRecord> decodedRecords = new ArrayList<>();
        boolean runAdvancedEmv = emvReadArmed && IsoDep.get(tag) != null;
        boolean runFullEmv = runAdvancedEmv && emvFullDataArmed;
        if (runAdvancedEmv) {
            emvReadArmed = false;
            emvFullDataArmed = false;
        }
        String protocolText = readProtocolDetails(tag, password);
        final MifareAdvancedReader.Result finalMifareResult = latestMifareAdvancedResult;
        EmvContactlessReader.Report emvReport = runAdvancedEmv
                ? EmvContactlessReader.read(this, tag, runFullEmv) : null;
        String emvText = emvReport == null ? "" : emvReport.toDisplayText(this);
        String emvTechnicalText = emvReport != null && emvReport.includesSensitiveData
                ? emvReport.toTechnicalText(this) : "";
        byte[] ndefBytes = null;
        try {
            ndefBytes = NfcHardwareSecurity.readProtectedNdef(tag, password);
            if (ndefBytes == null || ndefBytes.length == 0) {
                ndefText = getString(R.string.nfc_reader_no_ndef);
            } else {
                NdefMessage message = new NdefMessage(ndefBytes);
                ndefText = buildProtectedNdefReport(tag, message);
                decodedRecords = readDecodedContent(message);
            }
        } catch (IOException | FormatException | RuntimeException e) {
            ndefText = getString(R.string.nfc_common_operation_failed);
        } finally {
            if (ndefBytes != null) Arrays.fill(ndefBytes, (byte) 0);
        }
        final String finalNdefText = ndefText;
        final List<DecodedRecord> finalDecodedRecords = decodedRecords;
        final boolean hasNdef = Ndef.get(tag) != null || !decodedRecords.isEmpty();
        final boolean isMifareClassic = MifareClassic.get(tag) != null;
        final boolean hasIsoDep = IsoDep.get(tag) != null;
        final boolean hasProtocolDetails = hasIsoDep || NfcA.get(tag) != null || NfcB.get(tag) != null
                || NfcF.get(tag) != null || NfcV.get(tag) != null || isMifareClassic
                || MifareUltralight.get(tag) != null || NdefFormatable.get(tag) != null;
        String report = getString(R.string.nfc_reader_report_id, id.isEmpty() ? getString(R.string.nfc_reader_unknown) : id)
                + "\n\n" + getString(R.string.nfc_reader_report_technologies) + "\n" + rawTechnologies
                + "\n\n" + getString(R.string.nfc_reader_report_ndef) + "\n" + finalNdefText
                + "\n\n" + getString(R.string.nfc_reader_report_protocol) + "\n" + protocolText
                + (emvText.isEmpty() ? "" : "\n\n" + getString(R.string.nfc_reader_emv_title) + "\n" + emvText);
        final String finalEmvText = emvText;
        final String finalEmvTechnicalText = emvTechnicalText;
        final EmvContactlessReader.Report finalEmvReport = emvReport;
        final String finalReport = report;
        final boolean finalRunFullEmv = runFullEmv;
        runOnUiThread(() -> {
            clearEmvPresentation();
            resetTechnicalDisclosure();
            lastReport = finalReport;
            lastReportContainsSensitiveData = finalEmvReport != null && finalEmvReport.includesSensitiveData;
            statusView.setText(isMifareClassic ? R.string.nfc_reader_found_mifare
                    : hasNdef ? R.string.nfc_reader_found_ndef
                    : hasIsoDep ? R.string.nfc_reader_found_isodep : R.string.nfc_reader_found_generic);
            ndefCard.setVisibility(View.VISIBLE);
            protocolCard.setVisibility(hasProtocolDetails ? View.VISIBLE : View.GONE);
            idView.setText(id);
            technologiesView.setText(technologies);
            renderNdefDetails(finalNdefText);
            renderDecodedRecords(finalDecodedRecords);
            decodedCard.setVisibility(finalDecodedRecords.isEmpty() ? View.GONE : View.VISIBLE);
            renderType2MemoryPreview(tag, protocolText);
            protocolView.setText(protocolText);
            updateDesfireAuthenticationCard(finalMifareResult, id);
            updateMifarePlusSl1Card(finalMifareResult, id, hasIsoDep);
            updateNfcVCard(latestNfcVInspection, id);
            updateFelicaCard(latestFelicaInspection, id);
            latestTagSupportsIsoDep = hasIsoDep;
            emvCard.setVisibility(hasIsoDep && latestTagHasEmvApp ? View.VISIBLE : View.GONE);
            emvReadButton.setEnabled(hasIsoDep && latestTagHasEmvApp);
            emvFullReadButton.setEnabled(hasIsoDep && latestTagHasEmvApp);
            emvSummaryView.setText(runAdvancedEmv
                    ? (finalRunFullEmv && finalEmvReport != null && finalEmvReport.includesSensitiveData
                        ? R.string.nfc_reader_emv_full_complete : R.string.nfc_reader_emv_complete)
                    : latestTagHasEmvApp ? R.string.nfc_reader_emv_summary
                    : R.string.nfc_reader_emv_not_present);
            renderEmvReport(finalEmvReport, finalEmvText, finalEmvTechnicalText);
            copyButton.setEnabled(true);
        });
    }

    private static final class DesfireFileTarget {
        final int fileId;
        final int fileType;
        final long size;
        final long recordSize;
        final long currentRecords;
        final int communicationMode;
        final String label;
        DesfireFileTarget(int fileId, int fileType, long size, long recordSize,
                          long currentRecords, int communicationMode, String label) {
            this.fileId = fileId;
            this.fileType = fileType;
            this.size = size;
            this.recordSize = recordSize;
            this.currentRecords = currentRecords;
            this.communicationMode = communicationMode;
            this.label = label;
        }
    }

    private static final class DesfireAuthTarget {
        final byte[] aid;
        final int keyCount;
        final List<DesfireFileTarget> files;
        final String label;
        DesfireAuthTarget(byte[] aid, int keyCount, List<DesfireFileTarget> files, String label) {
            this.aid = aid.clone();
            this.keyCount = keyCount;
            this.files = files;
            this.label = label;
        }
    }

    private List<DesfireAuthTarget> getDesfireAesTargets(MifareAdvancedReader.Result result) {
        List<DesfireAuthTarget> targets = new ArrayList<>();
        if (result == null || result.family != MifareAdvancedReader.Result.FAMILY_DESFIRE
                || !result.catalogSupported) return targets;
        for (MifareAdvancedReader.Application app : result.applications) {
            if (app == null || app.aid == null || app.aid.length != 3
                    || app.keySettings == null || app.keySettings.length < 2) continue;
            int keyInfo = app.keySettings[1] & 0xFF;
            int algorithm = MifareAdvancedReader.keyAlgorithmCode(keyInfo);
            int count = MifareAdvancedReader.applicationKeyCount(keyInfo);
            if (algorithm == 2 && count > 0 && count <= 14) {
                List<DesfireFileTarget> files = new ArrayList<>();
                int hardwareMajor = result.version != null && result.version.length > 3
                        ? result.version[3] & 0xFF : -1;
                boolean supportsEv2Read = hardwareMajor == 0x22 || hardwareMajor == 0x33;
                if (supportsEv2Read && app.fileIds != null) {
                    for (Integer fileId : app.fileIds) {
                        if (fileId == null || fileId < 0 || fileId > 31) continue;
                        MifareAdvancedReader.FileInfo known = null;
                        if (app.files != null) {
                            for (MifareAdvancedReader.FileInfo candidate : app.files) {
                                if (candidate != null && candidate.fileId == fileId) {
                                    known = candidate;
                                    break;
                                }
                            }
                        }
                        if (known != null) {
                            if (known.fileType != 5
                                    && known.communication != 1 && known.communication != 3) continue;
                            String mode = known.communication == 3
                                    ? getString(R.string.nfc_desfire_comm_mode_full)
                                    : known.communication == 1
                                        ? getString(R.string.nfc_desfire_comm_mode_mac)
                                        : known.communication == 0
                                            ? getString(R.string.nfc_desfire_comm_mode_plain)
                                            : getString(R.string.nfc_desfire_comm_mode_unsupported);
                            if ((known.fileType == 0 || known.fileType == 1) && known.dataSize > 0L) {
                                String fileLabel = getString(R.string.nfc_desfire_file_target,
                                        known.fileId, known.dataSize, mode);
                                files.add(new DesfireFileTarget(known.fileId, known.fileType,
                                        known.dataSize, 0L, 0L, known.communication, fileLabel));
                            } else if (known.fileType == 2
                                    && known.lowerLimit != Long.MIN_VALUE
                                    && known.upperLimit != Long.MIN_VALUE
                                    && known.limitedCreditValue != Long.MIN_VALUE) {
                                String fileLabel = getString(R.string.nfc_desfire_value_file_target,
                                        known.fileId, known.lowerLimit, known.upperLimit,
                                        known.limitedCreditValue, yesNo(known.limitedCreditEnabled),
                                        yesNo(known.freeGetValueAllowed), mode);
                                files.add(new DesfireFileTarget(known.fileId, known.fileType,
                                        4L, 0L, 0L, known.communication, fileLabel));
                            } else if (known.fileType == 5 && known.transactionMacSettingsValid) {
                                String tmacMode = known.communication == 3
                                        ? getString(R.string.nfc_desfire_comm_mode_full)
                                        : known.communication == 1
                                            ? getString(R.string.nfc_desfire_comm_mode_mac)
                                            : known.communication == 0
                                                ? getString(R.string.nfc_desfire_comm_mode_plain)
                                                : getString(R.string.nfc_desfire_comm_mode_unsupported);
                                String keyType = known.transactionMacKeyType == 2
                                        ? getString(R.string.nfc_desfire_tmac_key_type_aes)
                                        : getString(R.string.nfc_desfire_tmac_key_type_unsupported,
                                                known.transactionMacKeyType);
                                String tmcLimit = known.transactionMacLimitEnabled
                                        ? Long.toString(known.transactionMacCounterLimit)
                                        : getString(R.string.nfc_desfire_tmac_limit_disabled);
                                String accessRights = getString(R.string.nfc_desfire_tmac_access_rights,
                                        known.readAccess, known.writeAccess,
                                        known.readWriteAccess, known.changeAccess);
                                String fileLabel = getString(R.string.nfc_desfire_tmac_file_target,
                                        known.fileId, keyType, known.transactionMacKeyVersion,
                                        tmcLimit, tmacMode, accessRights);
                                files.add(new DesfireFileTarget(known.fileId, known.fileType,
                                        12L, 0L, 0L, known.communication, fileLabel));
                            } else if ((known.fileType == 3 || known.fileType == 4)
                                    && known.recordSize > 0L && known.maxRecords > 0L
                                    && known.currentRecords <= known.maxRecords) {
                                int recordTypeName = known.fileType == 3
                                        ? R.string.nfc_desfire_linear_record_file
                                        : R.string.nfc_desfire_cyclic_record_file;
                                String fileLabel = getString(R.string.nfc_desfire_record_file_target,
                                        known.fileId, getString(recordTypeName), known.currentRecords,
                                        known.maxRecords, known.recordSize, mode);
                                files.add(new DesfireFileTarget(known.fileId, known.fileType,
                                        known.recordSize * known.currentRecords, known.recordSize,
                                        known.currentRecords, known.communication, fileLabel));
                            }
                        } else {
                            files.add(new DesfireFileTarget(fileId, -1, -1L, 0L, 0L, -1,
                                    getString(R.string.nfc_desfire_file_target_unknown, fileId)));
                        }
                    }
                }
                if (files.isEmpty()) {
                    files.add(new DesfireFileTarget(-1, -1, 0L, 0L, 0L, -1,
                            getString(R.string.nfc_desfire_auth_only_target)));
                }
                targets.add(new DesfireAuthTarget(app.aid, count, files,
                        getString(R.string.nfc_desfire_auth_app_target, Nfc.toHex(app.aid))));
            }
        }
        return targets;
    }

    private void updateMifarePlusSl1Card(MifareAdvancedReader.Result result, String tagId,
                                           boolean hasIsoDep) {
        boolean isPlus = result != null
                && result.family == MifareAdvancedReader.Result.FAMILY_PLUS;
        mifarePlusSl1Card.setVisibility(isPlus ? View.VISIBLE : View.GONE);
        mifarePlusSl1ResultView.setText("");
        mifarePlusSl1ResultView.setVisibility(View.GONE);
        if (!isPlus) {
            mifarePlusSl1ReadButton.setEnabled(false);
            mifarePlusSl1WriteButton.setEnabled(false);
            mifarePlusSl3AuthButton.setEnabled(false);
            return;
        }
        latestMifarePlusTagId = tagId;
        boolean available = result.plusClassicInterfaceAvailable
                && result.plusClassicSectorCount > 0;
        mifarePlusSl1ReadButton.setEnabled(available);
        mifarePlusSl1WriteButton.setEnabled(available);
        boolean sl3AuthAvailable = hasIsoDep && result.plusGeneration >= 1;
        mifarePlusSl3AuthButton.setEnabled(sl3AuthAvailable);
        if (available) {
            StringBuilder summary = new StringBuilder();
            summary.append(getString(R.string.nfc_mifare_adv_plus_generation,
                    mifarePlusGeneration(result))).append('\n');
            if (result.plusStorageBytes > 0) {
                summary.append(getString(R.string.nfc_mifare_adv_plus_capacity,
                        result.plusStorageBytes, result.plusStorageBytes / 1024)).append('\n');
            }
            summary.append(getString(R.string.nfc_mifare_plus_sl1_interface_available,
                    result.plusClassicSectorCount, result.plusClassicBlockCount));
            if (sl3AuthAvailable) summary.append("\n").append(getString(
                    R.string.nfc_mifare_plus_sl3_auth_available));
            mifarePlusSl1SummaryView.setText(summary.toString());
        } else {
            String summary = getString(R.string.nfc_mifare_plus_sl1_interface_unavailable);
            if (sl3AuthAvailable) summary += "\n" + getString(
                    R.string.nfc_mifare_plus_sl3_auth_available);
            mifarePlusSl1SummaryView.setText(summary);
        }
        mifarePlusSl1ResultView.setText("");
        mifarePlusSl1ResultView.setVisibility(View.GONE);
    }

    private void promptForMifarePlusSl3Authentication() {
        MifareAdvancedReader.Result verified = latestMifareAdvancedResult;
        if (verified == null || verified.family != MifareAdvancedReader.Result.FAMILY_PLUS
                || verified.plusGeneration < 1 || !latestTagSupportsIsoDep
                || latestMifarePlusTagId == null) {
            mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl3_unsupported);
            mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            return;
        }
        clearPendingMifarePlusSl3Authentication();
        View dialogView = getLayoutInflater().inflate(
                R.layout.dialog_nfc_mifare_plus_sl3_auth, null);
        EditText keyReferenceInput = dialogView.findViewById(
                R.id.nfc_mifare_plus_sl3_key_reference);
        EditText keyInput = dialogView.findViewById(R.id.nfc_mifare_plus_sl3_aes_key);
        EditText blockAddressInput = dialogView.findViewById(
                R.id.nfc_mifare_plus_sl3_block_address);
        EditText blockCountInput = dialogView.findViewById(
                R.id.nfc_mifare_plus_sl3_block_count);
        blockAddressInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        blockAddressInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(4)
        });
        blockCountInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        blockCountInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(2)
        });
        keyReferenceInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        keyReferenceInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(4)
        });
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(32)
        });
        mifarePlusSl3PromptOpen = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_mifare_plus_sl3_auth_dialog_title)
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, (d, which) -> {
                    keyReferenceInput.getText().clear();
                    keyInput.getText().clear();
                    blockAddressInput.getText().clear();
                    blockCountInput.getText().clear();
                })
                .setPositiveButton(R.string.nfc_mifare_plus_sl3_auth_button, null)
                .create();
        mifarePlusSl3Dialog = dialog;
        dialog.setOnDismissListener(d -> {
            mifarePlusSl3PromptOpen = false;
            keyReferenceInput.getText().clear();
            keyInput.getText().clear();
            blockAddressInput.getText().clear();
            blockCountInput.getText().clear();
            if (mifarePlusSl3Dialog == dialog) mifarePlusSl3Dialog = null;
            if (!lastReportContainsSensitiveData) {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    char[] referenceChars = new char[keyReferenceInput.length()];
                    keyReferenceInput.getText().getChars(0,
                            keyReferenceInput.length(), referenceChars, 0);
                    byte[] keyReference = parseExactHexBytes(referenceChars, 2);
                    Arrays.fill(referenceChars, '\0');
                    keyReferenceInput.getText().clear();
                    char[] keyChars = new char[keyInput.length()];
                    keyInput.getText().getChars(0, keyInput.length(), keyChars, 0);
                    byte[] key = parseDesfireAesKey(keyChars);
                    Arrays.fill(keyChars, '\0');
                    keyInput.getText().clear();
                    char[] blockChars = new char[blockAddressInput.length()];
                    blockAddressInput.getText().getChars(0,
                            blockAddressInput.length(), blockChars, 0);
                    byte[] blockBytes = parseExactHexBytes(blockChars, 2);
                    Arrays.fill(blockChars, '\0');
                    blockAddressInput.getText().clear();
                    String blockCountText = blockCountInput.getText().toString().trim();
                    blockCountInput.getText().clear();
                    int blockCount;
                    try {
                        blockCount = Integer.parseInt(blockCountText);
                    } catch (NumberFormatException invalidCount) {
                        blockCount = -1;
                    }
                    if (blockBytes == null) {
                        if (key != null) Arrays.fill(key, (byte) 0);
                        if (keyReference != null) Arrays.fill(keyReference, (byte) 0);
                        mifarePlusSl1ResultView.setText(
                                R.string.nfc_mifare_plus_sl3_bad_block_address);
                        mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                        return;
                    }
                    if (blockCount < 1 || blockCount > 8) {
                        if (key != null) Arrays.fill(key, (byte) 0);
                        if (keyReference != null) Arrays.fill(keyReference, (byte) 0);
                        mifarePlusSl1ResultView.setText(
                                R.string.nfc_mifare_plus_sl3_bad_block_count);
                        mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                        return;
                    }
                    int blockAddress = ((blockBytes[0] & 0xFF) << 8)
                            | (blockBytes[1] & 0xFF);
                    Arrays.fill(blockBytes, (byte) 0);
                    int maxBlocks = verified.plusStorageBytes > 0
                            ? verified.plusStorageBytes / 16 : 0;
                    if (maxBlocks <= 0 || blockAddress >= maxBlocks
                            || blockCount > (maxBlocks - blockAddress)) {
                        if (key != null) Arrays.fill(key, (byte) 0);
                        if (keyReference != null) Arrays.fill(keyReference, (byte) 0);
                        mifarePlusSl1ResultView.setText(
                                R.string.nfc_mifare_plus_sl3_bad_block_address);
                        mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                        return;
                    }
                    if (keyReference == null) {
                        if (key != null) Arrays.fill(key, (byte) 0);
                        mifarePlusSl1ResultView.setText(
                                R.string.nfc_mifare_plus_sl3_bad_key_reference);
                        mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                        return;
                    }
                    if (key == null) {
                        Arrays.fill(keyReference, (byte) 0);
                        mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl3_bad_key);
                        mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                        return;
                    }
                    pendingMifarePlusSl3Key = key;
                    pendingMifarePlusSl3KeyReference = keyReference;
                    pendingMifarePlusSl3BlockAddress = blockAddress;
                    pendingMifarePlusSl3BlockCount = blockCount;
                    pendingMifarePlusSl3TagId = latestMifarePlusTagId;
                    pendingMifarePlusSl3ExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
                    desfireAuthHandler.removeCallbacks(mifarePlusSl3ExpiryRunnable);
                    desfireAuthHandler.postDelayed(mifarePlusSl3ExpiryRunnable, 30_000L);
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl3_auth_retap);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_mifare_plus_sl3_auth_retap);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void authenticateMifarePlusSl3OnTap(Tag tag,
            MifareAdvancedReader.Result verifiedPlus, byte[] keyReference, byte[] key,
            int readBlockAddress, int readBlockCount) {
        MifarePlusSl3Authenticator.Result result =
                MifarePlusSl3Authenticator.authenticateAndReadPlainMacBlocks(
                        tag, verifiedPlus, keyReference, key, readBlockAddress, readBlockCount);
        String output;
        if (result.isSuccess() && result.readBlockData != null) {
            int returnedBlocks = result.readBlockData.length / 16;
            output = getString(R.string.nfc_mifare_plus_sl3_read_success,
                    Nfc.toHex(result.keyReference),
                    String.format(Locale.US, "%04X", result.readBlockAddress),
                    String.format(Locale.US, "%04X", result.readBlockAddress + returnedBlocks - 1),
                    returnedBlocks, Nfc.toHex(result.transactionIdentifier),
                    Nfc.toHex(result.piccCapabilities), Nfc.toHex(result.pcdCapabilities),
                    formatMifarePlusSl3BlockData(result.readBlockData, result.readBlockAddress));
        } else if (result.code == MifarePlusSl3Authenticator.Result.SECURE_READ_MAC_FAILED) {
            output = getString(R.string.nfc_mifare_plus_sl3_read_mac_failed);
        } else if (result.code == MifarePlusSl3Authenticator.Result.SECURE_READ_FAILED) {
            output = getString(R.string.nfc_mifare_plus_sl3_read_failed,
                    result.readStatus < 0 ? "--"
                            : String.format(Locale.US, "%02X", result.readStatus));
        } else if (result.code == MifarePlusSl3Authenticator.Result.INVALID_REQUEST) {
            output = getString(R.string.nfc_mifare_plus_sl3_unsupported);
        } else if (result.code == MifarePlusSl3Authenticator.Result.UNSUPPORTED_TAG) {
            output = getString(R.string.nfc_mifare_plus_sl3_unsupported);
        } else if (result.code == MifarePlusSl3Authenticator.Result.AUTHENTICATION_REJECTED) {
            output = getString(R.string.nfc_mifare_plus_sl3_auth_rejected,
                    result.firstStatus < 0 ? "--" : String.format(Locale.US, "%02X", result.firstStatus),
                    result.secondStatus < 0 ? "--" : String.format(Locale.US, "%02X", result.secondStatus));
        } else if (result.code == MifarePlusSl3Authenticator.Result.CARD_RESPONSE_INVALID) {
            output = getString(R.string.nfc_mifare_plus_sl3_bad_response);
        } else {
            output = getString(R.string.nfc_mifare_plus_sl3_communication_failed);
        }
        if (result.keyReference != null) Arrays.fill(result.keyReference, (byte) 0);
        if (result.transactionIdentifier != null) Arrays.fill(result.transactionIdentifier, (byte) 0);
        if (result.piccCapabilities != null) Arrays.fill(result.piccCapabilities, (byte) 0);
        if (result.pcdCapabilities != null) Arrays.fill(result.pcdCapabilities, (byte) 0);
        if (result.readBlockData != null) Arrays.fill(result.readBlockData, (byte) 0);
        String finalOutput = output;
        runOnUiThread(() -> {
            mifarePlusSl1ResultView.setText(finalOutput);
            mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            statusView.setText(result.isSuccess() && result.readBlockData != null
                    ? R.string.nfc_mifare_plus_sl3_read_success_status
                    : R.string.nfc_mifare_plus_sl3_auth_failed_status);
        });
    }

    private String formatMifarePlusSl3BlockData(byte[] data, int firstBlock) {
        if (data == null || data.length == 0 || (data.length % 16) != 0) return "";
        StringBuilder text = new StringBuilder();
        for (int offset = 0; offset < data.length; offset += 16) {
            if (text.length() > 0) text.append('\n');
            byte[] block = Arrays.copyOfRange(data, offset, offset + 16);
            text.append(getString(R.string.nfc_mifare_plus_sl3_block_line,
                    String.format(Locale.US, "%04X", firstBlock + offset / 16),
                    Nfc.toHex(block)));
            Arrays.fill(block, (byte) 0);
        }
        return text.toString();
    }

    private static byte[] parseExactHexBytes(char[] value, int byteCount) {
        if (value == null || value.length != byteCount * 2) return null;
        byte[] result = new byte[byteCount];
        for (int i = 0; i < byteCount; i++) {
            int high = asciiHexDigit(value[i * 2]);
            int low = asciiHexDigit(value[i * 2 + 1]);
            if (high < 0 || low < 0) {
                Arrays.fill(result, (byte) 0);
                return null;
            }
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private void clearPendingMifarePlusSl3Authentication() {
        desfireAuthHandler.removeCallbacks(mifarePlusSl3ExpiryRunnable);
        byte[] key = pendingMifarePlusSl3Key;
        pendingMifarePlusSl3Key = null;
        if (key != null) Arrays.fill(key, (byte) 0);
        byte[] keyReference = pendingMifarePlusSl3KeyReference;
        pendingMifarePlusSl3KeyReference = null;
        if (keyReference != null) Arrays.fill(keyReference, (byte) 0);
        pendingMifarePlusSl3BlockAddress = -1;
        pendingMifarePlusSl3BlockCount = 0;
        pendingMifarePlusSl3TagId = null;
        pendingMifarePlusSl3ExpiresAt = 0L;
    }

    private void promptForMifarePlusSl1Read() {
        promptForMifarePlusSl1Operation(false);
    }

    private void promptForMifarePlusSl1Write() {
        promptForMifarePlusSl1Operation(true);
    }

    private void promptForMifarePlusSl1Operation(boolean write) {
        MifareAdvancedReader.Result result = latestMifareAdvancedResult;
        if (result == null || result.family != MifareAdvancedReader.Result.FAMILY_PLUS
                || !result.plusClassicInterfaceAvailable || latestMifarePlusTagId == null) {
            mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_interface_unavailable);
            mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            return;
        }

        clearPendingMifarePlusAuthentication();
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_nfc_mifare_plus_sl1, null);
        EditText sectorInput = dialogView.findViewById(R.id.nfc_mifare_plus_sl1_sector);
        EditText blockOffsetInput = dialogView.findViewById(R.id.nfc_mifare_plus_sl1_block_offset);
        EditText blockDataInput = dialogView.findViewById(R.id.nfc_mifare_plus_sl1_block_data);
        Spinner keyTypeSpinner = dialogView.findViewById(R.id.nfc_mifare_plus_sl1_key_type);
        EditText keyInput = dialogView.findViewById(R.id.nfc_mifare_plus_sl1_key);
        TextView introView = dialogView.findViewById(R.id.nfc_mifare_plus_sl1_dialog_intro);
        ArrayAdapter<CharSequence> keyTypeAdapter = ArrayAdapter.createFromResource(this,
                R.array.nfc_mifare_plus_key_types, android.R.layout.simple_spinner_item);
        keyTypeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        keyTypeSpinner.setAdapter(keyTypeAdapter);
        sectorInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(12)
        });
        blockOffsetInput.setVisibility(write ? View.VISIBLE : View.GONE);
        blockDataInput.setVisibility(write ? View.VISIBLE : View.GONE);
        blockOffsetInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        blockDataInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        blockDataInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(32)
        });
        introView.setText(write ? R.string.nfc_mifare_plus_sl1_write_dialog_intro
                : R.string.nfc_mifare_plus_sl1_dialog_intro);

        mifarePlusSl1PromptOpen = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(write ? R.string.nfc_mifare_plus_sl1_write_dialog_title
                        : R.string.nfc_mifare_plus_sl1_dialog_title)
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, (d, which) -> {
                    mifarePlusSl1PromptOpen = false;
                    keyInput.getText().clear();
                    blockDataInput.getText().clear();
                })
                .setPositiveButton(write ? R.string.nfc_mifare_plus_sl1_write_button
                        : android.R.string.ok, null)
                .create();
        mifarePlusSl1Dialog = dialog;
        dialog.setOnDismissListener(d -> {
            mifarePlusSl1PromptOpen = false;
            keyInput.getText().clear();
            blockDataInput.getText().clear();
            if (mifarePlusSl1Dialog == dialog) mifarePlusSl1Dialog = null;
            if (!lastReportContainsSensitiveData) {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int sector;
            try {
                String sectorText = sectorInput.getText().toString().trim();
                if (sectorText.isEmpty()) throw new NumberFormatException();
                sector = Integer.parseInt(sectorText);
            } catch (NumberFormatException invalid) {
                mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_bad_sector);
                mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                return;
            }
            if (sector < 0 || sector >= result.plusClassicSectorCount) {
                mifarePlusSl1ResultView.setText(getString(
                        R.string.nfc_mifare_plus_sl1_sector_range, result.plusClassicSectorCount - 1));
                mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                return;
            }

            int blockOffset = -1;
            byte[] blockData = null;
            if (write) {
                try {
                    String offsetText = blockOffsetInput.getText().toString().trim();
                    if (offsetText.isEmpty()) throw new NumberFormatException();
                    blockOffset = Integer.parseInt(offsetText);
                } catch (NumberFormatException invalid) {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_bad_block_offset);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    return;
                }
                if (blockOffset < 0 || blockOffset > 14) {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_bad_block_offset);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    return;
                }
                char[] dataChars = new char[blockDataInput.length()];
                blockDataInput.getText().getChars(0, blockDataInput.length(), dataChars, 0);
                blockData = parseMifarePlusSl1BlockData(dataChars);
                Arrays.fill(dataChars, '\0');
                blockDataInput.getText().clear();
                if (blockData == null) {
                    mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_bad_block_data);
                    mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                    return;
                }
            }

            char[] keyChars = new char[keyInput.length()];
            keyInput.getText().getChars(0, keyInput.length(), keyChars, 0);
            byte[] key = parseMifarePlusSl1Key(keyChars);
            Arrays.fill(keyChars, '\0');
            keyInput.getText().clear();
            if (key == null) {
                if (blockData != null) Arrays.fill(blockData, (byte) 0);
                mifarePlusSl1ResultView.setText(R.string.nfc_mifare_plus_sl1_bad_key);
                mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                return;
            }

            clearPendingMifarePlusAuthentication();
            pendingMifarePlusKey = key;
            pendingMifarePlusSector = sector;
            pendingMifarePlusKeyB = keyTypeSpinner.getSelectedItemPosition() == 1;
            pendingMifarePlusWrite = write;
            pendingMifarePlusBlockOffset = blockOffset;
            pendingMifarePlusWriteData = blockData;
            pendingMifarePlusTagId = latestMifarePlusTagId;
            pendingMifarePlusExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
            desfireAuthHandler.removeCallbacks(mifarePlusSl1ExpiryRunnable);
            desfireAuthHandler.postDelayed(mifarePlusSl1ExpiryRunnable, 30_000L);
            int message = write ? R.string.nfc_mifare_plus_sl1_write_retap
                    : R.string.nfc_mifare_plus_sl1_retap;
            mifarePlusSl1ResultView.setText(message);
            mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            statusView.setText(message);
            mifarePlusSl1PromptOpen = false;
            dialog.dismiss();
        }));
        dialog.show();
    }

    private static byte[] parseMifarePlusSl1Key(char[] value) {
        if (value == null || value.length != 12) return null;
        byte[] result = new byte[6];
        for (int i = 0; i < 6; i++) {
            int high = asciiHexDigit(value[i * 2]);
            int low = asciiHexDigit(value[i * 2 + 1]);
            if (high < 0 || low < 0) {
                Arrays.fill(result, (byte) 0);
                return null;
            }
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private static byte[] parseMifarePlusSl1BlockData(char[] value) {
        if (value == null || value.length != 32) return null;
        byte[] result = new byte[16];
        for (int i = 0; i < 16; i++) {
            int high = asciiHexDigit(value[i * 2]);
            int low = asciiHexDigit(value[i * 2 + 1]);
            if (high < 0 || low < 0) {
                Arrays.fill(result, (byte) 0);
                return null;
            }
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private void readMifarePlusSl1OnTap(Tag tag, int sector, boolean keyB, byte[] key) {
        // Re-confirm GetVersion on the actual authentication tap. UID matching alone is not
        // treated as proof that the card is the same MIFARE Plus product/profile.
        MifareAdvancedReader.Result currentProfile = null;
        try {
            currentProfile = MifareAdvancedReader.inspect(tag, false);
        } catch (RuntimeException ignored) {
            // The supplied key is still cleared below when the unconfirmed profile is rejected.
        }
        MifareAdvancedReader.PlusSl1ReadResult result;
        if (currentProfile == null
                || currentProfile.family != MifareAdvancedReader.Result.FAMILY_PLUS
                || !currentProfile.versionConfirmed
                || !currentProfile.plusClassicInterfaceAvailable) {
            Arrays.fill(key, (byte) 0);
            result = new MifareAdvancedReader.PlusSl1ReadResult(
                    MifareAdvancedReader.PlusSl1ReadResult.UNSUPPORTED_TAG,
                    sector, keyB, null, null);
        } else {
            latestMifareAdvancedResult = currentProfile;
            result = MifareAdvancedReader.readPlusSl1Sector(tag, currentProfile,
                    sector, keyB, key);
        }
        runOnUiThread(() -> {
            try {
                String output;
                if (result.isSuccess()) {
                    String keyType = getString(keyB
                            ? R.string.nfc_mifare_plus_sl1_key_b
                            : R.string.nfc_mifare_plus_sl1_key_a);
                    StringBuilder report = new StringBuilder(getString(
                            R.string.nfc_mifare_plus_sl1_read_success,
                            result.sector, keyType, result.blockNumbers.length));
                    for (int i = 0; i < result.blockNumbers.length; i++) {
                        report.append('\n');
                        appendReadableBlock(report, result.blockNumbers[i], result.blocks[i]);
                    }
                    output = report.toString();
                    getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    lastReportContainsSensitiveData = true;
                } else if (result.code == MifareAdvancedReader.PlusSl1ReadResult.AUTHENTICATION_REJECTED) {
                    output = getString(R.string.nfc_mifare_plus_sl1_auth_rejected);
                } else if (result.code == MifareAdvancedReader.PlusSl1ReadResult.UNSUPPORTED_INTERFACE
                        || result.code == MifareAdvancedReader.PlusSl1ReadResult.UNSUPPORTED_TAG) {
                    output = getString(R.string.nfc_mifare_plus_sl1_interface_unavailable);
                } else if (result.code == MifareAdvancedReader.PlusSl1ReadResult.INVALID_REQUEST) {
                    output = getString(R.string.nfc_mifare_plus_sl1_bad_sector);
                } else {
                    output = getString(R.string.nfc_mifare_plus_sl1_read_failed);
                }
                mifarePlusSl1ResultView.setText(output);
                mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
                statusView.setText(result.isSuccess()
                        ? R.string.nfc_mifare_plus_sl1_read_complete
                        : R.string.nfc_mifare_plus_sl1_read_failed);
                if (result.isSuccess()) {
                    lastReport = (lastReport.isEmpty() ? "" : lastReport + "\n\n")
                            + output;
                    copyButton.setEnabled(true);
                }
            } finally {
                result.clear();
            }
        });
    }

    private void writeMifarePlusSl1OnTap(Tag tag, int sector, int blockOffset, boolean keyB,
                                             byte[] key, byte[] data) {
        MifareAdvancedReader.Result currentProfile = null;
        MifareAdvancedReader.PlusSl1WriteResult result;
        try {
            // Re-confirm the product identity and Classic-compatible SL1 interface on the write tap.
            currentProfile = MifareAdvancedReader.inspect(tag, false);
            if (currentProfile == null
                    || currentProfile.family != MifareAdvancedReader.Result.FAMILY_PLUS
                    || !currentProfile.versionConfirmed
                    || !currentProfile.plusClassicInterfaceAvailable) {
                if (key != null) Arrays.fill(key, (byte) 0);
                result = new MifareAdvancedReader.PlusSl1WriteResult(
                        MifareAdvancedReader.PlusSl1WriteResult.UNSUPPORTED_TAG,
                        sector, -1, keyB, false);
            } else {
                latestMifareAdvancedResult = currentProfile;
                result = MifareAdvancedReader.writePlusSl1DataBlock(
                        tag, currentProfile, sector, blockOffset, keyB, key, data);
            }
        } catch (RuntimeException failure) {
            if (key != null) Arrays.fill(key, (byte) 0);
            result = new MifareAdvancedReader.PlusSl1WriteResult(
                    MifareAdvancedReader.PlusSl1WriteResult.WRITE_FAILED,
                    sector, -1, keyB, false);
        } finally {
            if (data != null) Arrays.fill(data, (byte) 0);
        }

        final MifareAdvancedReader.PlusSl1WriteResult finalResult = result;
        runOnUiThread(() -> {
            String output;
            if (finalResult.isSuccess()) {
                output = getString(R.string.nfc_mifare_plus_sl1_write_success,
                        finalResult.sector, blockOffset, finalResult.blockNumber);
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                lastReportContainsSensitiveData = true;
                lastReport = (lastReport.isEmpty() ? "" : lastReport + "\n\n") + output;
                copyButton.setEnabled(true);
            } else if (finalResult.code == MifareAdvancedReader.PlusSl1WriteResult.AUTHENTICATION_REJECTED) {
                output = getString(R.string.nfc_mifare_plus_sl1_auth_rejected);
            } else if (finalResult.code == MifareAdvancedReader.PlusSl1WriteResult.INVALID_REQUEST) {
                output = getString(R.string.nfc_mifare_plus_sl1_bad_block_offset);
            } else if (finalResult.code == MifareAdvancedReader.PlusSl1WriteResult.UNSUPPORTED_INTERFACE
                    || finalResult.code == MifareAdvancedReader.PlusSl1WriteResult.UNSUPPORTED_TAG) {
                output = getString(R.string.nfc_mifare_plus_sl1_interface_unavailable);
            } else if (finalResult.rollbackVerified) {
                output = getString(R.string.nfc_mifare_plus_sl1_write_failed_restored);
            } else if (finalResult.code == MifareAdvancedReader.PlusSl1WriteResult.VERIFY_FAILED
                    || finalResult.code == MifareAdvancedReader.PlusSl1WriteResult.WRITE_FAILED) {
                output = getString(R.string.nfc_mifare_plus_sl1_write_failed_restore_unknown);
            } else {
                output = getString(R.string.nfc_mifare_plus_sl1_write_failed);
            }
            mifarePlusSl1ResultView.setText(output);
            mifarePlusSl1ResultView.setVisibility(View.VISIBLE);
            statusView.setText(finalResult.isSuccess()
                    ? R.string.nfc_mifare_plus_sl1_write_complete
                    : R.string.nfc_mifare_plus_sl1_write_failed);
        });
    }

    private void clearPendingMifarePlusAuthentication() {
        desfireAuthHandler.removeCallbacks(mifarePlusSl1ExpiryRunnable);
        byte[] key = pendingMifarePlusKey;
        pendingMifarePlusKey = null;
        if (key != null) Arrays.fill(key, (byte) 0);
        pendingMifarePlusSector = -1;
        pendingMifarePlusKeyB = false;
        pendingMifarePlusWrite = false;
        pendingMifarePlusBlockOffset = -1;
        byte[] writeData = pendingMifarePlusWriteData;
        pendingMifarePlusWriteData = null;
        if (writeData != null) Arrays.fill(writeData, (byte) 0);
        pendingMifarePlusTagId = null;
        pendingMifarePlusExpiresAt = 0L;
    }

    private void updateDesfireAuthenticationCard(MifareAdvancedReader.Result result, String tagId) {
        latestMifareAdvancedResult = result;
        latestDesfireTagId = tagId;
        boolean isDesfire = result != null
                && result.family == MifareAdvancedReader.Result.FAMILY_DESFIRE;
        desfireAuthCard.setVisibility(isDesfire ? View.VISIBLE : View.GONE);
        desfireAuthResultView.setText("");
        desfireAuthResultView.setVisibility(View.GONE);
        desfireCatalogView.setText(isDesfire ? buildDesfireCatalogSummary(result) : "");
        if (!isDesfire) {
            desfireAuthButton.setEnabled(false);
            return;
        }
        List<DesfireAuthTarget> targets = getDesfireAesTargets(result);
        desfireAuthButton.setEnabled(!targets.isEmpty());
        desfireAuthSummaryView.setText(targets.isEmpty()
                ? R.string.nfc_desfire_auth_no_aes_target
                : R.string.nfc_desfire_auth_summary);
    }

    /** Build an easy-to-scan application/file catalogue from metadata already read from DESFire. */
    private String buildDesfireCatalogSummary(MifareAdvancedReader.Result result) {
        if (result == null || !result.catalogSupported) {
            return getString(R.string.nfc_reader_desfire_catalog_unavailable);
        }
        if (!result.applicationListAvailable) {
            return result.applicationListStatus >= 0
                    ? getString(R.string.nfc_mifare_adv_app_list_unavailable,
                            String.format(Locale.ROOT, "%04X", result.applicationListStatus))
                    : getString(R.string.nfc_mifare_adv_app_list_unavailable_unknown);
        }
        if (result.applications == null || result.applications.isEmpty()) {
            return getString(R.string.nfc_reader_desfire_no_applications);
        }
        StringBuilder out = new StringBuilder();
        out.append(getString(R.string.nfc_mifare_adv_app_count,
                result.reportedApplicationCount));
        for (MifareAdvancedReader.Application app : result.applications) {
            if (app == null || app.aid == null) continue;
            out.append("\n\n").append(getString(R.string.nfc_mifare_adv_app_aid,
                    Nfc.toHex(app.aid)));
            if (app.keySettings != null && app.keySettings.length >= 2) {
                int keyInfo = app.keySettings[1] & 0xFF;
                out.append('\n').append(getString(R.string.nfc_mifare_adv_key_algorithm,
                        mifareDesfireKeyAlgorithm(MifareAdvancedReader.keyAlgorithmCode(keyInfo)),
                        MifareAdvancedReader.applicationKeyCount(keyInfo)));
            }
            if (!app.fileListAvailable) {
                out.append('\n').append(app.fileListStatus >= 0
                        ? getString(R.string.nfc_mifare_adv_file_list_unavailable,
                            String.format(Locale.ROOT, "%04X", app.fileListStatus))
                        : getString(R.string.nfc_mifare_adv_file_list_unavailable_unknown));
                continue;
            }
            out.append('\n').append(getString(R.string.nfc_mifare_adv_file_count,
                    app.reportedFileCount));
            if (app.files == null || app.files.isEmpty()) {
                out.append('\n').append(getString(R.string.nfc_reader_desfire_no_file_metadata));
                continue;
            }
            for (MifareAdvancedReader.FileInfo file : app.files) {
                if (file == null) continue;
                out.append("\n  ").append(getString(R.string.nfc_mifare_adv_file_line,
                        String.format(Locale.ROOT, "%02X", file.fileId),
                        mifareDesfireFileType(file.fileType),
                        mifareDesfireCommunication(file.communication)));
                if (file.readWriteAccess >= 0 && file.changeAccess >= 0
                        && file.readAccess >= 0 && file.writeAccess >= 0) {
                    out.append('\n').append(getString(R.string.nfc_mifare_adv_file_access,
                            mifareDesfireAccess(file.readWriteAccess),
                            mifareDesfireAccess(file.changeAccess),
                            mifareDesfireAccess(file.readAccess),
                            mifareDesfireAccess(file.writeAccess)));
                }
                if (file.dataSize >= 0) {
                    out.append('\n').append(getString(R.string.nfc_mifare_adv_file_size,
                            file.dataSize));
                } else if (file.recordSize >= 0 && file.maxRecords >= 0
                        && file.currentRecords >= 0) {
                    out.append('\n').append(getString(R.string.nfc_mifare_adv_record_info,
                            file.recordSize, file.currentRecords, file.maxRecords));
                }
                if (file.fileType == 2 && file.lowerLimit != Long.MIN_VALUE
                        && file.upperLimit != Long.MIN_VALUE
                        && file.limitedCreditValue != Long.MIN_VALUE) {
                    out.append('\n').append(getString(R.string.nfc_mifare_adv_value_file_limits,
                            file.lowerLimit, file.upperLimit, file.limitedCreditValue,
                            yesNo(file.limitedCreditEnabled), yesNo(file.freeGetValueAllowed)));
                }
            }
            if (app.files.size() < app.reportedFileCount || app.filesTruncated
                    || app.fileListMalformed) {
                out.append('\n').append(getString(R.string.nfc_mifare_adv_file_list_truncated));
            }
        }
        if (result.applicationsTruncated) {
            out.append("\n\n").append(getString(R.string.nfc_mifare_adv_app_list_truncated));
        }
        return out.toString();
    }

    private void promptForDesfireAesKey() {
        MifareAdvancedReader.Result result = latestMifareAdvancedResult;
        List<DesfireAuthTarget> targets = getDesfireAesTargets(result);
        if (targets.isEmpty() || latestDesfireTagId == null) {
            desfireAuthResultView.setText(R.string.nfc_desfire_auth_no_aes_target);
            desfireAuthResultView.setVisibility(View.VISIBLE);
            return;
        }

        // A new prompt supersedes any pending authentication request and erases its key.
        clearPendingDesfireAuthentication();
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_nfc_desfire_auth, null);
        Spinner applicationSpinner = dialogView.findViewById(R.id.nfc_desfire_auth_application);
        Spinner fileSpinner = dialogView.findViewById(R.id.nfc_desfire_auth_file);
        EditText keyNumberInput = dialogView.findViewById(R.id.nfc_desfire_auth_key_number);
        EditText aesKeyInput = dialogView.findViewById(R.id.nfc_desfire_auth_aes_key);
        EditText writeDataInput = dialogView.findViewById(R.id.nfc_desfire_auth_write_data);
        List<String> labels = new ArrayList<>();
        for (DesfireAuthTarget target : targets) labels.add(target.label);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                R.layout.item_nfc_desfire_app_spinner,
                R.id.nfc_desfire_spinner_text, labels);
        adapter.setDropDownViewResource(R.layout.item_nfc_desfire_app_spinner_dropdown);
        applicationSpinner.setAdapter(adapter);
        updateDesfireFileSpinner(fileSpinner, targets.get(0));
        applicationSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < targets.size()) {
                    updateDesfireFileSpinner(fileSpinner, targets.get(position));
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        keyNumberInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        aesKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        desfireAuthPromptOpen = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_desfire_auth_dialog_title)
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, (d, which) -> {
                    desfireAuthPromptOpen = false;
                    aesKeyInput.getText().clear();
                    writeDataInput.getText().clear();
                })
                .setPositiveButton(android.R.string.ok, null)
                .create();
        desfireAuthDialog = dialog;
        dialog.setOnDismissListener(d -> {
            desfireAuthPromptOpen = false;
            aesKeyInput.getText().clear();
            writeDataInput.getText().clear();
            if (desfireAuthDialog == dialog) desfireAuthDialog = null;
            if (!lastReportContainsSensitiveData) {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int selectedIndex = applicationSpinner.getSelectedItemPosition();
            if (selectedIndex < 0 || selectedIndex >= targets.size()) return;
            DesfireAuthTarget target = targets.get(selectedIndex);
            int keyNumber;
            try {
                String keyNumberText = keyNumberInput.getText().toString().trim();
                if (keyNumberText.isEmpty()) throw new NumberFormatException();
                keyNumber = Integer.parseInt(keyNumberText);
            } catch (NumberFormatException invalid) {
                desfireAuthResultView.setText(R.string.nfc_desfire_auth_bad_key_number);
                desfireAuthResultView.setVisibility(View.VISIBLE);
                return;
            }
            if (keyNumber < 0 || keyNumber >= target.keyCount || keyNumber > 13) {
                desfireAuthResultView.setText(R.string.nfc_desfire_auth_bad_key_number);
                desfireAuthResultView.setVisibility(View.VISIBLE);
                return;
            }
            char[] keyChars = new char[aesKeyInput.length()];
            aesKeyInput.getText().getChars(0, aesKeyInput.length(), keyChars, 0);
            byte[] key = parseDesfireAesKey(keyChars);
            Arrays.fill(keyChars, '\0');
            aesKeyInput.getText().clear();
            if (key == null) {
                desfireAuthResultView.setText(R.string.nfc_desfire_auth_bad_key_format);
                desfireAuthResultView.setVisibility(View.VISIBLE);
                return;
            }
            int selectedFileIndex = fileSpinner.getSelectedItemPosition();
            if (selectedFileIndex < 0 || selectedFileIndex >= target.files.size()) {
                Arrays.fill(key, (byte) 0);
                desfireAuthResultView.setText(R.string.nfc_desfire_auth_no_file_target);
                desfireAuthResultView.setVisibility(View.VISIBLE);
                return;
            }
            byte[] writeData = null;
            String writeHex = writeDataInput.getText().toString().trim();
            if (!writeHex.isEmpty()) {
                writeData = parseDesfireWriteData(writeHex);
                if (writeData == null) {
                    Arrays.fill(key, (byte) 0);
                    desfireAuthResultView.setText(R.string.nfc_desfire_auth_write_data_invalid);
                    desfireAuthResultView.setVisibility(View.VISIBLE);
                    return;
                }
            }
            clearPendingDesfireAuthentication();
            pendingDesfireAesKey = key;
            pendingDesfireAid = target.aid.clone();
            pendingDesfireKeyNumber = keyNumber;
            pendingDesfireFileId = target.files.get(selectedFileIndex).fileId;
            pendingDesfireWriteData = writeData;
            pendingDesfireTagId = latestDesfireTagId;
            pendingDesfireAuthExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
            desfireAuthHandler.removeCallbacks(desfireAuthExpiryRunnable);
            desfireAuthHandler.postDelayed(desfireAuthExpiryRunnable, 30_000L);
            desfireAuthResultView.setText(R.string.nfc_desfire_auth_retap);
            desfireAuthResultView.setVisibility(View.VISIBLE);
            statusView.setText(R.string.nfc_desfire_auth_retap);
            desfireAuthPromptOpen = false;
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void updateDesfireFileSpinner(Spinner fileSpinner, DesfireAuthTarget target) {
        List<String> labels = new ArrayList<>();
        if (target != null && target.files != null) {
            for (DesfireFileTarget file : target.files) labels.add(file.label);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                R.layout.item_nfc_desfire_app_spinner,
                R.id.nfc_desfire_spinner_text, labels);
        adapter.setDropDownViewResource(R.layout.item_nfc_desfire_app_spinner_dropdown);
        fileSpinner.setAdapter(adapter);
        fileSpinner.setEnabled(labels.size() > 1
                || (target != null && target.files != null && !target.files.isEmpty()
                    && target.files.get(0).fileId >= 0));
    }

    private static byte[] parseDesfireWriteData(String value) {
        if (value == null) return null;
        String compact = value.replaceAll("(?i)[\\s:_-]", "");
        if (compact.length() < 2 || (compact.length() & 1) != 0
                || compact.length() > 256) return null;
        byte[] result = new byte[compact.length() / 2];
        for (int i = 0; i < result.length; i++) {
            int high = asciiHexDigit(compact.charAt(i * 2));
            int low = asciiHexDigit(compact.charAt(i * 2 + 1));
            if (high < 0 || low < 0) {
                Arrays.fill(result, (byte) 0);
                return null;
            }
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private static byte[] parseDesfireAesKey(char[] value) {
        if (value == null || value.length != 32) return null;
        byte[] result = new byte[16];
        for (int i = 0; i < 16; i++) {
            int high = asciiHexDigit(value[i * 2]);
            int low = asciiHexDigit(value[i * 2 + 1]);
            if (high < 0 || low < 0) {
                Arrays.fill(result, (byte) 0);
                return null;
            }
            result[i] = (byte) ((high << 4) | low);
        }
        return result;
    }

    private static int asciiHexDigit(char value) {
        if (value >= '0' && value <= '9') return value - '0';
        if (value >= 'a' && value <= 'f') return value - 'a' + 10;
        if (value >= 'A' && value <= 'F') return value - 'A' + 10;
        return -1;
    }

    private void authenticateDesfireOnTap(Tag tag, byte[] aid, int keyNumber, int fileId,
                                          byte[] key, byte[] writeData) {
        final String targetAid = aid == null ? getString(R.string.nfc_reader_unknown) : Nfc.toHex(aid);
        MifareAdvancedReader.AuthenticationResult authResult;
        try {
            authResult = writeData == null
                    ? MifareAdvancedReader.authenticateAes(tag, aid, keyNumber, key, fileId)
                    : MifareAdvancedReader.writeAesDataFile(tag, aid, keyNumber, key, fileId, writeData);
        } finally {
            Arrays.fill(key, (byte) 0);
            if (aid != null) Arrays.fill(aid, (byte) 0);
            if (writeData != null) Arrays.fill(writeData, (byte) 0);
        }
        final int usedKeyNumber = keyNumber;
        runOnUiThread(() -> {
            int message;
            if (authResult.isSuccess()) {
                String success;
                int statusText;
                if (authResult.fileDataWritten && authResult.fileDataWriteVerified) {
                    success = getString(R.string.nfc_desfire_file_write_success,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            authResult.fileData == null ? 0 : authResult.fileData.length,
                            getString(authResult.communicationMode == 3
                                    ? R.string.nfc_desfire_comm_mode_full
                                    : R.string.nfc_desfire_comm_mode_mac));
                    statusText = R.string.nfc_desfire_file_write_status;
                    authResult.clearFileData();
                    getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    lastReportContainsSensitiveData = true;
                } else if (!authResult.ev2First && authResult.valueFile
                        && authResult.value != Long.MIN_VALUE) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : authResult.communicationMode == 1
                                ? R.string.nfc_desfire_comm_mode_mac
                                : R.string.nfc_desfire_comm_mode_plain);
                    success = getString(R.string.nfc_desfire_ev1_value_read_success,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            authResult.value, authResult.valueLowerLimit,
                            authResult.valueUpperLimit, authResult.valueLimitedCredit,
                            yesNo(authResult.valueLimitedCreditEnabled),
                            yesNo(authResult.valueFreeGetValueAllowed), mode);
                    statusText = R.string.nfc_desfire_value_read_status;
                    getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    lastReportContainsSensitiveData = true;
                } else if (!authResult.ev2First && authResult.recordFile
                        && authResult.fileDataRead && authResult.fileData != null) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : authResult.communicationMode == 1
                                ? R.string.nfc_desfire_comm_mode_mac
                                : R.string.nfc_desfire_comm_mode_plain);
                    String truncation = authResult.fileDataTruncated
                            ? getString(R.string.nfc_desfire_record_read_truncated) : "";
                    try {
                        String header = getString(R.string.nfc_desfire_ev1_record_read_success,
                                targetAid, usedKeyNumber, authResult.verifiedFileId,
                                authResult.recordsRead, authResult.totalRecords,
                                authResult.recordSize, authResult.fileData.length, mode, truncation);
                        success = header + "\n" + formatDesfireDataForDisplay(authResult.fileData);
                        statusText = R.string.nfc_desfire_auth_file_read_status;
                        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                        lastReportContainsSensitiveData = true;
                    } finally {
                        authResult.clearFileData();
                    }
                } else if (!authResult.ev2First && authResult.recordFile) {
                    success = getString(R.string.nfc_desfire_ev1_record_read_not_performed,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            authResult.recordsRead, authResult.totalRecords, authResult.recordSize);
                    statusText = R.string.nfc_desfire_auth_success_status_ev1;
                } else if (!authResult.ev2First && authResult.fileDataRead
                        && authResult.fileData != null) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : authResult.communicationMode == 1
                                ? R.string.nfc_desfire_comm_mode_mac
                                : R.string.nfc_desfire_comm_mode_plain);
                    String truncation = authResult.fileDataTruncated
                            ? getString(R.string.nfc_desfire_file_read_truncated) : "";
                    try {
                        String header = getString(R.string.nfc_desfire_ev1_file_read_success,
                                targetAid, usedKeyNumber, authResult.verifiedFileId,
                                authResult.fileData.length, authResult.fileSize, mode, truncation);
                        success = header + "\n" + formatDesfireDataForDisplay(authResult.fileData);
                        statusText = R.string.nfc_desfire_auth_file_read_status;
                        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                        lastReportContainsSensitiveData = true;
                    } finally {
                        authResult.clearFileData();
                    }
                } else if (!authResult.ev2First) {
                    success = getString(R.string.nfc_desfire_auth_success_ev1, targetAid, usedKeyNumber);
                    statusText = R.string.nfc_desfire_auth_success_status_ev1;
                } else if (authResult.transactionMacFile) {
                    String keyType = authResult.transactionMacKeyType == 2
                            ? getString(R.string.nfc_desfire_tmac_key_type_aes)
                            : getString(R.string.nfc_desfire_tmac_key_type_unsupported,
                                    authResult.transactionMacKeyType);
                    String tmcLimit = authResult.transactionMacLimitEnabled
                            ? Long.toString(authResult.transactionMacCounterLimit)
                            : getString(R.string.nfc_desfire_tmac_limit_disabled);
                    String common = getString(R.string.nfc_desfire_tmac_settings,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            keyType, authResult.transactionMacKeyVersion,
                            tmcLimit, yesNo(authResult.transactionMacExcludeUnauthenticated),
                            authResult.transactionMacReadAccess, authResult.transactionMacWriteAccess,
                            authResult.transactionMacReadWriteAccess, authResult.transactionMacChangeAccess);
                    if (authResult.fileDataRead && authResult.fileData != null
                            && authResult.fileData.length == 12) {
                        long tmc = (authResult.fileData[0] & 0xFFL)
                                | ((authResult.fileData[1] & 0xFFL) << 8)
                                | ((authResult.fileData[2] & 0xFFL) << 16)
                                | ((authResult.fileData[3] & 0xFFL) << 24);
                        byte[] tmv = Arrays.copyOfRange(authResult.fileData, 4, 12);
                        try {
                            String mode = authResult.communicationMode == 3
                                    ? getString(R.string.nfc_desfire_comm_mode_full)
                                    : authResult.communicationMode == 1
                                        ? getString(R.string.nfc_desfire_comm_mode_mac)
                                        : getString(R.string.nfc_desfire_comm_mode_plain);
                            String readDetail = getString(authResult.communicationMode == 0
                                    ? R.string.nfc_desfire_tmac_read_plain
                                    : R.string.nfc_desfire_tmac_read_secure,
                                    tmc, formatDesfireHex(tmv), mode);
                            String snapshotResult = authResult.communicationMode == 1
                                    || authResult.communicationMode == 3
                                    ? describeDesfireTmcSnapshot(targetAid, tmc)
                                    : getString(R.string.nfc_desfire_tmc_snapshot_unavailable);
                            success = common + "\n" + readDetail + "\n"
                                    + snapshotResult + "\n"
                                    + getString(R.string.nfc_desfire_tmac_transaction_state_note);
                            statusText = authResult.communicationMode == 0
                                    ? R.string.nfc_desfire_tmac_read_status_plain
                                    : R.string.nfc_desfire_tmac_read_status_secure;
                            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                            lastReportContainsSensitiveData = true;
                        } finally {
                            Arrays.fill(tmv, (byte) 0);
                            authResult.clearFileData();
                        }
                    } else {
                        success = common + "\n" + getString(authResult.transactionMacSettingsValid
                                ? R.string.nfc_desfire_tmac_data_not_read
                                : R.string.nfc_desfire_tmac_settings_invalid);
                        statusText = R.string.nfc_desfire_auth_success_status_ev2;
                    }
                } else if (authResult.valueFile && authResult.value != Long.MIN_VALUE) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : R.string.nfc_desfire_comm_mode_mac);
                    success = getString(R.string.nfc_desfire_value_read_success,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            authResult.value, authResult.valueLowerLimit,
                            authResult.valueUpperLimit, authResult.valueLimitedCredit,
                            yesNo(authResult.valueLimitedCreditEnabled),
                            yesNo(authResult.valueFreeGetValueAllowed), mode);
                    statusText = R.string.nfc_desfire_value_read_status;
                    getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    lastReportContainsSensitiveData = true;
                } else if (authResult.valueFile && authResult.secureMessagingVerified) {
                    success = getString(R.string.nfc_desfire_value_read_not_performed,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            authResult.valueLowerLimit, authResult.valueUpperLimit);
                    statusText = R.string.nfc_desfire_auth_success_status_ev2;
                } else if (authResult.recordFile && authResult.fileDataRead) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : R.string.nfc_desfire_comm_mode_mac);
                    String truncation = authResult.fileDataTruncated
                            ? getString(R.string.nfc_desfire_record_read_truncated) : "";
                    try {
                        String header = getString(R.string.nfc_desfire_record_read_success,
                                targetAid, usedKeyNumber, authResult.verifiedFileId,
                                authResult.recordsRead, authResult.totalRecords,
                                authResult.recordSize, authResult.fileData.length, mode, truncation);
                        success = header + "\n" + formatDesfireDataForDisplay(authResult.fileData);
                        statusText = R.string.nfc_desfire_auth_file_read_status;
                        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                        lastReportContainsSensitiveData = true;
                    } finally {
                        authResult.clearFileData();
                    }
                } else if (authResult.recordFile && authResult.secureMessagingVerified) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : authResult.communicationMode == 1
                                ? R.string.nfc_desfire_comm_mode_mac
                                : R.string.nfc_desfire_comm_mode_plain);
                    success = getString(R.string.nfc_desfire_record_read_not_performed,
                            targetAid, usedKeyNumber, authResult.verifiedFileId,
                            authResult.totalRecords, authResult.recordSize, mode);
                    statusText = R.string.nfc_desfire_auth_success_status_ev2;
                } else if (authResult.fileDataRead) {
                    String mode = getString(authResult.communicationMode == 3
                            ? R.string.nfc_desfire_comm_mode_full
                            : R.string.nfc_desfire_comm_mode_mac);
                    String truncation = authResult.fileDataTruncated
                            ? getString(R.string.nfc_desfire_file_read_truncated) : "";
                    try {
                        String header = getString(R.string.nfc_desfire_auth_file_read_success,
                                targetAid, usedKeyNumber, authResult.verifiedFileId,
                                authResult.fileData.length, authResult.fileSize, mode, truncation);
                        success = header + "\n" + formatDesfireDataForDisplay(authResult.fileData);
                        statusText = R.string.nfc_desfire_auth_file_read_status;
                        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                        lastReportContainsSensitiveData = true;
                    } finally {
                        authResult.clearFileData();
                    }
                } else if (authResult.secureMessagingVerified) {
                    success = getString(R.string.nfc_desfire_auth_success_ev2_settings_only,
                            targetAid, usedKeyNumber, authResult.verifiedFileId);
                    statusText = R.string.nfc_desfire_auth_success_status_ev2;
                } else {
                    success = getString(R.string.nfc_desfire_auth_success_ev2_no_file,
                            targetAid, usedKeyNumber);
                    statusText = R.string.nfc_desfire_auth_success_status_ev2_no_file;
                }
                desfireAuthResultView.setText(success);
                desfireAuthResultView.setVisibility(View.VISIBLE);
                statusView.setText(statusText);
                lastReport = (lastReport.isEmpty() ? "" : lastReport + "\n\n") + success;
                copyButton.setEnabled(true);
                return;
            }
            switch (authResult.code) {
                case MifareAdvancedReader.AuthenticationResult.UNSUPPORTED_TAG:
                    message = R.string.nfc_desfire_auth_not_desfire; break;
                case MifareAdvancedReader.AuthenticationResult.APP_SELECT_FAILED:
                    message = R.string.nfc_desfire_auth_no_application; break;
                case MifareAdvancedReader.AuthenticationResult.KEY_SETTINGS_UNAVAILABLE:
                    message = R.string.nfc_desfire_auth_settings_unavailable; break;
                case MifareAdvancedReader.AuthenticationResult.UNSUPPORTED_KEY_TYPE:
                    message = R.string.nfc_desfire_auth_key_type_unsupported; break;
                case MifareAdvancedReader.AuthenticationResult.INVALID_KEY_NUMBER:
                    message = R.string.nfc_desfire_auth_bad_key_number; break;
                case MifareAdvancedReader.AuthenticationResult.AUTHENTICATION_REJECTED:
                    message = R.string.nfc_desfire_auth_rejected; break;
                case MifareAdvancedReader.AuthenticationResult.CARD_RESPONSE_INVALID:
                    message = R.string.nfc_desfire_auth_bad_response; break;
                case MifareAdvancedReader.AuthenticationResult.SECURE_MESSAGING_FAILED:
                    message = R.string.nfc_desfire_auth_secure_messaging_failed; break;
                case MifareAdvancedReader.AuthenticationResult.FILE_READ_FAILED:
                    message = R.string.nfc_desfire_auth_file_read_failed; break;
                case MifareAdvancedReader.AuthenticationResult.FILE_WRITE_FAILED:
                    message = R.string.nfc_desfire_auth_file_write_failed; break;
                case MifareAdvancedReader.AuthenticationResult.FILE_WRITE_UNVERIFIED:
                    message = authResult.fileDataWriteRolledBack
                            ? R.string.nfc_desfire_auth_file_write_rollback_ok
                            : R.string.nfc_desfire_auth_file_write_unverified; break;
                default:
                    message = R.string.nfc_desfire_auth_communication_failed; break;
            }
            String text = getString(message);
            if (authResult.statusWord >= 0) {
                text += "\n" + getString(R.string.nfc_desfire_auth_status_word, authResult.statusWord);
            }
            desfireAuthResultView.setText(text);
            desfireAuthResultView.setVisibility(View.VISIBLE);
            statusView.setText(message);
            lastReport = (lastReport.isEmpty() ? "" : lastReport + "\n\n") + text;
            copyButton.setEnabled(true);
        });
    }

    /** Show text only when the complete byte sequence is valid, mostly printable UTF-8. */
    private String formatDesfireDataForDisplay(byte[] data) {
        if (data == null || data.length == 0) return "";
        StringBuilder out = new StringBuilder();
        String decoded = null;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(data)).toString();
        } catch (java.nio.charset.CharacterCodingException ignored) { }
        if (decoded != null && !decoded.trim().isEmpty()) {
            int printable = 0;
            int total = 0;
            for (int offset = 0; offset < decoded.length();) {
                int cp = decoded.codePointAt(offset);
                offset += Character.charCount(cp);
                total++;
                if (!Character.isISOControl(cp) || cp == '\n' || cp == '\r' || cp == '\t') printable++;
            }
            if (total >= 2 && printable >= Math.ceil(total * 0.85d)) {
                out.append(getString(R.string.nfc_reader_block_text_preview)).append(":\n")
                        .append(decoded.trim()).append("\n\n");
            } else {
                out.append(getString(R.string.nfc_reader_block_binary_notice)).append("\n\n");
            }
        } else {
            out.append(getString(R.string.nfc_reader_block_binary_notice)).append("\n\n");
        }
        out.append(getString(R.string.nfc_reader_block_hex)).append(":\n")
                .append(formatDesfireHex(data));
        return out.toString();
    }

    private static String formatDesfireHex(byte[] data) {
        if (data == null || data.length == 0) return "";
        final char[] digits = "0123456789ABCDEF".toCharArray();
        StringBuilder out = new StringBuilder(data.length * 2 + data.length / 32 + 8);
        for (int i = 0; i < data.length; i++) {
            int value = data[i] & 0xFF;
            out.append(digits[value >>> 4]).append(digits[value & 0x0F]);
            if ((i + 1) % 32 == 0 && i + 1 < data.length) out.append('\n');
        }
        return out.toString();
    }

    private String describeDesfireTmcSnapshot(String aidHex, long currentCounter) {
        if (aidHex == null || latestDesfireTagId == null || currentCounter < 0L
                || currentCounter > 0xFFFFFFFFL) {
            return getString(R.string.nfc_desfire_tmc_snapshot_unavailable);
        }
        String key = latestDesfireTagId + ":" + aidHex;
        Long previous = desfireTmcSnapshots.put(key, currentCounter);
        while (desfireTmcSnapshots.size() > 32) {
            String eldest = desfireTmcSnapshots.keySet().iterator().next();
            desfireTmcSnapshots.remove(eldest);
        }
        if (previous == null) {
            return getString(R.string.nfc_desfire_tmc_snapshot_first, currentCounter);
        }
        int comparison = MifareAdvancedReader.compareTransactionCounters(previous, currentCounter);
        if (comparison == 1) {
            return getString(R.string.nfc_desfire_tmc_snapshot_advanced,
                    previous, currentCounter, currentCounter - previous);
        }
        if (comparison == 2) {
            return getString(R.string.nfc_desfire_tmc_snapshot_unchanged,
                    previous, currentCounter);
        }
        if (comparison == 3) {
            return getString(R.string.nfc_desfire_tmc_snapshot_changed,
                    previous, currentCounter);
        }
        return getString(R.string.nfc_desfire_tmc_snapshot_unavailable);
    }

    private void clearPendingDesfireAuthentication() {
        byte[] key = pendingDesfireAesKey;
        pendingDesfireAesKey = null;
        if (key != null) Arrays.fill(key, (byte) 0);
        byte[] aid = pendingDesfireAid;
        pendingDesfireAid = null;
        if (aid != null) Arrays.fill(aid, (byte) 0);
        pendingDesfireKeyNumber = -1;
        pendingDesfireFileId = -1;
        byte[] writeData = pendingDesfireWriteData;
        pendingDesfireWriteData = null;
        if (writeData != null) Arrays.fill(writeData, (byte) 0);
        pendingDesfireTagId = null;
        pendingDesfireAuthExpiresAt = 0L;
        desfireAuthHandler.removeCallbacks(desfireAuthExpiryRunnable);
    }

    private void clearEmvPresentation() {
        if (emvDecodedFieldsContainer != null) {
            emvDecodedFieldsContainer.removeAllViews();
            emvDecodedFieldsContainer.setVisibility(View.GONE);
        }
        if (emvHumanHintView != null) emvHumanHintView.setVisibility(View.GONE);
        if (emvFieldsTruncatedView != null) emvFieldsTruncatedView.setVisibility(View.GONE);
        if (emvTechnicalToggleButton != null) emvTechnicalToggleButton.setVisibility(View.GONE);
        if (emvTechnicalScrollView != null) emvTechnicalScrollView.setVisibility(View.GONE);
        if (emvResultView != null) emvResultView.setText("");
        emvTechnicalExpanded = false;
    }

    private void renderEmvReport(EmvContactlessReader.Report report, String summaryText,
                                 String technicalText) {
        clearEmvPresentation();
        boolean sensitiveReport = report != null && report.includesSensitiveData;
        if (sensitiveReport) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        if (report == null || summaryText == null || summaryText.trim().isEmpty()) return;

        if (!report.includesSensitiveData) {
            emvResultView.setText(summaryText);
            emvTechnicalScrollView.setVisibility(View.VISIBLE);
            emvResultView.setVisibility(View.VISIBLE);
            return;
        }

        emvHumanHintView.setText(getString(R.string.nfc_reader_emv_human_hint_count,
                report.displayFields == null ? 0 : report.displayFields.size()));
        emvHumanHintView.setVisibility(View.VISIBLE);
        emvDecodedFieldsContainer.setVisibility(View.VISIBLE);
        int shown = 0;
        String[] categoryOrder = {
                getString(R.string.nfc_reader_emv_group_card),
                getString(R.string.nfc_reader_emv_group_application),
                getString(R.string.nfc_reader_emv_group_security),
                getString(R.string.nfc_reader_emv_group_other)
        };
        for (String categoryName : categoryOrder) {
            boolean hasCategory = false;
            for (EmvContactlessReader.DisplayField data : report.displayFields) {
                if (data != null && categoryName.equals(data.category)) { hasCategory = true; break; }
            }
            if (!hasCategory) continue;
            View groupHeader = getLayoutInflater().inflate(
                    R.layout.item_nfc_reader_emv_group_header, emvDecodedFieldsContainer, false);
            TextView groupHeaderTitle = groupHeader.findViewById(R.id.nfc_reader_emv_group_header_title);
            groupHeaderTitle.setText(categoryName);
            emvDecodedFieldsContainer.addView(groupHeader);
            for (EmvContactlessReader.DisplayField data : report.displayFields) {
                if (data == null || !categoryName.equals(data.category)) continue;
                View item = getLayoutInflater().inflate(R.layout.item_nfc_reader_emv_field,
                        emvDecodedFieldsContainer, false);
                TextView category = item.findViewById(R.id.nfc_reader_emv_field_category);
                TextView label = item.findViewById(R.id.nfc_reader_emv_field_label);
                TextView value = item.findViewById(R.id.nfc_reader_emv_field_value);
                TextView detail = item.findViewById(R.id.nfc_reader_emv_field_detail);
                category.setVisibility(View.GONE);
                label.setText(data.label);
                value.setText(data.value == null || data.value.trim().isEmpty()
                        ? getString(R.string.nfc_reader_emv_value_empty) : data.value);
                detail.setText(data.detail);
                emvDecodedFieldsContainer.addView(item);
                shown++;
            }
        }
        if (shown == 0) {
            TextView empty = (TextView) getLayoutInflater().inflate(
                    R.layout.item_nfc_reader_empty_value, emvDecodedFieldsContainer, false);
            empty.setText(R.string.nfc_reader_emv_no_decoded_fields);
            emvDecodedFieldsContainer.addView(empty);
        }
        if (report.displayFieldsTruncated) emvFieldsTruncatedView.setVisibility(View.VISIBLE);
        emvResultView.setText(technicalText == null ? "" : technicalText);
        emvTechnicalToggleButton.setVisibility(View.VISIBLE);
        emvTechnicalToggleButton.setText(R.string.nfc_reader_emv_technical_toggle);
        emvTechnicalScrollView.setVisibility(View.GONE);
    }

    private void toggleEmvTechnicalDetails() {
        emvTechnicalExpanded = !emvTechnicalExpanded;
        emvTechnicalScrollView.setVisibility(emvTechnicalExpanded ? View.VISIBLE : View.GONE);
        emvTechnicalToggleButton.setText(emvTechnicalExpanded
                ? R.string.nfc_reader_emv_technical_hide
                : R.string.nfc_reader_emv_technical_toggle);
    }

    private void confirmEmvRead() {
        if (!latestTagSupportsIsoDep || !latestTagHasEmvApp) {
            Toast.makeText(this, R.string.nfc_reader_emv_no_card, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_reader_emv_confirm_title)
                .setMessage(R.string.nfc_reader_emv_confirm_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    armEmvRead(false);
                })
                .show();
    }

    private void confirmFullEmvRead() {
        if (!latestTagSupportsIsoDep || !latestTagHasEmvApp) {
            Toast.makeText(this, R.string.nfc_reader_emv_no_card, Toast.LENGTH_SHORT).show();
            return;
        }
        View warningView = getLayoutInflater().inflate(R.layout.dialog_nfc_reader_emv_sensitive, null);
        CheckBox acknowledgement = warningView.findViewById(R.id.nfc_reader_emv_sensitive_ack);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_reader_emv_full_confirm_title)
                .setView(warningView)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            Button confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            confirm.setEnabled(false);
            acknowledgement.setOnCheckedChangeListener((button, checked) -> confirm.setEnabled(checked));
            confirm.setOnClickListener(v -> {
                if (!acknowledgement.isChecked()) return;
                armEmvRead(true);
                dialog.dismiss();
            });
        });
        dialog.show();
    }

    private void armEmvRead(boolean includeSensitiveData) {
        emvFullDataArmed = includeSensitiveData;
        if (includeSensitiveData) {
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        emvReadArmed = true;
        emvReadButton.setEnabled(false);
        emvFullReadButton.setEnabled(false);
        clearEmvPresentation();
        int message = includeSensitiveData
                ? R.string.nfc_reader_emv_full_retap : R.string.nfc_reader_emv_retap;
        emvSummaryView.setText(message);
        statusView.setText(message);
    }

    private String buildProtectedNdefReport(Tag tag, NdefMessage message) {
        StringBuilder result = new StringBuilder();
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            try {
                ndef.connect();
                result.append(getString(R.string.nfc_reader_ndef_type, safeString(ndef.getType()))).append('\n');
                result.append(getString(R.string.nfc_reader_ndef_capacity, ndef.getMaxSize())).append('\n');
                result.append(getString(R.string.nfc_reader_ndef_writable, yesNo(ndef.isWritable()))).append('\n');
                result.append(getString(R.string.nfc_reader_ndef_read_only, yesNo(ndef.canMakeReadOnly()))).append('\n');
            } catch (IOException | RuntimeException ignored) {
                result.append(getString(R.string.nfc_reader_ndef_type, getString(R.string.nfc_reader_type2_authenticated_memory))).append('\n');
            } finally {
                try {
                    ndef.close();
                } catch (IOException ignored) { }
            }
        } else {
            result.append(getString(R.string.nfc_reader_ndef_type, getString(R.string.nfc_reader_type2_authenticated_memory))).append('\n');
        }
        NdefRecord[] records = message.getRecords();
        result.append('\n').append(getString(R.string.nfc_reader_record_count, records.length));
        for (int i = 0; i < records.length; i++) {
            result.append("\n\n").append(getString(R.string.nfc_reader_record_number, i + 1)).append('\n');
            appendRecordDetails(result, records[i], 0);
        }
        return result.toString();
    }

    /** Render technical NDEF metadata using reusable XML row/card templates. */
    private void renderNdefDetails(String report) {
        ndefView.removeAllViews();
        if (report == null || report.trim().isEmpty()) return;

        String[] lines = report.split("\\n", -1);
        List<String> metadata = new ArrayList<>();
        List<List<String>> recordLines = new ArrayList<>();
        List<String> currentRecord = null;
        for (String line : lines) {
            boolean startsRecord = false;
            for (int i = 1; i <= 100; i++) {
                if (line.trim().equals(getString(R.string.nfc_reader_record_number, i))) {
                    startsRecord = true;
                    break;
                }
            }
            if (startsRecord) {
                currentRecord = new ArrayList<>();
                recordLines.add(currentRecord);
            } else if (currentRecord != null) {
                currentRecord.add(line);
            } else if (!line.trim().isEmpty()) {
                metadata.add(line);
            }
        }

        addTechnicalField(ndefView, getString(R.string.nfc_reader_technical_summary),
                metadata.isEmpty() ? getString(R.string.nfc_reader_field_empty) : TextUtils.join("\n", metadata));

        if (!recordLines.isEmpty()) {
            TextView count = (TextView) getLayoutInflater().inflate(
                    R.layout.item_nfc_reader_record_count, ndefView, false);
            count.setText(getString(R.string.nfc_reader_record_count, recordLines.size()));
            LinearLayout.LayoutParams countParams = (LinearLayout.LayoutParams) count.getLayoutParams();
            countParams.topMargin = dp(12);
            countParams.bottomMargin = dp(4);
            ndefView.addView(count, countParams);
        }

        for (int i = 0; i < recordLines.size(); i++) {
            View record = getLayoutInflater().inflate(R.layout.item_nfc_reader_record_card, ndefView, false);
            TextView title = record.findViewById(R.id.nfcReaderRecordTitle);
            title.setText(getString(R.string.nfc_reader_record_number, i + 1));
            LinearLayout fields = record.findViewById(R.id.nfcReaderRecordFields);
            ndefView.addView(record);

            for (String detail : recordLines.get(i)) {
                String line = detail.trim();
                if (line.isEmpty()) continue;
                int colon = line.indexOf(':');
                String label = colon > 0 ? line.substring(0, colon).trim()
                        : getString(R.string.nfc_reader_technical_data_label);
                String value = colon > 0 ? line.substring(colon + 1).trim() : line;
                addTechnicalField(fields, label, value);
            }
        }
    }

    /** Present public/user Type-2 pages as page cards; security/configuration pages remain excluded. */
    private void renderType2MemoryPreview(Tag tag, String protocolText) {
        memoryPreviewFieldsContainer.removeAllViews();
        memoryPreviewCard.setVisibility(View.GONE);
        if (MifareUltralight.get(tag) == null || protocolText == null || protocolText.isEmpty()) return;
        int rendered = 0;
        int totalReadable = 0;
        for (String line : protocolText.split("\\n")) {
            int colon = line.indexOf(':');
            int bar = line.indexOf('|', colon + 1);
            if (colon <= 0 || bar <= colon) continue;
            String prefix = line.substring(0, colon).trim();
            int digitStart = prefix.length();
            while (digitStart > 0 && Character.isDigit(prefix.charAt(digitStart - 1))) digitStart--;
            if (digitStart == prefix.length()) continue;
            int pageNumber;
            try { pageNumber = Integer.parseInt(prefix.substring(digitStart)); }
            catch (NumberFormatException invalid) { continue; }
            // Pages 0-3 contain manufacturer UID, lock bits, and capability container;
            // this card is specifically a user-memory view, not a second identity display.
            if (pageNumber < 4) continue;
            String hex = line.substring(colon + 1, bar).trim().replaceAll("\\s+", " ");
            String ascii = line.substring(bar + 1).trim();
            String compactHex = hex.replace(" ", "");
            if (compactHex.isEmpty() || (compactHex.length() & 1) != 0
                    || !compactHex.matches("(?i)[0-9a-f]+")) continue;
            totalReadable++;
            if (rendered >= MAX_MEMORY_PREVIEW_PAGES) continue;
            View item = getLayoutInflater().inflate(R.layout.item_nfc_reader_memory_page,
                    memoryPreviewFieldsContainer, false);
            TextView title = item.findViewById(R.id.nfc_memory_page_title);
            TextView preview = item.findViewById(R.id.nfc_memory_page_preview);
            TextView rawHex = item.findViewById(R.id.nfc_memory_page_hex);
            title.setText(getString(R.string.nfc_reader_memory_page_title, pageNumber));
            int readable = 0;
            for (int i = 0; i < ascii.length(); i++) {
                char c = ascii.charAt(i);
                if (c >= 32 && c <= 126 && c != '.') readable++;
            }
            if (ascii.length() >= 3 && readable >= Math.ceil(ascii.length() * 0.75d)) {
                preview.setText(getString(R.string.nfc_reader_memory_text_preview_label)
                        + ": " + ascii);
            } else {
                preview.setText(R.string.nfc_reader_memory_binary_preview);
            }
            rawHex.setText(getString(R.string.nfc_reader_memory_hex_label) + ": " + hex);
            memoryPreviewFieldsContainer.addView(item);
            rendered++;
        }
        if (rendered > 0) {
            memoryPreviewCountView.setText(totalReadable > rendered
                    ? getString(R.string.nfc_reader_memory_pages_count_limited, rendered, totalReadable)
                    : getString(R.string.nfc_reader_memory_pages_count, rendered));
            memoryPreviewCard.setVisibility(View.VISIBLE);
        }
    }

    private void addTechnicalField(LinearLayout parent, String labelText, String valueText) {
        View field = getLayoutInflater().inflate(R.layout.item_nfc_reader_technical_field, parent, false);
        TextView label = field.findViewById(R.id.nfcReaderTechnicalLabel);
        label.setText(labelText);
        TextView value = field.findViewById(R.id.nfcReaderTechnicalValue);
        value.setText(valueText == null || valueText.trim().isEmpty()
                ? getString(R.string.nfc_reader_field_empty) : valueText);
        parent.addView(field);
    }

    /** Build concise, user-facing NFC technology names instead of Android class paths. */
    private String buildTechnologyReport(Tag tag) {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        String[] techs = tag == null ? null : tag.getTechList();
        if (techs != null) {
            for (String tech : techs) {
                if (tech == null) continue;
                if (tech.endsWith(".IsoDep")) names.add(getString(R.string.nfc_reader_technology_isodep));
                else if (tech.endsWith(".NfcA")) names.add(getString(R.string.nfc_reader_technology_nfca));
                else if (tech.endsWith(".NfcB")) names.add(getString(R.string.nfc_reader_technology_nfcb));
                else if (tech.endsWith(".NfcF")) names.add(getString(R.string.nfc_reader_technology_nfcf));
                else if (tech.endsWith(".NfcV")) names.add(getString(R.string.nfc_reader_technology_nfcv));
                else if (tech.endsWith(".MifareClassic")) names.add(getString(R.string.nfc_reader_technology_classic));
                else if (tech.endsWith(".MifareUltralight")) names.add(getString(R.string.nfc_reader_technology_ultralight));
                else if (tech.endsWith(".Ndef")) names.add(getString(R.string.nfc_reader_technology_ndef));
                else if (tech.endsWith(".NdefFormatable")) names.add(getString(R.string.nfc_reader_technology_ndef_formatable));
                else {
                    int dot = tech.lastIndexOf('.');
                    String simpleName = dot >= 0 ? tech.substring(dot + 1) : tech;
                    names.add(getString(R.string.nfc_reader_technology_unknown, simpleName));
                }
            }
        }
        if (names.isEmpty()) names.add(getString(R.string.nfc_reader_no_technologies));
        return TextUtils.join("\n", names);
    }

    /** Keep the exact Android technology class list in the copied technical report. */
    private String buildRawTechnologyReport(Tag tag) {
        String[] techs = tag == null ? null : tag.getTechList();
        if (techs == null || techs.length == 0) return getString(R.string.nfc_reader_no_technologies);
        return TextUtils.join("\n", techs);
    }

    private void toggleProtocolTechnicalDetails() {
        protocolTechnicalExpanded = !protocolTechnicalExpanded;
        protocolView.setVisibility(protocolTechnicalExpanded ? View.VISIBLE : View.GONE);
        protocolTechnicalToggleButton.setText(protocolTechnicalExpanded
                ? R.string.nfc_reader_hide_technical : R.string.nfc_reader_show_technical);
    }

    private void toggleNdefTechnicalDetails() {
        ndefTechnicalExpanded = !ndefTechnicalExpanded;
        ndefView.setVisibility(ndefTechnicalExpanded ? View.VISIBLE : View.GONE);
        ndefTechnicalToggleButton.setText(ndefTechnicalExpanded
                ? R.string.nfc_reader_hide_technical : R.string.nfc_reader_show_technical);
    }

    private void resetTechnicalDisclosure() {
        protocolTechnicalExpanded = false;
        ndefTechnicalExpanded = false;
        if (protocolView != null) protocolView.setVisibility(View.GONE);
        if (ndefView != null) ndefView.setVisibility(View.GONE);
        if (protocolTechnicalToggleButton != null) protocolTechnicalToggleButton.setText(R.string.nfc_reader_show_technical);
        if (ndefTechnicalToggleButton != null) ndefTechnicalToggleButton.setText(R.string.nfc_reader_show_technical);
    }

    /** Render memory blocks with a safe ASCII preview while preserving the exact HEX bytes. */
    private void appendReadableBlock(StringBuilder out, int blockNumber, byte[] data) {
        out.append(getString(R.string.nfc_reader_block_header, blockNumber)).append('\n');
        if (data == null || data.length == 0) {
            out.append(getString(R.string.nfc_reader_block_binary_notice));
            return;
        }
        int printable = 0;
        for (byte value : data) {
            int c = value & 0xFF;
            if (c >= 32 && c <= 126) printable++;
        }
        if (printable >= Math.max(3, (int) Math.ceil(data.length * 0.75d))) {
            out.append(getString(R.string.nfc_reader_block_text_preview)).append(": ")
                    .append(printableAscii(data)).append('\n');
        } else {
            out.append(getString(R.string.nfc_reader_block_binary_notice)).append('\n');
        }
        out.append(getString(R.string.nfc_reader_block_hex)).append(": ").append(Nfc.toHex(data));
    }

    private String readNdef(Tag tag) {
        return readNdef(tag, null);
    }

    private String readNdef(Tag tag, NfcType4TagDriver.ReadResult type4Read) {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) {
            if (type4Read != null && type4Read.inspection.errorResourceId != 0) {
                return type4Read.inspection.localizedError(this);
            }
            if (type4Read != null && type4Read.inspection.ndefApplicationFound) {
                NfcType4TagDriver.Inspection info = type4Read.inspection;
                StringBuilder result = new StringBuilder();
                result.append(getString(R.string.nfc_reader_type4_summary,
                        info.mappingVersion, info.ccLength, info.fileIdHex(), info.capacity(),
                        yesNo(info.readAccess == 0), yesNo(info.writeAccess == 0)));
                if (!info.canRead()) {
                    result.append("\n").append(getString(R.string.nfc_reader_type4_read_restricted));
                } else if (type4Read.message == null || type4Read.message.length == 0) {
                    result.append("\n").append(getString(R.string.nfc_reader_no_ndef));
                } else {
                    try {
                        NdefMessage message = new NdefMessage(type4Read.message);
                        NdefRecord[] records = message.getRecords();
                        result.append("\n\n").append(getString(R.string.nfc_reader_record_count, records.length));
                        for (int i = 0; i < records.length; i++) {
                            result.append("\n\n").append(getString(R.string.nfc_reader_record_number, i + 1)).append('\n');
                            appendRecordDetails(result, records[i], 0);
                        }
                    } catch (FormatException ignored) {
                        result.append("\n").append(getString(R.string.nfc_common_operation_failed));
                    }
                }
                return result.toString();
            }
            return getString(R.string.nfc_reader_ndef_not_formatted)
                    + "\n" + getString(R.string.nfc_reader_ndef_tip);
        }
        try {
            ndef.connect();
            StringBuilder result = new StringBuilder();
            result.append(getString(R.string.nfc_reader_ndef_type, safeString(ndef.getType()))).append('\n');
            result.append(getString(R.string.nfc_reader_ndef_capacity, ndef.getMaxSize())).append('\n');
            result.append(getString(R.string.nfc_reader_ndef_writable, yesNo(ndef.isWritable()))).append('\n');
            result.append(getString(R.string.nfc_reader_ndef_read_only, yesNo(ndef.canMakeReadOnly()))).append('\n');
            NdefMessage message = ndef.getNdefMessage();
            if (message == null || message.getRecords().length == 0) {
                result.append(getString(R.string.nfc_reader_no_ndef));
                return result.toString();
            }
            NdefRecord[] records = message.getRecords();
            result.append('\n').append(getString(R.string.nfc_reader_record_count, records.length));
            for (int i = 0; i < records.length; i++) {
                result.append("\n\n").append(getString(R.string.nfc_reader_record_number, i + 1)).append('\n');
                appendRecordDetails(result, records[i], 0);
            }
            return result.toString();
        } catch (IOException | FormatException | RuntimeException e) {
            if (type4Read != null && type4Read.inspection.ndefApplicationFound
                    && type4Read.inspection.canRead() && type4Read.message != null) {
                try {
                    NdefMessage fallback = new NdefMessage(type4Read.message);
                    StringBuilder result = new StringBuilder();
                    result.append(getString(R.string.nfc_reader_type4_summary,
                            type4Read.inspection.mappingVersion, type4Read.inspection.ccLength,
                            type4Read.inspection.fileIdHex(), type4Read.inspection.capacity(),
                            yesNo(type4Read.inspection.canRead()), yesNo(type4Read.inspection.canWrite())));
                    for (int i = 0; i < fallback.getRecords().length; i++) {
                        result.append("\n\n").append(getString(R.string.nfc_reader_record_number, i + 1)).append('\n');
                        appendRecordDetails(result, fallback.getRecords()[i], 0);
                    }
                    return result.toString();
                } catch (FormatException ignored) { }
            }
            return getString(R.string.nfc_common_operation_failed);
        } finally {
            try {
                ndef.close();
            } catch (IOException ignored) { }
        }
    }

    private void appendRecordDetails(StringBuilder out, NdefRecord record, int depth) {
        String indent = depth > 0 ? "  " : "";
        out.append(indent).append(getString(R.string.nfc_reader_record_tnf, record.getTnf())).append('\n');
        byte[] type = record.getType();
        byte[] id = record.getId();
        if (type != null && type.length > 0) out.append(indent).append(getString(R.string.nfc_reader_record_type, printableUtf8(type))).append('\n');
        if (id != null && id.length > 0) out.append(indent).append(getString(R.string.nfc_reader_record_id, Nfc.toHex(id))).append('\n');
        // This card is intentionally technical/raw only. Human-readable decoded content is shown separately.
        appendPayloadHex(out, record.getPayload(), indent);
    }

    /** Read user-facing content while preserving NDEF record boundaries. */
    private List<DecodedRecord> readDecodedContent(Tag tag) {
        return readDecodedContent(tag, null);
    }

    private List<DecodedRecord> readDecodedContent(Tag tag, NfcType4TagDriver.ReadResult type4Read) {
        List<DecodedRecord> records = new ArrayList<>();
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) {
            if (type4Read != null && type4Read.message != null && type4Read.message.length > 0) {
                try { return readDecodedContent(new NdefMessage(type4Read.message)); }
                catch (FormatException ignored) { return records; }
            }
            return records;
        }
        try {
            ndef.connect();
            NdefMessage message = ndef.getNdefMessage();
            return readDecodedContent(message);
        } catch (IOException | FormatException | RuntimeException ignored) {
            records.clear();
            if (type4Read != null && type4Read.inspection.ndefApplicationFound
                    && type4Read.inspection.canRead() && type4Read.message != null
                    && type4Read.message.length > 0) {
                try { return readDecodedContent(new NdefMessage(type4Read.message)); }
                catch (FormatException invalidType4Message) { records.clear(); }
            }
        } finally {
            try {
                ndef.close();
            } catch (IOException ignored) { }
        }
        return records;
    }

    private List<DecodedRecord> readDecodedContent(NdefMessage message) {
        List<DecodedRecord> records = new ArrayList<>();
        if (message == null) return records;
        for (NdefRecord record : message.getRecords()) {
            List<DecodedField> fields = new ArrayList<>();
            appendDecodedRecord(fields, record);
            records.add(new DecodedRecord(fields));
        }
        return records;
    }

    private static final class DecodedRecord {
        final List<DecodedField> fields;
        DecodedRecord(List<DecodedField> fields) {
            this.fields = fields;
        }
    }

    private static final class DecodedField {
        final String label;
        final String value;
        DecodedField(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    private void addDecodedField(List<DecodedField> fields, int labelRes, String value) {
        fields.add(new DecodedField(getString(labelRes), value == null ? "" : value));
    }

    private void appendDecodedRecord(List<DecodedField> fields, NdefRecord record) {
        byte[] type = record.getType();
        byte[] payload = record.getPayload();
        if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_TEXT)) {
            addDecodedField(fields, R.string.nfc_reader_content_type_label, getString(R.string.nfc_reader_text_data_type));
            addDecodedField(fields, R.string.nfc_reader_text_content_label, decodeTextPayload(payload));
        } else if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_URI)) {
            appendDecodedUri(fields, decodeUriPayload(payload));
        } else if (record.getTnf() == NdefRecord.TNF_ABSOLUTE_URI) {
            appendDecodedUri(fields, printableUtf8(type));
        } else if (record.getTnf() == NdefRecord.TNF_MIME_MEDIA) {
            String mimeType = printableUtf8(type);
            String content = decodeUtf8IfReadable(payload);
            String normalizedType = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
            boolean isVCard = normalizedType.equals("text/vcard") || normalizedType.equals("text/x-vcard");
            if (isVCard && content != null && content.toUpperCase(Locale.ROOT).contains("BEGIN:VCARD")) {
                appendVCardFields(fields, content);
            } else if (content != null && !content.trim().isEmpty()) {
                int label = normalizedType.startsWith("text/")
                        ? R.string.nfc_reader_text_content_label : R.string.nfc_reader_generic_content_label;
                addDecodedField(fields, label, content);
            }
        } else if (record.getTnf() == NdefRecord.TNF_EXTERNAL_TYPE) {
            String text = decodeUtf8IfReadable(payload);
            if (text != null && !text.trim().isEmpty()) {
                addDecodedField(fields, R.string.nfc_reader_generic_content_label, text);
            }
        } else if (record.getTnf() == NdefRecord.TNF_WELL_KNOWN && Arrays.equals(type, NdefRecord.RTD_SMART_POSTER)) {
            try {
                NdefMessage nested = new NdefMessage(payload);
                for (NdefRecord child : nested.getRecords()) appendDecodedRecord(fields, child);
            } catch (FormatException ignored) { }
        } else {
            String text = decodeUtf8IfReadable(payload);
            if (text != null && !text.trim().isEmpty()) {
                addDecodedField(fields, R.string.nfc_reader_generic_content_label, text);
            }
        }
    }

    /** Recreate the write form's field layout as read-only output, without input hints or technical metadata. */
    private void appendVCardFields(List<DecodedField> fields, String content) {
        java.util.Map<String, List<String>> values = parseVCardProperties(content);
        addDecodedField(fields, R.string.nfc_reader_content_type_label, getString(R.string.nfc_reader_vcard_data_type));
        addDecodedField(fields, R.string.nfc_reader_name_label, firstVCard(values, "FN"));
        addDecodedField(fields, R.string.nfc_reader_organization_label, firstVCard(values, "ORG"));
        addDecodedField(fields, R.string.nfc_reader_job_title_label, firstVCard(values, "TITLE"));
        addDecodedField(fields, R.string.nfc_reader_phone_label, joinVCard(values, "TEL"));
        addDecodedField(fields, R.string.nfc_reader_email_label, joinVCard(values, "EMAIL"));
        addDecodedField(fields, R.string.nfc_reader_website_label, joinVCard(values, "URL"));
    }

    private String firstVCard(java.util.Map<String, List<String>> values, String key) {
        List<String> list = values.get(key);
        return list == null || list.isEmpty() ? "" : list.get(0);
    }

    private String joinVCard(java.util.Map<String, List<String>> values, String key) {
        List<String> list = values.get(key);
        return list == null || list.isEmpty() ? "" : TextUtils.join("\n", list);
    }

    private void appendDecodedUri(List<DecodedField> fields, String uri) {
        if (uri == null || uri.isEmpty()) return;
        String lower = uri.toLowerCase(Locale.ROOT);
        if (lower.startsWith("tel:")) {
            addDecodedField(fields, R.string.nfc_reader_content_type_label, getString(R.string.nfc_reader_phone_link_type));
            addDecodedField(fields, R.string.nfc_reader_phone_label, uri.substring(4));
        } else if (lower.startsWith("mailto:")) {
            String address = uri.substring(7);
            int queryIndex = address.indexOf('?');
            if (queryIndex >= 0) address = address.substring(0, queryIndex);
            addDecodedField(fields, R.string.nfc_reader_content_type_label, getString(R.string.nfc_reader_email_link_type));
            addDecodedField(fields, R.string.nfc_reader_email_label, address);
        } else if (lower.startsWith("http://") || lower.startsWith("https://")) {
            addDecodedField(fields, R.string.nfc_reader_content_type_label, getString(R.string.nfc_reader_url_data_type));
            addDecodedField(fields, R.string.nfc_reader_url_content_label, uri);
        } else {
            addDecodedField(fields, R.string.nfc_reader_content_type_label, getString(R.string.nfc_reader_link_type));
            addDecodedField(fields, R.string.nfc_reader_link_content_label, uri);
        }
    }

    /** Render decoded NDEF records with reusable XML templates and theme-driven text colors. */
    private void renderDecodedRecords(List<DecodedRecord> records) {
        decodedFieldsContainer.removeAllViews();

        TextView count = (TextView) getLayoutInflater().inflate(
                R.layout.item_nfc_reader_record_count, decodedFieldsContainer, false);
        count.setText(getString(R.string.nfc_reader_record_count, records.size()));
        LinearLayout.LayoutParams countParams = (LinearLayout.LayoutParams) count.getLayoutParams();
        countParams.topMargin = dp(4);
        countParams.bottomMargin = dp(8);
        decodedFieldsContainer.addView(count, countParams);

        for (int recordIndex = 0; recordIndex < records.size(); recordIndex++) {
            View record = getLayoutInflater().inflate(
                    R.layout.item_nfc_reader_record_card, decodedFieldsContainer, false);
            TextView recordTitle = record.findViewById(R.id.nfcReaderRecordTitle);
            recordTitle.setText(getString(R.string.nfc_reader_record_number, recordIndex + 1));
            LinearLayout fieldsContainer = record.findViewById(R.id.nfcReaderRecordFields);
            decodedFieldsContainer.addView(record);

            List<DecodedField> fields = records.get(recordIndex).fields;
            for (DecodedField field : fields) {
                View row = getLayoutInflater().inflate(
                        R.layout.item_nfc_reader_decoded_field, fieldsContainer, false);
                TextView label = row.findViewById(R.id.nfcReaderDecodedLabel);
                label.setText(field.label);
                TextView value = row.findViewById(R.id.nfcReaderDecodedValue);
                value.setText(field.value == null || field.value.trim().isEmpty()
                        ? getString(R.string.nfc_reader_field_empty) : field.value);
                fieldsContainer.addView(row);
            }
            if (fields.isEmpty()) {
                TextView empty = (TextView) getLayoutInflater().inflate(
                        R.layout.item_nfc_reader_empty_value, fieldsContainer, false);
                empty.setText(R.string.nfc_reader_field_empty);
                fieldsContainer.addView(empty);
            }
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private java.util.Map<String, List<String>> parseVCardProperties(String content) {
        java.util.Map<String, List<String>> values = new java.util.LinkedHashMap<>();
        List<String> unfolded = new ArrayList<>();
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalized.split("\n", -1)) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && !unfolded.isEmpty()) {
                int last = unfolded.size() - 1;
                unfolded.set(last, unfolded.get(last) + line.substring(1));
            } else unfolded.add(line);
        }
        for (String line : unfolded) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String property = line.substring(0, colon).split("[;.]")[0].toUpperCase(Locale.ROOT);
            if (property.equals("BEGIN") || property.equals("END") || property.equals("VERSION")) continue;
            String value = unescapeVCardValue(line.substring(colon + 1));
            if (property.equals("ADR")) value = value.replace(';', ' ').trim();
            if (!value.isEmpty()) values.computeIfAbsent(property, ignored -> new ArrayList<>()).add(value);
        }
        return values;
    }

    /** Return UTF-8 text only when the bytes form valid, printable text rather than binary data. */
    @Nullable
    private String decodeUtf8IfReadable(byte[] payload) {
        if (payload == null || payload.length == 0) return null;
        try {
            String text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(payload)).toString();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '\u0000' || (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t' && c != '\f')) {
                    return null;
                }
            }
            return text;
        } catch (java.nio.charset.CharacterCodingException invalidUtf8) {
            return null;
        }
    }

    private String unescapeVCardValue(String value) {
        return value.replace("\\n", "\n").replace("\\N", "\n")
                .replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\");
    }

    private void appendPayloadHex(StringBuilder out, byte[] payload, String indent) {
        if (payload == null || payload.length == 0) {
            out.append(indent).append(getString(R.string.nfc_reader_empty_payload)).append('\n');
            return;
        }
        int length = Math.min(payload.length, MAX_PAYLOAD_HEX_BYTES);
        String payloadHex = getString(R.string.nfc_reader_payload_hex, Nfc.toHex(Arrays.copyOf(payload, length)));
        if (payload.length > length) {
            out.append(indent).append(getString(R.string.nfc_reader_payload_truncated_line_format,
                    payloadHex, getString(R.string.nfc_reader_payload_truncated, payload.length)));
        } else {
            out.append(indent).append(payloadHex);
        }
        out.append('\n');
    }

    private String readProtocolDetails(Tag tag) {
        return readProtocolDetails(tag, null, null);
    }

    private String readProtocolDetails(Tag tag, String authenticatedPassword) {
        return readProtocolDetails(tag, authenticatedPassword, null);
    }

    private String readProtocolDetails(Tag tag, String authenticatedPassword,
                                       NfcType4TagDriver.ReadResult type4Read) {
        List<String> lines = new ArrayList<>();
        latestType3NdefTagId = null;
        IsoDep isoDep = IsoDep.get(tag);
        if (isoDep == null) latestTagHasEmvApp = false;
        if (isoDep != null) {
            lines.add(getString(R.string.nfc_reader_iso_dep));
            lines.add(getString(R.string.nfc_reader_max_transceive, isoDep.getMaxTransceiveLength()));
            lines.add(getString(R.string.nfc_reader_extended_length, yesNo(isoDep.isExtendedLengthApduSupported())));
            byte[] historical = isoDep.getHistoricalBytes();
            if (historical != null && historical.length > 0) lines.add(getString(R.string.nfc_reader_historical_bytes, Nfc.toHex(historical)));
            byte[] hiLayer = isoDep.getHiLayerResponse();
            if (hiLayer != null && hiLayer.length > 0) lines.add(getString(R.string.nfc_reader_hi_layer, Nfc.toHex(hiLayer)));
            try {
                isoDep.setTimeout(3000);
                isoDep.connect();
                lines.add(getString(R.string.nfc_reader_connection_ok));
                // This SELECT only asks for the standard EMV payment-system directory (PPSE).
                // It does not request cardholder data, PIN verification or payment authorization.
                byte[] response = isoDep.transceive(PPSE_SELECT);
                lines.add(getString(R.string.nfc_reader_ppse_status, statusWord(response)));
                if (hasSuccessStatus(response)) {
                    List<String> apps = parsePpseApplications(response);
                    latestTagHasEmvApp = !apps.isEmpty();
                    if (apps.isEmpty()) {
                        lines.add(getString(R.string.nfc_reader_ppse_no_apps));
                    } else {
                        lines.add(getString(R.string.nfc_reader_ppse_apps));
                        for (String app : apps) lines.add(getString(R.string.nfc_reader_bullet_item, app));
                    }
                } else {
                    latestTagHasEmvApp = false;
                    lines.add(getString(R.string.nfc_reader_ppse_unavailable));
                }
            } catch (IOException | RuntimeException e) {
                latestTagHasEmvApp = false;
                lines.add(getString(R.string.nfc_reader_connection_failed_generic));
            } finally {
                try {
                    if (isoDep.isConnected()) isoDep.close();
                } catch (IOException ignored) { }
            }
        }

        NfcA nfcA = NfcA.get(tag);
        if (nfcA != null) {
            lines.add(getString(R.string.nfc_reader_nfca));
            lines.add(getString(R.string.nfc_reader_atqa, Nfc.toHex(nfcA.getAtqa())));
            int sak = nfcA.getSak() & 0xFFFF;
            lines.add(getString(R.string.nfc_reader_sak,
                    Nfc.toHex(new byte[]{(byte) (sak >>> 8), (byte) sak})));
        }
        NfcB nfcB = NfcB.get(tag);
        if (nfcB != null) {
            lines.add(getString(R.string.nfc_reader_nfcb));
            lines.add(getString(R.string.nfc_reader_application_data, Nfc.toHex(nfcB.getApplicationData())));
            lines.add(getString(R.string.nfc_reader_protocol_info, Nfc.toHex(nfcB.getProtocolInfo())));
        }
        NfcF nfcF = NfcF.get(tag);
        latestFelicaInspection = null;
        if (nfcF != null) {
            lines.add(getString(R.string.nfc_reader_nfcf));
            lines.add(getString(R.string.nfc_reader_system_code, Nfc.toHex(nfcF.getSystemCode())));
            lines.add(getString(R.string.nfc_reader_manufacturer, Nfc.toHex(nfcF.getManufacturer())));
            NfcFProtocolReader.Inspection felica = NfcFProtocolReader.inspect(tag);
            latestFelicaInspection = felica;
            if (felica.isAvailable()) {
                // Some Android NFC controllers expose NfcF but omit the Ndef technology.
                // Probe the 12FC system code so the Type 3 NDEF action remains available.
                if (NfcFProtocolReader.supportsType3Ndef(tag, felica.idm)) {
                    latestType3NdefTagId = Nfc.toHex(tag.getId());
                }
                lines.add(getString(R.string.nfc_reader_felica_polling_success));
                lines.add(getString(R.string.nfc_reader_felica_idm, Nfc.toHex(felica.idm)));
                lines.add(getString(R.string.nfc_reader_felica_pmm, Nfc.toHex(felica.pmm)));
                if (felica.polledSystemCode != null) {
                    lines.add(getString(R.string.nfc_reader_felica_polled_system_code,
                            Nfc.toHex(felica.polledSystemCode)));
                }
                if (!felica.systemCodes.isEmpty()) {
                    lines.add(getString(R.string.nfc_reader_felica_system_codes));
                    for (byte[] code : felica.systemCodes) {
                        lines.add(getString(R.string.nfc_reader_bullet_item, Nfc.toHex(code)));
                    }
                } else {
                    lines.add(getString(R.string.nfc_reader_felica_system_codes_unavailable));
                }
                lines.add(getString(R.string.nfc_reader_felica_data_read_note));
            } else {
                lines.add(getString(R.string.nfc_reader_felica_polling_failed, safeString(felica.error)));
            }
        }
        NfcV nfcV = NfcV.get(tag);
        latestNfcVInspection = null;
        if (nfcV != null) {
            lines.add(getString(R.string.nfc_reader_nfcv));
            lines.add(getString(R.string.nfc_reader_dsfid, Nfc.toHex(new byte[]{nfcV.getDsfId()})));
            lines.add(getString(R.string.nfc_reader_response_flags, Nfc.toHex(new byte[]{nfcV.getResponseFlags()})));
            latestNfcVInspection = NfcVProtocolReader.inspect(tag);
            if (latestNfcVInspection.isAvailable()) {
                NfcVProtocolReader.SystemInformation info = latestNfcVInspection.systemInformation;
                lines.add(getString(R.string.nfc_reader_nfcv_get_system_info_success));
                lines.add(getString(R.string.nfc_reader_nfcv_uid, Nfc.toHex(info.uid)));
                if (info.dsfid != null) lines.add(getString(R.string.nfc_reader_nfcv_system_dsfid, String.format(java.util.Locale.ROOT, "%02X", info.dsfid)));
                if (info.afi != null) lines.add(getString(R.string.nfc_reader_nfcv_afi, String.format(java.util.Locale.ROOT, "%02X", info.afi)));
                if (info.blockCount != null && info.blockSize != null) {
                    lines.add(getString(R.string.nfc_reader_nfcv_memory_geometry, info.blockCount, info.blockSize,
                            (long) info.blockCount * info.blockSize));
                }
                if (info.icReference != null) lines.add(getString(R.string.nfc_reader_nfcv_ic_reference, String.format(java.util.Locale.ROOT, "%02X", info.icReference)));
            } else {
                lines.add(getString(R.string.nfc_reader_nfcv_get_system_info_failed, safeString(latestNfcVInspection.error)));
            }
        }
        MifareClassic classic = MifareClassic.get(tag);
        if (classic != null) {
            lines.add(getString(R.string.nfc_reader_mifare_classic));
            lines.add(getString(R.string.nfc_reader_mifare_type, mifareClassicType(classic.getType())));
            lines.add(getString(R.string.nfc_reader_mifare_size, classic.getSize(), classic.getSectorCount(), classic.getBlockCount()));
            lines.add(getString(R.string.nfc_reader_classic_auth_required));
        }
        MifareUltralight ultralight = MifareUltralight.get(tag);
        if (ultralight != null) {
            lines.add(getString(R.string.nfc_reader_mifare_ultralight));
            NfcHardwareSecurity.TagInfo chipInfo = NfcHardwareSecurity.identify(tag);
            lines.add(getString(R.string.nfc_reader_mifare_type,
                    getString(nfcType2ModelName(chipInfo.family, ultralight))));
            lines.addAll(authenticatedPassword == null
                    ? readUltralightPages(ultralight)
                    : readUltralightPagesAuthenticated(tag, authenticatedPassword));
        }
        Ndef ndefTechnology = Ndef.get(tag);
        if (ndefTechnology != null) {
            String ndefType = ndefTechnology.getType();
            if (Ndef.NFC_FORUM_TYPE_1.equals(ndefType)) {
                lines.add(getString(R.string.nfc_reader_type1_topaz_detected));
            } else if (Ndef.NFC_FORUM_TYPE_2.equals(ndefType)) {
                lines.add(getString(R.string.nfc_reader_type2_detected));
            } else if (Ndef.NFC_FORUM_TYPE_3.equals(ndefType)) {
                lines.add(getString(R.string.nfc_reader_type3_felica_detected));
                if (latestFelicaInspection != null && latestFelicaInspection.isAvailable()) {
                    // Android reports this technology as NFC Forum Type 3. The explicit
                    // 12FC Polling and IDm check is repeated immediately before reading.
                    latestType3NdefTagId = Nfc.toHex(tag.getId());
                    lines.add(getString(R.string.nfc_reader_type3_ndef_available));
                } else {
                    lines.add(getString(R.string.nfc_reader_type3_ndef_polling_unavailable));
                }
            } else if (Ndef.NFC_FORUM_TYPE_4.equals(ndefType)) {
                lines.add(getString(R.string.nfc_reader_type4_detected));
            }
        }
        if (NdefFormatable.get(tag) != null) lines.add(getString(R.string.nfc_reader_ndef_formatable));

        if (type4Read != null) {
            NfcType4TagDriver.Inspection type4 = type4Read.inspection;
            if (type4.ntag424Dna) {
                lines.add(getString(R.string.nfc_reader_type4_ntag424, type4.ntagVersion));
            }
            if (type4.ndefApplicationFound) {
                lines.add(getString(R.string.nfc_reader_type4_summary,
                        type4.mappingVersion, type4.ccLength, type4.fileIdHex(), type4.capacity(),
                        yesNo(type4.readAccess == 0), yesNo(type4.writeAccess == 0)));
                if (!type4.canWrite()) lines.add(getString(R.string.nfc_reader_type4_write_restricted));
                if (!type4.canRead()) lines.add(getString(R.string.nfc_reader_type4_read_restricted));
            }
            if (isoDep != null && !latestTagHasEmvApp) {
                lines.add(getString(R.string.nfc_reader_isodep_non_emv));
            }
        }

        MifareAdvancedReader.Result advancedMifare = MifareAdvancedReader.inspect(tag, latestTagHasEmvApp);
        latestMifareAdvancedResult = advancedMifare;
        if (advancedMifare != null) appendMifareAdvancedReport(lines, advancedMifare);

        // Give a clear, capability-based explanation instead of implying all protocols share one memory layout.
        if (Ndef.get(tag) != null || (type4Read != null && type4Read.inspection.ndefApplicationFound)) {
            lines.add(getString(R.string.nfc_reader_support_ndef));
        } else if (classic != null) {
            lines.add(getString(R.string.nfc_reader_support_classic_limited));
        } else if (NdefFormatable.get(tag) != null) {
            lines.add(getString(R.string.nfc_reader_support_formatable));
        } else if (isoDep != null) {
            lines.add(getString(R.string.nfc_reader_support_isodep_limited));
        } else if (nfcA != null || nfcB != null || nfcF != null || nfcV != null || ultralight != null) {
            lines.add(getString(R.string.nfc_reader_support_protocol_limited));
        }
        if (lines.isEmpty()) lines.add(getString(R.string.nfc_reader_no_extra_protocol));
        return TextUtils.join("\n", lines);
    }

    private void updateFelicaCard(NfcFProtocolReader.Inspection inspection, String tagId) {
        boolean isFelica = inspection != null;
        felicaCard.setVisibility(isFelica ? View.VISIBLE : View.GONE);
        latestFelicaTagId = isFelica ? tagId : null;
        clearPendingFelicaRead();
        clearPendingType3NdefRead();
        felicaResultView.setText("");
        felicaResultView.setVisibility(View.GONE);
        type3NdefResultView.setText("");
        type3NdefResultView.setVisibility(View.GONE);
        boolean type3Available = isFelica && inspection.isAvailable()
                && tagId != null && tagId.equalsIgnoreCase(latestType3NdefTagId);
        type3NdefReadButton.setVisibility(type3Available ? View.VISIBLE : View.GONE);
        type3NdefReadButton.setEnabled(type3Available);
        if (!isFelica || !inspection.isAvailable()) {
            felicaSummaryView.setText(inspection == null ? ""
                    : getString(R.string.nfc_reader_felica_polling_failed, safeString(inspection.error)));
            felicaReadButton.setEnabled(false);
            return;
        }
        StringBuilder summary = new StringBuilder();
        summary.append(getString(R.string.nfc_reader_felica_summary,
                Nfc.toHex(inspection.idm), Nfc.toHex(inspection.pmm)));
        if (!inspection.systemCodes.isEmpty()) {
            summary.append('\n').append(getString(R.string.nfc_reader_felica_service_codes_count,
                    inspection.systemCodes.size()));
        } else {
            summary.append('\n').append(getString(R.string.nfc_reader_felica_service_code_user_supplied));
        }
        felicaSummaryView.setText(summary.toString());
        felicaReadButton.setEnabled(true);
    }

    private void updateNtag424SdmCard(NfcType4TagDriver.ReadResult type4Read) {
        if (ntag424SdmSensitiveResult && !lastReportContainsSensitiveData) {
            getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        boolean supported = type4Read != null && type4Read.inspection != null
                && type4Read.inspection.ntag424Dna;
        ntag424SdmCard.setVisibility(supported ? View.VISIBLE : View.GONE);
        ntag424SdmButton.setEnabled(supported);
        if (ntag424AuthButton != null) ntag424AuthButton.setEnabled(supported);
        ntag424SdmResultView.setText("");
        ntag424SdmResultView.setVisibility(View.GONE);
        ntag424SdmSensitiveResult = false;
    }

    private void promptForNtag424Authentication() {
        if (ntag424SdmCard.getVisibility() != View.VISIBLE || latestNtag424TagId == null) return;
        clearPendingNtag424Authentication();
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_nfc_ntag424_auth, null);
        EditText keyNumberInput = dialogView.findViewById(R.id.nfc_ntag424_auth_key_number);
        EditText aesKeyInput = dialogView.findViewById(R.id.nfc_ntag424_auth_aes_key);
        keyNumberInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        aesKeyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ntag424AuthPromptOpen = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_ntag424_auth_dialog_title)
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        ntag424AuthDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            ntag424AuthPromptOpen = false;
            keyNumberInput.getText().clear();
            aesKeyInput.getText().clear();
            if (ntag424AuthDialog == dialog) ntag424AuthDialog = null;
            if (!lastReportContainsSensitiveData && !ntag424SdmSensitiveResult) {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            }
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int keyNumber;
            try {
                String value = keyNumberInput.getText().toString().trim();
                if (value.isEmpty()) throw new NumberFormatException();
                keyNumber = Integer.parseInt(value);
            } catch (NumberFormatException invalid) {
                ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_bad_key_number);
                ntag424SdmResultView.setVisibility(View.VISIBLE);
                return;
            }
            if (keyNumber < 0 || keyNumber > 4) {
                ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_bad_key_number);
                ntag424SdmResultView.setVisibility(View.VISIBLE);
                return;
            }
            char[] chars = new char[aesKeyInput.length()];
            aesKeyInput.getText().getChars(0, aesKeyInput.length(), chars, 0);
            byte[] key = parseDesfireAesKey(chars);
            Arrays.fill(chars, '\0');
            aesKeyInput.getText().clear();
            if (key == null) {
                ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_bad_key_format);
                ntag424SdmResultView.setVisibility(View.VISIBLE);
                return;
            }
            pendingNtag424AesKey = key;
            pendingNtag424KeyNumber = keyNumber;
            pendingNtag424TagId = latestNtag424TagId;
            pendingNtag424ExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
            desfireAuthHandler.removeCallbacks(ntag424AuthExpiryRunnable);
            desfireAuthHandler.postDelayed(ntag424AuthExpiryRunnable, 30_000L);
            ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_retap);
            ntag424SdmResultView.setVisibility(View.VISIBLE);
            statusView.setText(R.string.nfc_ntag424_auth_retap);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void authenticateNtag424OnTap(Tag tag, int keyNumber, byte[] key) {
        Ntag424SecureReader.Result result;
        try {
            result = Ntag424SecureReader.authenticate(tag, keyNumber, key);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
        runOnUiThread(() -> {
            switch (result.code) {
                case Ntag424SecureReader.Result.SUCCESS:
                    StringBuilder authSummary = new StringBuilder(getString(
                            R.string.nfc_ntag424_auth_success, result.keyNumber, result.keyVersion));
                    if (result.originalityVerified) {
                        authSummary.append('\n').append(getString(result.uidRecoveredFromRandomId
                                ? R.string.nfc_ntag424_originality_random_uid_resolved
                                : R.string.nfc_ntag424_originality_verified));
                    } else if (result.originalityStatus == 0x9100) {
                        authSummary.append('\n').append(getString(
                                R.string.nfc_ntag424_originality_invalid));
                    }
                    if (result.hasFileSettings) {
                        String communicationMode;
                        switch (result.communicationMode) {
                            case 0: communicationMode = getString(R.string.nfc_desfire_comm_mode_plain); break;
                            case 1: communicationMode = getString(R.string.nfc_desfire_comm_mode_mac); break;
                            case 3: communicationMode = getString(R.string.nfc_desfire_comm_mode_full); break;
                            default: communicationMode = getString(R.string.nfc_desfire_comm_mode_unsupported); break;
                        }
                        authSummary.append('\n').append(getString(
                                R.string.nfc_ntag424_auth_file_settings_summary,
                                result.fileType, communicationMode, result.accessRights,
                                result.fileSize, getString(result.sdmEnabled
                                        ? R.string.nfc_ntag424_auth_sdm_enabled
                                        : R.string.nfc_ntag424_auth_sdm_disabled)));
                        if (result.ndefReadStatus == 0x9100 && result.ndefMessage != null) {
                            authSummary.append('\n').append(getString(
                                    R.string.nfc_ntag424_auth_ndef_read_summary,
                                    result.ndefMessage.length));
                            if (result.ndefMessage.length > 0) {
                                try {
                                    authSummary.append("\n\n").append(formatNdefMessageReport(
                                            new NdefMessage(result.ndefMessage)));
                                } catch (FormatException malformedNdef) {
                                    authSummary.append('\n').append(getString(
                                            R.string.nfc_ntag424_auth_ndef_malformed));
                                }
                            } else {
                                authSummary.append('\n').append(getString(
                                        R.string.nfc_ntag424_auth_ndef_empty));
                            }
                        } else if (result.ndefReadStatus != -1) {
                            authSummary.append('\n').append(getString(
                                    R.string.nfc_ntag424_auth_ndef_read_failed,
                                    result.ndefReadStatus & 0xFFFF));
                        }
                    } else {
                        authSummary.append('\n').append(getString(
                                R.string.nfc_ntag424_auth_file_settings_unavailable,
                                result.fileSettingsStatus & 0xFFFF));
                    }
                    ntag424SdmResultView.setText(authSummary.toString());
                    if (result.ndefMessage != null) Arrays.fill(result.ndefMessage, (byte) 0);
                    getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                    ntag424SdmSensitiveResult = true;
                    break;
                case Ntag424SecureReader.Result.INVALID_REQUEST:
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_bad_key_format);
                    break;
                case Ntag424SecureReader.Result.UNSUPPORTED_TAG:
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_not_tag);
                    break;
                case Ntag424SecureReader.Result.APPLICATION_SELECT_FAILED:
                    ntag424SdmResultView.setText(getString(R.string.nfc_ntag424_auth_select_failed,
                            result.statusWord & 0xFFFF));
                    break;
                case Ntag424SecureReader.Result.AUTHENTICATION_REJECTED:
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_rejected);
                    break;
                case Ntag424SecureReader.Result.INVALID_CARD_RESPONSE:
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_bad_response);
                    break;
                case Ntag424SecureReader.Result.SECURE_MESSAGING_FAILED:
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_secure_messaging_failed);
                    break;
                case Ntag424SecureReader.Result.ORIGINALITY_CHECK_FAILED:
                    if (result.statusWord == -3) {
                        ntag424SdmResultView.setText(R.string.nfc_ntag424_originality_mac_failed);
                    } else if (result.statusWord == -4) {
                        ntag424SdmResultView.setText(R.string.nfc_ntag424_originality_padding_failed);
                    } else if (result.statusWord < 0) {
                        ntag424SdmResultView.setText(R.string.nfc_ntag424_originality_unknown_failed);
                    } else {
                        ntag424SdmResultView.setText(getString(
                                R.string.nfc_ntag424_originality_read_failed,
                                result.statusWord & 0xFFFF));
                    }
                    break;
                default:
                    ntag424SdmResultView.setText(R.string.nfc_ntag424_auth_communication_failed);
                    break;
            }
            ntag424SdmResultView.setVisibility(View.VISIBLE);
            statusView.setText(result.isSuccess()
                    ? R.string.nfc_ntag424_auth_success_status
                    : ntag424SdmResultView.getText());
        });
    }

    private void clearPendingNtag424Authentication() {
        desfireAuthHandler.removeCallbacks(ntag424AuthExpiryRunnable);
        byte[] key = pendingNtag424AesKey;
        pendingNtag424AesKey = null;
        if (key != null) Arrays.fill(key, (byte) 0);
        pendingNtag424KeyNumber = -1;
        pendingNtag424TagId = null;
        pendingNtag424ExpiresAt = 0L;
    }

    private void promptForNtag424SdmVerification() {
        if (ntag424SdmCard.getVisibility() != View.VISIBLE) return;
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_nfc_ntag424_sdm, null);
        EditText urlInput = dialogView.findViewById(R.id.nfc_ntag424_sdm_url);
        EditText metaKeyInput = dialogView.findViewById(R.id.nfc_ntag424_sdm_meta_key);
        EditText fileKeyInput = dialogView.findViewById(R.id.nfc_ntag424_sdm_file_key);
        urlInput.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(2048)
        });
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_ntag424_sdm_dialog_title)
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.nfc_ntag424_sdm_verify_action, null)
                .create();
        // Clear typed key material on every exit path, including Cancel and outside dismissal.
        dialog.setOnDismissListener(ignored -> {
            metaKeyInput.getText().clear();
            fileKeyInput.getText().clear();
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String sunUrl = urlInput.getText().toString().trim();
            char[] metaChars = new char[metaKeyInput.length()];
            char[] fileChars = new char[fileKeyInput.length()];
            metaKeyInput.getText().getChars(0, metaKeyInput.length(), metaChars, 0);
            fileKeyInput.getText().getChars(0, fileKeyInput.length(), fileChars, 0);
            byte[] metaKey = parseDesfireAesKey(metaChars);
            byte[] fileKey = parseDesfireAesKey(fileChars);
            Arrays.fill(metaChars, '\0');
            Arrays.fill(fileChars, '\0');
            metaKeyInput.getText().clear();
            fileKeyInput.getText().clear();
            if (metaKey == null || fileKey == null) {
                if (metaKey != null) Arrays.fill(metaKey, (byte) 0);
                if (fileKey != null) Arrays.fill(fileKey, (byte) 0);
                ntag424SdmResultView.setText(R.string.nfc_ntag424_sdm_bad_key);
                ntag424SdmResultView.setVisibility(View.VISIBLE);
                return;
            }
            Ntag424SdmVerifier.Result result;
            try {
                result = Ntag424SdmVerifier.verifyZeroLengthMacInput(sunUrl, metaKey, fileKey);
            } finally {
                Arrays.fill(metaKey, (byte) 0);
                Arrays.fill(fileKey, (byte) 0);
            }
            if (result.valid) {
                ntag424SdmResultView.setText(getString(R.string.nfc_ntag424_sdm_result_success,
                        result.uidHex, result.readCounter));
                ntag424SdmSensitiveResult = true;
                getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                        android.view.WindowManager.LayoutParams.FLAG_SECURE);
                statusView.setText(R.string.nfc_ntag424_sdm_result_verified_status);
            } else {
                ntag424SdmResultView.setText(getString(R.string.nfc_ntag424_sdm_result_failed,
                        safeString(result.error)));
                ntag424SdmSensitiveResult = false;
                statusView.setText(R.string.nfc_ntag424_sdm_result_failed_status);
            }
            ntag424SdmResultView.setVisibility(View.VISIBLE);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void promptForFelicaRead() {
        NfcFProtocolReader.Inspection inspection = latestFelicaInspection;
        if (inspection == null || !inspection.isAvailable() || latestFelicaTagId == null) {
            felicaResultView.setText(R.string.nfc_reader_felica_read_unavailable);
            felicaResultView.setVisibility(View.VISIBLE);
            return;
        }
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_nfc_felica_read, null);
        EditText serviceInput = dialogView.findViewById(R.id.nfc_reader_felica_service_code);
        EditText firstBlockInput = dialogView.findViewById(R.id.nfc_reader_felica_first_block);
        EditText blockCountInput = dialogView.findViewById(R.id.nfc_reader_felica_block_count);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_reader_felica_read_dialog_title)
                .setView(dialogView)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.nfc_reader_felica_read_action, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String serviceHex = serviceInput.getText().toString().trim();
            int firstBlock;
            int blockCount;
            int serviceCode;
            try {
                if (serviceHex.length() != 4) throw new IllegalArgumentException();
                serviceCode = Integer.parseInt(serviceHex, 16);
                firstBlock = Integer.parseInt(firstBlockInput.getText().toString().trim());
                blockCount = Integer.parseInt(blockCountInput.getText().toString().trim());
                if (firstBlock < 0 || firstBlock > 255 || blockCount < 1 || blockCount > 8
                        || firstBlock + blockCount > 256) throw new IllegalArgumentException();
            } catch (RuntimeException invalid) {
                felicaResultView.setText(R.string.nfc_reader_felica_read_bad_parameters);
                felicaResultView.setVisibility(View.VISIBLE);
                return;
            }
            pendingFelicaRead = true;
            pendingFelicaTagId = latestFelicaTagId;
            pendingFelicaIdm = inspection.idm.clone();
            pendingFelicaServiceCode = serviceCode;
            pendingFelicaFirstBlock = firstBlock;
            pendingFelicaBlockCount = blockCount;
            pendingFelicaExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
            felicaResultView.setText(R.string.nfc_reader_felica_read_retap);
            felicaResultView.setVisibility(View.VISIBLE);
            statusView.setText(R.string.nfc_reader_felica_read_retap);
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void readFelicaBlocksOnTap(Tag tag, byte[] idm, int serviceCode,
                                       int firstBlock, int blockCount) {
        NfcFProtocolReader.ReadResult result = NfcFProtocolReader.readWithoutEncryption(
                tag, idm, serviceCode, firstBlock, blockCount);
        StringBuilder output = new StringBuilder();
        if (!result.isSuccess()) {
            output.append(getString(R.string.nfc_reader_felica_read_failed,
                    safeString(result.error))).append('\n');
            if (result.statusFlag1 >= 0) {
                output.append(getString(R.string.nfc_reader_felica_status_flags,
                        String.format(Locale.ROOT, "%02X", result.statusFlag1),
                        String.format(Locale.ROOT, "%02X", result.statusFlag2)));
            }
        } else {
            for (int i = 0; i < result.blocks.size(); i++) {
                appendReadableBlock(output, firstBlock + i, result.blocks.get(i));
                output.append('\n');
            }
            output.append(getString(R.string.nfc_reader_felica_read_count, result.blocks.size()));
        }
        String value = output.toString();
        runOnUiThread(() -> {
            felicaResultView.setText(value);
            felicaResultView.setVisibility(View.VISIBLE);
            statusView.setText(result.isSuccess() ? R.string.nfc_reader_felica_read_complete
                    : R.string.nfc_reader_felica_read_failed_status);
            protocolView.setText(protocolView.getText() + "\n\n" + value);
            lastReport = lastReport + "\n\n" + getString(R.string.nfc_reader_felica_read_title)
                    + "\n" + value;
            lastReportContainsSensitiveData = true;
            getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                    android.view.WindowManager.LayoutParams.FLAG_SECURE);
            copyButton.setEnabled(true);
        });
    }

    private void prepareType3NdefRead() {
        NfcFProtocolReader.Inspection inspection = latestFelicaInspection;
        if (inspection == null || !inspection.isAvailable() || latestType3NdefTagId == null
                || latestFelicaTagId == null
                || !latestType3NdefTagId.equalsIgnoreCase(latestFelicaTagId)) {
            type3NdefResultView.setText(R.string.nfc_reader_type3_ndef_unavailable);
            type3NdefResultView.setVisibility(View.VISIBLE);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_reader_type3_ndef_title)
                .setMessage(R.string.nfc_reader_type3_ndef_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.nfc_reader_type3_ndef_read_action, (dialog, which) -> {
                    pendingType3NdefRead = true;
                    pendingType3NdefTagId = latestType3NdefTagId;
                    pendingType3NdefIdm = inspection.idm.clone();
                    pendingType3NdefExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
                    type3NdefResultView.setText(R.string.nfc_reader_type3_ndef_retap);
                    type3NdefResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_type3_ndef_retap);
                }).show();
    }

    private void readType3NdefOnTap(Tag tag, byte[] idm) {
        NfcFProtocolReader.Type3NdefResult result = NfcFProtocolReader.readType3Ndef(tag, idm);
        StringBuilder report = new StringBuilder();
        NdefMessage message = null;
        String displayStatus;
        boolean messageFormatValid = true;
        if (!result.isSuccess()) {
            displayStatus = getString(R.string.nfc_reader_type3_ndef_failed, safeString(result.error));
        } else {
            NfcFProtocolReader.Type3AttributeInfo a = result.attributes;
            report.append(getString(R.string.nfc_reader_type3_ndef_attribute_summary,
                    String.format(Locale.ROOT, "%02X", a.mappingVersion), a.maxBlocksPerRead,
                    a.maxBlocksPerWrite, a.maxNdefBlocks, a.ndefLength,
                    a.readWriteFlag == 0 ? getString(R.string.nfc_reader_type3_ndef_read_only)
                            : getString(R.string.nfc_reader_type3_ndef_read_write)));
            try {
                if (result.message.length > 0) message = new NdefMessage(result.message);
                displayStatus = getString(R.string.nfc_reader_type3_ndef_success,
                        result.message.length);
            } catch (FormatException | RuntimeException invalidNdef) {
                displayStatus = getString(R.string.nfc_reader_type3_ndef_invalid_message);
                messageFormatValid = false;
                message = null;
            }
        }
        if (result.message != null) Arrays.fill(result.message, (byte) 0);
        final NdefMessage parsedMessage = message;
        final boolean parsedFormatValid = messageFormatValid;
        final String detail = report.toString();
        final String value = displayStatus + (detail.isEmpty() ? "" : "\n" + detail);
        runOnUiThread(() -> {
            type3NdefResultView.setText(value);
            type3NdefResultView.setVisibility(View.VISIBLE);
            statusView.setText(!result.isSuccess() ? R.string.nfc_reader_type3_ndef_failed_status
                    : (parsedFormatValid ? R.string.nfc_reader_type3_ndef_complete
                    : R.string.nfc_reader_type3_ndef_invalid_status));
            if (result.isSuccess() && parsedMessage != null) {
                renderNdefDetails(formatNdefMessageReport(parsedMessage));
                List<DecodedRecord> decoded = readDecodedContent(parsedMessage);
                renderDecodedRecords(decoded);
                decodedCard.setVisibility(decoded.isEmpty() ? View.GONE : View.VISIBLE);
                ndefCard.setVisibility(View.VISIBLE);
            }
            protocolView.setText(protocolView.getText() + "\n\n" + value);
            lastReport = lastReport + "\n\n" + getString(R.string.nfc_reader_type3_ndef_title)
                    + "\n" + value;
            lastReportContainsSensitiveData = true;
            getWindow().setFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE,
                    android.view.WindowManager.LayoutParams.FLAG_SECURE);
            copyButton.setEnabled(true);
        });
    }

    private String formatNdefMessageReport(NdefMessage message) {
        StringBuilder output = new StringBuilder();
        NdefRecord[] records = message.getRecords();
        output.append(getString(R.string.nfc_reader_record_count, records.length));
        for (int i = 0; i < records.length; i++) {
            output.append("\n\n").append(getString(R.string.nfc_reader_record_number, i + 1)).append('\n');
            appendRecordDetails(output, records[i], 0);
        }
        return output.toString();
    }

    private void clearPendingType3NdefRead() {
        byte[] idm = pendingType3NdefIdm;
        pendingType3NdefRead = false;
        pendingType3NdefTagId = null;
        pendingType3NdefIdm = null;
        pendingType3NdefExpiresAt = 0L;
        if (idm != null) Arrays.fill(idm, (byte) 0);
    }

    private void clearPendingFelicaRead() {
        byte[] idm = pendingFelicaIdm;
        pendingFelicaRead = false;
        pendingFelicaTagId = null;
        pendingFelicaIdm = null;
        pendingFelicaServiceCode = 0;
        pendingFelicaFirstBlock = 0;
        pendingFelicaBlockCount = 0;
        pendingFelicaExpiresAt = 0L;
        if (idm != null) Arrays.fill(idm, (byte) 0);
    }

    private void clearPendingNfcVRead() {
        byte[] uid = pendingNfcVUid;
        pendingNfcVRead = false;
        pendingNfcVTagId = null;
        pendingNfcVUid = null;
        pendingNfcVExpiresAt = 0L;
        if (uid != null) Arrays.fill(uid, (byte) 0);
    }

    private void clearPendingType1Read() {
        pendingType1Read = false;
        pendingType1TagId = null;
        pendingType1ExpiresAt = 0L;
    }

    private void updateType1Card(boolean isType1, String tagId) {
        type1Card.setVisibility(isType1 ? View.VISIBLE : View.GONE);
        latestType1TagId = isType1 ? tagId : null;
        clearPendingType1Read();
        type1ResultView.setText("");
        type1ResultView.setVisibility(View.GONE);
        // NfcA is checked again when the user confirms and re-presents the tag.
        type1ReadButton.setEnabled(isType1);
        if (isType1) {
            type1SummaryView.setText(R.string.nfc_reader_type1_rall_detected);
        } else {
            type1SummaryView.setText("");
        }
    }

    private void promptForType1Read() {
        String selectedTag = latestType1TagId;
        if (selectedTag == null) {
            type1ResultView.setText(R.string.nfc_reader_type1_rall_wrong_tag);
            type1ResultView.setVisibility(View.VISIBLE);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_reader_type1_rall_confirm_title)
                .setMessage(R.string.nfc_reader_type1_rall_confirm_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    clearPendingType1Read();
                    pendingType1Read = true;
                    pendingType1TagId = selectedTag;
                    pendingType1ExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
                    type1ResultView.setText(R.string.nfc_reader_type1_rall_retap);
                    type1ResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_type1_rall_retap);
                })
                .show();
    }

    private void readType1StaticMemoryOnTap(Tag tag) {
        NfcType1ProtocolReader.ReadResult result = NfcType1ProtocolReader.readAll(tag);
        StringBuilder output = new StringBuilder();
        if (!result.isSuccess()) {
            output.append(getString(R.string.nfc_reader_type1_rall_failed, safeString(result.error)));
        } else {
            output.append(getString(R.string.nfc_reader_type1_rall_summary,
                    String.format(Locale.ROOT, "%02X", result.hr0),
                    String.format(Locale.ROOT, "%02X", result.hr1))).append('\n');
            for (NfcType1ProtocolReader.Block block : result.blocks) {
                appendReadableBlock(output, block.number, block.data);
                output.append('\n');
            }
        }
        String value = output.toString();
        runOnUiThread(() -> {
            type1ResultView.setText(value);
            type1ResultView.setVisibility(View.VISIBLE);
            statusView.setText(result.isSuccess() ? R.string.nfc_reader_type1_rall_complete
                    : R.string.nfc_reader_type1_rall_failed);
            protocolView.setText(protocolView.getText() + "\n\n" + value);
            lastReport = lastReport + "\n\n" + getString(R.string.nfc_reader_type1_rall_title)
                    + "\n" + value;
            lastReportContainsSensitiveData = true;
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            copyButton.setEnabled(true);
        });
    }

    private void updateNfcVCard(NfcVProtocolReader.Inspection inspection, String tagId) {
        boolean isNfcV = inspection != null;
        nfcVCard.setVisibility(isNfcV ? View.VISIBLE : View.GONE);
        latestNfcVTagId = isNfcV ? tagId : null;
        clearPendingNfcVRead();
        nfcVResultView.setText("");
        nfcVResultView.setVisibility(View.GONE);
        if (!isNfcV || !inspection.isAvailable()) {
            nfcVSummaryView.setText(inspection == null ? "" : getString(
                    R.string.nfc_reader_nfcv_get_system_info_failed, safeString(inspection.error)));
            nfcVReadButton.setEnabled(false);
            return;
        }
        NfcVProtocolReader.SystemInformation info = inspection.systemInformation;
        if (info.blockCount != null && info.blockSize != null) {
            nfcVSummaryView.setText(getString(R.string.nfc_reader_nfcv_memory_geometry,
                    info.blockCount, info.blockSize, (long) info.blockCount * info.blockSize));
            nfcVReadButton.setEnabled(info.blockCount > 0);
        } else {
            nfcVSummaryView.setText(R.string.nfc_reader_nfcv_geometry_unavailable);
            nfcVReadButton.setEnabled(false);
        }
    }

    private void promptForNfcVBlockRead() {
        NfcVProtocolReader.Inspection inspection = latestNfcVInspection;
        if (inspection == null || !inspection.isAvailable() || latestNfcVTagId == null) {
            nfcVResultView.setText(R.string.nfc_reader_nfcv_read_unavailable);
            nfcVResultView.setVisibility(View.VISIBLE);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.nfc_reader_nfcv_read_confirm_title)
                .setMessage(R.string.nfc_reader_nfcv_read_confirm_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    clearPendingNfcVRead();
                    pendingNfcVRead = true;
                    pendingNfcVTagId = latestNfcVTagId;
                    pendingNfcVUid = inspection.systemInformation.uid.clone();
                    pendingNfcVExpiresAt = SystemClock.elapsedRealtime() + 30_000L;
                    nfcVResultView.setText(R.string.nfc_reader_nfcv_read_retap);
                    nfcVResultView.setVisibility(View.VISIBLE);
                    statusView.setText(R.string.nfc_reader_nfcv_read_retap);
                })
                .show();
    }

    private void readNfcVBlocksOnTap(Tag tag, byte[] expectedUid) {
        NfcVProtocolReader.ReadResult result = NfcVProtocolReader.readFirstBlocks(tag, expectedUid,
                NfcVProtocolReader.MAX_PREVIEW_BLOCKS);
        StringBuilder output = new StringBuilder();
        if (result.systemInformation == null || result.error != null) {
            output.append(getString(R.string.nfc_reader_nfcv_read_failed,
                    "NFC-V UID mismatch".equals(result.error)
                            ? getString(R.string.nfc_reader_nfcv_wrong_tag) : safeString(result.error)));
        } else {
            output.append(getString(R.string.nfc_reader_nfcv_read_summary,
                    result.blocks.size(), Nfc.toHex(result.systemInformation.uid))).append('\n');
            int readable = 0;
            for (NfcVProtocolReader.Block block : result.blocks) {
                if (block.isReadable()) {
                    readable++;
                    appendReadableBlock(output, block.number, block.data);
                    output.append('\n');
                } else {
                    output.append(getString(R.string.nfc_reader_nfcv_read_block_failed,
                            block.number, block.errorCode < 0 ? getString(R.string.nfc_reader_unknown)
                                    : String.format(java.util.Locale.ROOT, "%02X", block.errorCode))).append('\n');
                }
                int securityLabel = block.locked == null
                        ? R.string.nfc_reader_nfcv_block_security_unknown
                        : (block.locked ? R.string.nfc_reader_nfcv_block_security_locked
                                : R.string.nfc_reader_nfcv_block_security_unlocked);
                output.append(getString(securityLabel)).append('\n');
            }
            output.append(getString(R.string.nfc_reader_nfcv_read_count, readable, result.blocks.size()));
        }
        // When the ISO 15693 tag carries an NFC Forum Type 5 CC, also decode its NDEF TLV.
        // The same explicit re-tap confirmation covers this bounded, read-only NDEF inspection.
        NfcVProtocolReader.Type5NdefResult type5 =
                NfcVProtocolReader.readType5Ndef(tag, expectedUid);
        if (type5 != null && type5.isSuccess()) {
            output.append("\n\n").append(getString(R.string.nfc_reader_type5_ndef_summary,
                    type5.capabilityContainer.capacityBytes(),
                    type5.capabilityContainer.isWritable()
                            ? getString(R.string.nfc_reader_type3_ndef_read_write)
                            : getString(R.string.nfc_reader_type3_ndef_read_only),
                    type5.message.length));
            if (type5.message.length == 0) {
                output.append("\n").append(getString(R.string.nfc_reader_type5_ndef_empty));
            } else {
                try {
                    output.append("\n\n").append(formatNdefMessageReport(new NdefMessage(type5.message)));
                } catch (FormatException | RuntimeException malformed) {
                    output.append("\n").append(getString(R.string.nfc_reader_type5_ndef_invalid,
                            Nfc.toHex(type5.message)));
                }
            }
            if (type5.message != null) Arrays.fill(type5.message, (byte) 0);
            if (type5.memorySnapshot != null) Arrays.fill(type5.memorySnapshot, (byte) 0);
        }
        String value = output.toString();
        runOnUiThread(() -> {
            nfcVResultView.setText(value);
            nfcVResultView.setVisibility(View.VISIBLE);
            statusView.setText(R.string.nfc_reader_nfcv_read_complete);
            protocolView.setText(protocolView.getText() + "\n\n" + value);
            lastReport = lastReport + "\n\n" + getString(R.string.nfc_reader_nfcv_read_title)
                    + "\n" + value;
            lastReportContainsSensitiveData = true;
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            copyButton.setEnabled(true);
        });
    }

    private void appendMifareAdvancedReport(List<String> lines, MifareAdvancedReader.Result result) {
        lines.add("");
        lines.add(getString(R.string.nfc_mifare_adv_heading));
        if (result.family == MifareAdvancedReader.Result.FAMILY_PLUS) {
            lines.add(getString(R.string.nfc_mifare_adv_plus_detected));
            if (result.versionConfirmed && result.version.length >= 4) {
                lines.add(getString(R.string.nfc_mifare_adv_plus_generation, mifarePlusGeneration(result)));
                if (result.plusStorageBytes > 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_plus_capacity,
                            result.plusStorageBytes, result.plusStorageBytes / 1024));
                } else if (result.plusStorageCode >= 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_plus_capacity_unknown,
                            hexByte((byte) result.plusStorageCode)));
                }
                if (result.plusProtocolCode >= 0) {
                    int protocolLabel = result.plusProtocolCode == 0x05
                            ? R.string.nfc_mifare_adv_plus_protocol_iso14443_4
                            : R.string.nfc_mifare_adv_plus_protocol_unknown;
                    lines.add(protocolLabel == R.string.nfc_mifare_adv_plus_protocol_unknown
                            ? getString(protocolLabel, hexByte((byte) result.plusProtocolCode))
                            : getString(protocolLabel));
                }
                if (result.version.length >= 12) {
                    lines.add(getString(R.string.nfc_mifare_adv_implementation,
                            mifareImplementationType(result.version[1])));
                    lines.add(getString(R.string.nfc_mifare_adv_version,
                            hexByte(result.version[3]), hexByte(result.version[4]),
                            hexByte(result.version[10]), hexByte(result.version[11])));
                    if (result.version.length > 5) {
                        lines.add(getString(R.string.nfc_mifare_adv_storage_code, hexByte(result.version[5])));
                    }
                } else {
                    lines.add(getString(R.string.nfc_mifare_adv_plus_version_partial));
                }
                lines.add(getString(R.string.nfc_mifare_adv_raw_version, Nfc.toHex(result.version)));
            } else if (!result.versionConfirmed) {
                lines.add(getString(R.string.nfc_mifare_adv_plus_android_hint));
            } else {
                lines.add(getString(R.string.nfc_mifare_adv_plus_version_partial));
                if (result.version.length > 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_raw_version, Nfc.toHex(result.version)));
                }
            }
            lines.add(getString(R.string.nfc_mifare_adv_read_only_note));
            lines.add(getString(R.string.nfc_mifare_adv_plus_security_note));
            lines.add(getString(R.string.nfc_mifare_adv_plus_auth_not_implemented));
            return;
        }

        if (result.family == MifareAdvancedReader.Result.FAMILY_DESFIRE_LIGHT) {
            lines.add(getString(R.string.nfc_mifare_adv_desfire_light));
        } else {
            lines.add(getString(R.string.nfc_mifare_adv_desfire_detected,
                    desfireGeneration(result.version)));
        }
        if (result.version.length >= 12) {
            lines.add(getString(R.string.nfc_mifare_adv_implementation,
                    mifareImplementationType(result.version[1])));
            lines.add(getString(R.string.nfc_mifare_adv_version,
                    hexByte(result.version[3]), hexByte(result.version[4]),
                    hexByte(result.version[10]), hexByte(result.version[11])));
            if (result.version.length > 5) {
                lines.add(getString(R.string.nfc_mifare_adv_storage_code, hexByte(result.version[5])));
            }
            lines.add(getString(R.string.nfc_mifare_adv_raw_version, Nfc.toHex(result.version)));
        } else {
            lines.add(getString(R.string.nfc_mifare_adv_version_incomplete));
        }
        lines.add(getString(R.string.nfc_mifare_adv_read_only_note));
        if (!result.catalogSupported) {
            lines.add(getString(R.string.nfc_mifare_adv_catalog_profile_not_implemented));
            return;
        }

        if (result.piccKeySettings != null) {
            lines.add(getString(R.string.nfc_mifare_adv_picc_key_settings));
            appendMifareKeySettings(lines, result.piccKeySettings, true);
        } else if (result.piccKeySettingsStatus >= 0) {
            lines.add(getString(R.string.nfc_mifare_adv_key_settings_unavailable,
                    String.format(Locale.US, "%04X", result.piccKeySettingsStatus)));
        }

        if (!result.applicationListAvailable) {
            if (result.applicationListStatus >= 0) {
                lines.add(getString(R.string.nfc_mifare_adv_app_list_unavailable,
                        String.format(Locale.US, "%04X", result.applicationListStatus)));
            } else {
                lines.add(getString(R.string.nfc_mifare_adv_app_list_unavailable_unknown));
            }
            return;
        }

        lines.add(getString(R.string.nfc_mifare_adv_app_count, result.reportedApplicationCount));
        if (result.applicationListMalformed) lines.add(getString(R.string.nfc_mifare_adv_app_list_malformed));
        for (MifareAdvancedReader.Application app : result.applications) {
            lines.add(getString(R.string.nfc_mifare_adv_app_aid, Nfc.toHex(app.aid)));
            if (app.keySettings != null) {
                lines.add(getString(R.string.nfc_mifare_adv_app_key_settings));
                appendMifareKeySettings(lines, app.keySettings, false);
            } else if (app.keySettingsStatus >= 0) {
                lines.add(getString(R.string.nfc_mifare_adv_key_settings_unavailable,
                        String.format(Locale.US, "%04X", app.keySettingsStatus)));
            }

            if (!app.fileListAvailable) {
                if (app.fileListStatus >= 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_file_list_unavailable,
                            String.format(Locale.US, "%04X", app.fileListStatus)));
                } else {
                    lines.add(getString(R.string.nfc_mifare_adv_file_list_unavailable_unknown));
                }
                continue;
            }
            lines.add(getString(R.string.nfc_mifare_adv_file_count, app.reportedFileCount));
            for (MifareAdvancedReader.FileInfo file : app.files) {
                lines.add(getString(R.string.nfc_mifare_adv_file_line,
                        String.format(Locale.US, "%02X", file.fileId),
                        mifareDesfireFileType(file.fileType),
                        mifareDesfireCommunication(file.communication)));
                if (file.readWriteAccess >= 0 && file.changeAccess >= 0
                        && file.readAccess >= 0 && file.writeAccess >= 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_file_access,
                            mifareDesfireAccess(file.readWriteAccess),
                            mifareDesfireAccess(file.changeAccess),
                            mifareDesfireAccess(file.readAccess),
                            mifareDesfireAccess(file.writeAccess)));
                }
                if (file.dataSize >= 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_file_size, file.dataSize));
                } else if (file.recordSize >= 0 && file.maxRecords >= 0 && file.currentRecords >= 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_record_info,
                            file.recordSize, file.currentRecords, file.maxRecords));
                } else if (file.fileType == 2 && file.lowerLimit != Long.MIN_VALUE
                        && file.upperLimit != Long.MIN_VALUE && file.limitedCreditValue != Long.MIN_VALUE) {
                    lines.add(getString(R.string.nfc_mifare_adv_value_file_limits,
                            file.lowerLimit, file.upperLimit, file.limitedCreditValue,
                            yesNo(file.limitedCreditEnabled), yesNo(file.freeGetValueAllowed)));
                }
                if (file.settings.length > 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_file_raw, Nfc.toHex(file.settings)));
                }
            }
            if (app.files.size() < app.reportedFileCount) {
                lines.add(getString(R.string.nfc_mifare_adv_file_settings_partial,
                        app.files.size(), app.reportedFileCount));
                if (app.firstFileSettingsStatus >= 0) {
                    lines.add(getString(R.string.nfc_mifare_adv_file_settings_status,
                            String.format(Locale.US, "%04X", app.firstFileSettingsStatus)));
                }
            }
            if (app.filesTruncated || app.fileListMalformed) {
                lines.add(getString(R.string.nfc_mifare_adv_file_list_truncated));
            }
        }
        if (result.applicationsTruncated) lines.add(getString(R.string.nfc_mifare_adv_app_list_truncated));
        if (result.discoveryTimedOut) lines.add(getString(R.string.nfc_mifare_adv_discovery_timed_out));
        if (result.discoveryInterrupted) lines.add(getString(R.string.nfc_mifare_adv_discovery_interrupted));
    }

    private void appendMifareKeySettings(List<String> lines, byte[] settings, boolean piccLevel) {
        if (settings == null || settings.length < 2) return;
        int flags = settings[0] & 0xFF;
        int keyInfo = settings[1] & 0xFF;
        boolean configurationChangeable = (flags & 0x08) != 0;
        boolean createDeleteWithoutMaster = (flags & 0x04) != 0;
        boolean directoryWithoutMaster = (flags & 0x02) != 0;
        boolean masterKeyChangeable = (flags & 0x01) != 0;
        lines.add(getString(R.string.nfc_mifare_adv_key_flags,
                yesNo(configurationChangeable), yesNo(createDeleteWithoutMaster),
                yesNo(directoryWithoutMaster), yesNo(masterKeyChangeable)));
        if (!piccLevel) {
            int changeKeyAccess = (flags >>> 4) & 0x0F;
            lines.add(getString(R.string.nfc_mifare_adv_change_key_access,
                    mifareDesfireChangeKeyAccess(changeKeyAccess)));
            int keyCount = MifareAdvancedReader.applicationKeyCount(keyInfo);
            int algorithm = MifareAdvancedReader.keyAlgorithmCode(keyInfo);
            lines.add(getString(R.string.nfc_mifare_adv_key_algorithm,
                    mifareDesfireKeyAlgorithm(algorithm), keyCount));
        }
    }

    private String desfireGeneration(byte[] version) {
        if (version == null || version.length < 4) return getString(R.string.nfc_mifare_adv_generation_unknown);
        // NXP AN10833 identifies DESFire revisions from the hardware-major-version byte.
        int hardwareMajor = version[3] & 0xFF;
        switch (hardwareMajor) {
            case 0x11: return "EV1";
            case 0x22: return "EV2";
            case 0x33: return "EV3";
            case 0xA0: return "DUOX";
            default:
                return getString(R.string.nfc_mifare_adv_generation_code,
                        String.format(Locale.US, "%02X", hardwareMajor));
        }
    }

    private String mifarePlusGeneration(MifareAdvancedReader.Result result) {
        if (result == null || result.version.length < 4) {
            return getString(R.string.nfc_mifare_adv_generation_unknown);
        }
        if (result.plusGeneration == 1) return getString(R.string.nfc_mifare_adv_plus_ev1);
        if (result.plusGeneration == 2) return getString(R.string.nfc_mifare_adv_plus_ev2);
        if (result.plusGeneration == 3) return getString(R.string.nfc_mifare_adv_plus_ev3);
        return getString(R.string.nfc_mifare_adv_generation_code,
                String.format(Locale.US, "%02X", result.version[3] & 0xFF));
    }

    private String mifareImplementationType(byte typeByte) {
        switch ((typeByte >>> 4) & 0x0F) {
            case 0: return getString(R.string.nfc_mifare_adv_native_chip);
            case 8: return getString(R.string.nfc_mifare_adv_implementation_chip);
            case 9: return getString(R.string.nfc_mifare_adv_java_card_applet);
            case 10: return getString(R.string.nfc_mifare_adv_mifare_2go);
            default: return getString(R.string.nfc_mifare_adv_implementation_unknown);
        }
    }

    private String mifareDesfireKeyAlgorithm(int value) {
        switch (value) {
            case 0: return getString(R.string.nfc_mifare_adv_key_des_2k3des);
            case 1: return getString(R.string.nfc_mifare_adv_key_3k3des);
            case 2: return getString(R.string.nfc_mifare_adv_key_aes);
            default: return getString(R.string.nfc_mifare_adv_key_unknown, value);
        }
    }

    private String mifareDesfireFileType(int value) {
        switch (value) {
            case 0: return getString(R.string.nfc_mifare_adv_file_standard);
            case 1: return getString(R.string.nfc_mifare_adv_file_backup);
            case 2: return getString(R.string.nfc_mifare_adv_file_value);
            case 3: return getString(R.string.nfc_mifare_adv_file_linear_record);
            case 4: return getString(R.string.nfc_mifare_adv_file_cyclic_record);
            case 5: return getString(R.string.nfc_mifare_adv_file_transaction_mac);
            default: return getString(R.string.nfc_mifare_adv_file_unknown, value);
        }
    }

    private String mifareDesfireCommunication(int value) {
        switch (value) {
            case 0: return getString(R.string.nfc_mifare_adv_comm_plain);
            case 1: return getString(R.string.nfc_mifare_adv_comm_maced);
            case 3: return getString(R.string.nfc_mifare_adv_comm_encrypted);
            default: return getString(R.string.nfc_mifare_adv_comm_unknown, value);
        }
    }

    private String mifareDesfireAccess(int value) {
        if (value >= 0 && value <= 0x0D) return getString(R.string.nfc_mifare_adv_access_key, value);
        if (value == 0x0E) return getString(R.string.nfc_mifare_adv_access_free);
        if (value == 0x0F) return getString(R.string.nfc_mifare_adv_access_never);
        return getString(R.string.nfc_mifare_adv_access_unknown);
    }

    private String mifareDesfireChangeKeyAccess(int value) {
        if (value == 0) return getString(R.string.nfc_mifare_adv_change_key_master);
        if (value >= 1 && value <= 0x0D) return getString(R.string.nfc_mifare_adv_change_key_number, value);
        if (value == 0x0E) return getString(R.string.nfc_mifare_adv_change_key_same);
        if (value == 0x0F) return getString(R.string.nfc_mifare_adv_change_key_frozen);
        return getString(R.string.nfc_mifare_adv_access_unknown);
    }

    private String hexByte(byte value) { return String.format(Locale.US, "%02X", value & 0xFF); }

    private int nfcType2ModelName(NfcHardwareSecurity.Family family, MifareUltralight fallback) {
        switch (family) {
            case NTAG210: return R.string.nfc_chip_name_ntag210;
            case NTAG212: return R.string.nfc_chip_name_ntag212;
            case NTAG213: return R.string.nfc_chip_name_ntag213;
            case NTAG215: return R.string.nfc_chip_name_ntag215;
            case NTAG216: return R.string.nfc_chip_name_ntag216;
            case MIFARE_ULTRALIGHT_EV1_48: return R.string.nfc_chip_name_ultralight_ev1_48;
            case MIFARE_ULTRALIGHT_EV1_128: return R.string.nfc_chip_name_ultralight_ev1_128;
            case MIFARE_ULTRALIGHT_C: return R.string.nfc_chip_name_ultralight_c;
            default:
                // Do not label a generic Android TYPE_ULTRALIGHT_C transport result as
                // Ultralight C. The family must have passed the chip-level AUTHENTICATE probe.
                return R.string.nfc_reader_ultralight;
        }
    }

    /** Read every accessible Type-2 page, using exact NXP user-memory bounds when available. */
    private List<String> readUltralightPages(MifareUltralight tag) {
        List<String> lines = new ArrayList<>();
        int pagesRead = 0;
        try {
            // Keep a single technology connection for GET_VERSION and all READ commands. Opening
            // a second MifareUltralight wrapper around the same Tag here can tear down the first
            // session on some Android NFC stacks, leaving only the initial four-page READ usable.
            tag.connect();
            int detectedLastUserPage = NfcHardwareSecurity.getType2LastUserPage(tag);
            boolean exactLayout = detectedLastUserPage >= 4;
            // Never scan beyond the first 16 pages when no chip-specific memory layout has
            // been positively identified: later pages may be lock/configuration/key storage.
            // All nine managed chip families have an exact GET_VERSION layout or a verified
            // Ultralight C handshake and therefore use their model-specific range above.
            int pageLimit = exactLayout ? detectedLastUserPage + 1 : 16;
            lines.add(getString(R.string.nfc_reader_ultralight_public_pages));
            if (!exactLayout) {
                lines.add(getString(R.string.nfc_reader_type2_unknown_capacity_notice));
            }

            for (int page = 0; page < pageLimit; page += 4) {
                byte[] data;
                try {
                    data = tag.readPages(page);
                } catch (IOException | RuntimeException inaccessible) {
                    lines.add(getString(R.string.nfc_reader_page_read_stopped_generic, page));
                    break;
                }
                if (data == null || data.length < 16) {
                    if (data != null) Arrays.fill(data, (byte) 0);
                    lines.add(getString(R.string.nfc_reader_page_read_stopped_generic, page));
                    break;
                }
                int returnedPages = Math.min(4, pageLimit - page);
                for (int i = 0; i < returnedPages; i++) {
                    int offset = i * 4;
                    byte[] pageData = Arrays.copyOfRange(data, offset, offset + 4);
                    lines.add(getString(R.string.nfc_reader_page_data, page + i,
                            Nfc.toHex(pageData), printableAscii(pageData)));
                    Arrays.fill(pageData, (byte) 0);
                    pagesRead++;
                }
                Arrays.fill(data, (byte) 0);
            }
            lines.add(getString(R.string.nfc_reader_ultralight_pages_read, pagesRead));
            if (NfcHardwareSecurity.isUltralightCOnConnection(tag)) {
                // Never expose pages 40..47: these contain dynamic locks, counter,
                // authentication configuration and the secret 3DES authentication key.
                lines.add(getString(R.string.nfc_reader_ultralight_c_security_pages_hidden));
            }
            if (pagesRead == 0) lines.add(getString(R.string.nfc_reader_no_pages_read));
        } catch (IOException | RuntimeException e) {
            lines.add(getString(R.string.nfc_reader_page_read_stopped_generic, pagesRead));
            if (pagesRead == 0) lines.add(getString(R.string.nfc_reader_no_pages_read));
        } finally {
            try {
                tag.close();
            } catch (IOException ignored) { }
        }
        return lines;
    }

    /** Reads protected Type-2 pages only after PWD_AUTH succeeds. */
    private List<String> readUltralightPagesAuthenticated(Tag tag, String password) {
        List<String> lines = new ArrayList<>();
        byte[] memory = null;
        try {
            memory = NfcHardwareSecurity.readProtectedType2Memory(tag, password);
            lines.add(getString(R.string.nfc_reader_ultralight_authenticated_pages));
            int pageCount = memory.length / 4;
            for (int page = 0; page < pageCount; page++) {
                byte[] pageData = Arrays.copyOfRange(memory, page * 4, page * 4 + 4);
                lines.add(getString(R.string.nfc_reader_page_data, page,
                        Nfc.toHex(pageData), printableAscii(pageData)));
                Arrays.fill(pageData, (byte) 0);
            }
            lines.add(getString(R.string.nfc_reader_ultralight_pages_read, pageCount));
        } catch (IOException | RuntimeException e) {
            lines.add(getString(R.string.nfc_reader_protected_memory_read_failed));
        } finally {
            if (memory != null) Arrays.fill(memory, (byte) 0);
        }
        return lines;
    }

    private String printableAscii(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length);
        for (byte value : bytes) {
            int c = value & 0xFF;
            out.append(c >= 32 && c <= 126 ? (char) c : '.');
        }
        return out.toString();
    }

    private List<String> parsePpseApplications(byte[] response) {
        List<String> apps = new ArrayList<>();
        if (response == null || response.length < 2) return apps;
        byte[] body = Arrays.copyOf(response, response.length - 2); // Exclude SW1/SW2.
        parseApplicationTemplates(body, apps, 0);
        return apps;
    }

    private void parseApplicationTemplates(byte[] bytes, List<String> apps, int depth) {
        if (bytes == null || depth > 8) return;
        int pos = 0;
        while (pos < bytes.length) {
            Tlv tlv = readTlv(bytes, pos);
            if (tlv == null || tlv.next <= pos) return;
            pos = tlv.next;
            if (tlv.tag == 0x61) {
                List<Tlv> children = readChildren(tlv.value);
                String aid = null;
                String label = null;
                for (Tlv child : children) {
                    if (child.tag == 0x4F) aid = Nfc.toHex(child.value);
                    else if (child.tag == 0x50) label = asciiOrHex(child.value);
                }
                if (aid != null) {
                    String app = label == null || label.trim().isEmpty() ? getString(R.string.nfc_reader_app_aid, aid)
                            : getString(R.string.nfc_reader_app_label_aid, label, aid);
                    if (!apps.contains(app)) apps.add(app);
                }
                parseApplicationTemplates(tlv.value, apps, depth + 1);
            } else if (tlv.constructed) {
                parseApplicationTemplates(tlv.value, apps, depth + 1);
            }
        }
    }

    private List<Tlv> readChildren(byte[] bytes) {
        List<Tlv> result = new ArrayList<>();
        int pos = 0;
        while (pos < bytes.length) {
            Tlv tlv = readTlv(bytes, pos);
            if (tlv == null || tlv.next <= pos) break;
            result.add(tlv);
            pos = tlv.next;
        }
        return result;
    }

    private Tlv readTlv(byte[] bytes, int start) {
        if (start >= bytes.length) return null;
        int pos = start;
        int first = bytes[pos++] & 0xFF;
        int tag = first;
        if ((first & 0x1F) == 0x1F) {
            int count = 0;
            int b;
            do {
                if (pos >= bytes.length || count++ > 2) return null;
                b = bytes[pos++] & 0xFF;
                tag = (tag << 8) | b;
            } while ((b & 0x80) != 0);
        }
        if (pos >= bytes.length) return null;
        int length = bytes[pos++] & 0xFF;
        if (length == 0x81) {
            if (pos >= bytes.length) return null;
            length = bytes[pos++] & 0xFF;
        } else if (length == 0x82) {
            if (pos + 1 >= bytes.length) return null;
            length = ((bytes[pos] & 0xFF) << 8) | (bytes[pos + 1] & 0xFF);
            pos += 2;
        } else if ((length & 0x80) != 0) {
            return null;
        }
        if (length < 0 || length > bytes.length - pos) return null;
        return new Tlv(tag, (first & 0x20) != 0, Arrays.copyOfRange(bytes, pos, pos + length), pos + length);
    }

    private static final class Tlv {
        final int tag;
        final boolean constructed;
        final byte[] value;
        final int next;
        Tlv(int tag, boolean constructed, byte[] value, int next) {
            this.tag = tag;
            this.constructed = constructed;
            this.value = value;
            this.next = next;
        }
    }

    private String decodeTextPayload(byte[] payload) {
        if (payload == null || payload.length < 1) return getString(R.string.nfc_reader_empty_payload);
        int status = payload[0] & 0xFF;
        int languageLength = status & 0x3F;
        int textOffset = 1 + languageLength;
        if (textOffset > payload.length) return getString(R.string.nfc_reader_invalid_text_record);
        Charset charset = (status & 0x80) != 0 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8;
        String text = new String(payload, textOffset, payload.length - textOffset, charset);
        return text;
    }

    private static String decodeUriPayload(byte[] payload) {
        if (payload == null || payload.length == 0) return "";
        String[] prefixes = {"", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
                "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://", "ftp://",
                "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:", "sips:", "tftp://",
                "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://", "file://", "urn:epc:id:",
                "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:"};
        int prefix = payload[0] & 0xFF;
        String start = prefix < prefixes.length ? prefixes[prefix] : "";
        return start + new String(payload, 1, payload.length - 1, StandardCharsets.UTF_8);
    }

    private String printableUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        String value = new String(bytes, StandardCharsets.UTF_8);
        boolean printable = true;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isISOControl(c) && !Character.isWhitespace(c)) {
                printable = false;
                break;
            }
        }
        return printable ? value : Nfc.toHex(bytes);
    }

    private String asciiOrHex(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        for (byte b : bytes) if ((b & 0xFF) < 0x20 || (b & 0xFF) > 0x7E) return Nfc.toHex(bytes);
        return new String(bytes, StandardCharsets.US_ASCII);
    }

    private boolean hasSuccessStatus(byte[] response) {
        return response != null && response.length >= 2
                && response[response.length - 2] == (byte) 0x90 && response[response.length - 1] == 0x00;
    }

    private String statusWord(byte[] response) {
        if (response == null || response.length < 2) return getString(R.string.nfc_reader_apdu_no_status);
        return Nfc.toHex(new byte[]{response[response.length - 2], response[response.length - 1]});
    }

    private String mifareClassicType(int type) {
        switch (type) {
            case MifareClassic.TYPE_CLASSIC: return getString(R.string.nfc_reader_mifare_type_classic);
            case MifareClassic.TYPE_PLUS: return getString(R.string.nfc_reader_mifare_type_plus);
            case MifareClassic.TYPE_PRO: return getString(R.string.nfc_reader_mifare_type_pro);
            default: return getString(R.string.nfc_reader_unknown);
        }
    }

    private String yesNo(boolean value) {
        return getString(value ? R.string.nfc_reader_yes : R.string.nfc_reader_no);
    }
    private String safeString(String value) {
        return value == null ? getString(R.string.nfc_reader_unknown) : value;
    }

    private void copyReport() {
        if (lastReport.isEmpty()) return;
        if (lastReportContainsSensitiveData) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.nfc_reader_copy_sensitive_title)
                    .setMessage(R.string.nfc_reader_copy_sensitive_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.nfc_reader_copy_sensitive_action,
                            (dialog, which) -> copyReportToClipboard())
                    .show();
            return;
        }
        copyReportToClipboard();
    }

    private void copyReportToClipboard() {
        if (lastReport.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.nfc_reader_title), lastReport));
            Toast.makeText(this, R.string.nfc_reader_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void clearResults() {
        pendingProtectedReadPassword = null;
        pendingProtectedReadTagId = null;
        protectedReadPromptOpen = false;
        clearPendingDesfireAuthentication();
        clearPendingNtag424Authentication();
        clearPendingMifarePlusAuthentication();
        desfireAuthPromptOpen = false;
        mifarePlusSl1PromptOpen = false;
        desfireTmcSnapshots.clear();
        latestMifareAdvancedResult = null;
        ntag424SdmSensitiveResult = false;
        ntag424SdmCard.setVisibility(View.GONE);
        ntag424SdmButton.setEnabled(false);
        if (ntag424AuthButton != null) ntag424AuthButton.setEnabled(false);
        latestNtag424TagId = null;
        ntag424SdmResultView.setText("");
        ntag424SdmResultView.setVisibility(View.GONE);
        latestDesfireTagId = null;
        latestMifarePlusTagId = null;
        latestNfcVTagId = null;
        latestNfcVInspection = null;
        clearPendingNfcVRead();
        latestFelicaInspection = null;
        latestFelicaTagId = null;
        latestType3NdefTagId = null;
        clearPendingFelicaRead();
        clearPendingType3NdefRead();
        clearPendingType1Read();
        latestType1TagId = null;
        type1Card.setVisibility(View.GONE);
        type1ReadButton.setEnabled(false);
        type1ResultView.setText("");
        type1ResultView.setVisibility(View.GONE);
        type3NdefReadButton.setVisibility(View.GONE);
        type3NdefReadButton.setEnabled(false);
        type3NdefResultView.setText("");
        type3NdefResultView.setVisibility(View.GONE);
        felicaCard.setVisibility(View.GONE);
        felicaReadButton.setEnabled(false);
        felicaResultView.setText("");
        felicaResultView.setVisibility(View.GONE);
        nfcVCard.setVisibility(View.GONE);
        nfcVReadButton.setEnabled(false);
        nfcVResultView.setText("");
        nfcVResultView.setVisibility(View.GONE);
        lastReport = "";
        lastReportContainsSensitiveData = false;
        latestTagSupportsIsoDep = false;
        latestTagHasEmvApp = false;
        emvReadArmed = false;
        emvFullDataArmed = false;
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        emvReadButton.setEnabled(false);
        emvFullReadButton.setEnabled(false);
        emvCard.setVisibility(View.GONE);
        desfireAuthCard.setVisibility(View.GONE);
        desfireAuthButton.setEnabled(false);
        desfireAuthResultView.setText("");
        desfireAuthResultView.setVisibility(View.GONE);
        mifarePlusSl1Card.setVisibility(View.GONE);
        mifarePlusSl1ReadButton.setEnabled(false);
        mifarePlusSl1WriteButton.setEnabled(false);
        mifarePlusSl1ResultView.setText("");
        mifarePlusSl1ResultView.setVisibility(View.GONE);
        clearEmvPresentation();
        resetTechnicalDisclosure();
        idView.setText(R.string.nfc_reader_not_scanned);
        technologiesView.setText(R.string.nfc_reader_not_scanned);
        ndefView.removeAllViews();
        decodedFieldsContainer.removeAllViews();
        memoryPreviewFieldsContainer.removeAllViews();
        memoryPreviewCard.setVisibility(View.GONE);
        memoryPreviewCountView.setText("");
        desfireCatalogView.setText("");
        protocolView.setText(R.string.nfc_reader_not_scanned);
        protocolCard.setVisibility(View.GONE);
        ndefCard.setVisibility(View.GONE);
        decodedCard.setVisibility(View.GONE);
        copyButton.setEnabled(false);
        if (nfcAdapter != null && nfcAdapter.isEnabled()) statusView.setText(R.string.nfc_reader_waiting);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
