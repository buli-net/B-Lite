package wallet.report;

import android.content.Context;
import android.content.SharedPreferences;

/** Stores the user-selected report recipient. No recipient is preconfigured. */
public final class ReportSettings {
    private static final String PREFS = "issue_report_settings";
    private static final String KEY_RECIPIENT = "recipient_email";

    private ReportSettings() {
    }

    public static String getRecipient(Context context) {
        return preferences(context).getString(KEY_RECIPIENT, "").trim();
    }

    public static void setRecipient(Context context, String recipient) {
        preferences(context).edit()
                .putString(KEY_RECIPIENT, recipient == null ? "" : recipient.trim())
                .apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
