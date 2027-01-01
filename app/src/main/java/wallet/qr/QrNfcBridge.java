package wallet.qr;

import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import wallet.main.R;

/** Shared QR/NFC payload parsing and action routing. Keeps one source of truth for content semantics. */
public final class QrNfcBridge {
    public static final class DisplayField {
        public final int labelResource;
        public final String value;
        public final int valueResource;

        private DisplayField(int labelResource, String value, int valueResource) {
            this.labelResource = labelResource;
            this.value = value == null ? "" : value;
            this.valueResource = valueResource;
        }
    }

    private QrNfcBridge() { }

    /** Build the standard payload used by QR Tool for an NFC-supported content type. */
    public static String buildPayload(String type, Map<String, String> values) {
        return QrPayloadBuilder.build(type, values);
    }

    /** Returns the localized QR Tool action label, or zero when the payload has no safe action. */
    public static int actionLabel(String payload) {
        QrContentClassifier.Detection detection = QrContentClassifier.detect(payload);
        return detection.actionable ? detection.actionLabel : 0;
    }

    /** Creates the same explicit, user-confirmed Android action used by QR Scan. */
    public static Intent createActionIntent(Context context, String payload) {
        if (actionLabel(payload) == 0) return null;
        return QrContentClassifier.createIntent(context, payload);
    }


    /** Store a scanned NFC payload in the same local history used by QR Scan. */
    public static String addToHistory(Context context, String payload) {
        if (payload == null || payload.trim().isEmpty()) return "";
        try {
            QrPayloadParser.ParsedContent parsed = QrPayloadParser.parse(context, payload);
            return QrHistoryStore.add(context, payload,
                    context.getString(R.string.qr_tools_format_nfc_ndef), parsed.type,
                    QrHistoryStore.SOURCE_SCANNED, parsed.values, -1, -1, -1);
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    /** Toggle the shared QR/NFC history favorite state for one scanned NDEF record. */
    public static void toggleFavorite(Context context, String historyId) {
        if (historyId != null && !historyId.isEmpty()) {
            QrHistoryStore.toggleFavorite(context, historyId);
        }
    }

    /** Open QR Generate prefilled with the structured payload read from NFC. */
    public static Intent createQrGeneratorIntent(Context context, String payload) {
        QrPayloadParser.ParsedContent parsed = QrPayloadParser.parse(context, payload);
        Intent intent = new Intent(context, QrGenerateActivity.class);
        intent.putExtra(QrGenerateActivity.EXTRA_INITIAL_CONTENT, payload);
        intent.putExtra(QrGenerateActivity.EXTRA_INITIAL_TYPE, parsed.type);
        intent.putExtra(QrGenerateActivity.EXTRA_INITIAL_FIELDS, QrHistoryStore.serializeFields(parsed.values));
        intent.putExtra(QrGenerateActivity.EXTRA_INITIAL_FORMAT, "QR_CODE");
        return intent;
    }

    /** Exposes QR Tool's structured parser to NFC without duplicating its payload rules. */
    public static List<DisplayField> parseDisplayFields(Context context, String payload) {
        List<DisplayField> result = new ArrayList<>();
        try {
            QrPayloadParser.ParsedContent parsed = QrPayloadParser.parse(context, payload);
            for (QrPayloadParser.Field field : parsed.displayFields) {
                result.add(new DisplayField(field.label, field.value, field.valueResource));
            }
        } catch (RuntimeException ignored) {
            // Malformed or vendor-specific NDEF data stays visible in the raw record view.
        }
        return result;
    }
}
