package wallet.settings;

import android.os.Bundle;
import android.text.Html;
import android.text.Spanned;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.widget.Toolbar;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** Settings screen for checking and viewing application releases. */
public class AppUpdateActivity extends BaseActivity {
    static final String EXTRA_OPENED_FROM_UPDATE_NOTIFICATION =
            "wallet.settings.extra.OPENED_FROM_UPDATE_NOTIFICATION";
    private TextView latestVersionValue;
    private TextView releaseDateValue;
    private TextView statusView;
    private TextView newsView;
    private Button checkButton;
    private Button updateButton;
    private EditText serverInput;
    private String savedUpdateHost;
    private AppUpdateChecker.Result latestResult;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_app_update);

        Toolbar toolbar = findViewById(R.id.toolbar_app_update);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.app_update_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(view -> finish());

        TextView currentVersionValue = findViewById(R.id.currentVersionValue);
        latestVersionValue = findViewById(R.id.latestVersionValue);
        releaseDateValue = findViewById(R.id.releaseDateValue);
        statusView = findViewById(R.id.appUpdateStatus);
        newsView = findViewById(R.id.appUpdateNewsBody);
        checkButton = findViewById(R.id.appUpdateCheckButton);
        updateButton = findViewById(R.id.appUpdateButton);
        serverInput = findViewById(R.id.appUpdateServerInput);
        savedUpdateHost = AppUpdateChecker.getUpdateHost(this);
        serverInput.setText(savedUpdateHost);
        findViewById(R.id.appUpdateSaveServerButton).setOnClickListener(view -> saveUpdateHost());
        SwitchCompat automaticSwitch = findViewById(R.id.automaticUpdateSwitch);
        Spinner intervalSpinner = findViewById(R.id.appUpdateIntervalSpinner);

        currentVersionValue.setText(getInstalledVersionName());
        boolean automaticChecksEnabled = AppUpdateChecker.isAutomaticCheckEnabled(this);
        automaticSwitch.setChecked(automaticChecksEnabled);

        String[] intervalOptions = getResources().getStringArray(
                R.array.app_update_interval_options);
        int[] intervalMinutesOptions =
                AppUpdateChecker.getSupportedAutomaticCheckIntervalsMinutes();
        ArrayAdapter<String> intervalAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, intervalOptions);
        intervalAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        intervalSpinner.setAdapter(intervalAdapter);
        intervalSpinner.setSelection(indexOfInterval(intervalMinutesOptions,
                AppUpdateChecker.getAutomaticCheckIntervalMinutes(this)));
        intervalSpinner.setEnabled(automaticChecksEnabled);
        intervalSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                       int position, long id) {
                if (position < 0 || position >= intervalMinutesOptions.length) return;
                int selectedMinutes = intervalMinutesOptions[position];
                if (selectedMinutes != AppUpdateChecker.getAutomaticCheckIntervalMinutes(
                        AppUpdateActivity.this)) {
                    AppUpdateChecker.setAutomaticCheckIntervalMinutes(
                            AppUpdateActivity.this, selectedMinutes);
                }
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        automaticSwitch.setOnCheckedChangeListener((button, checked) -> {
            AppUpdateChecker.setAutomaticCheckEnabled(this, checked);
            intervalSpinner.setEnabled(checked);
        });
        checkButton.setOnClickListener(view -> checkNow());
        updateButton.setOnClickListener(view -> {
            if (latestResult != null) {
                AppUpdateChecker.showDownloadOptions(this, latestResult.downloadUrl);
            }
        });

        if (savedUpdateHost.isEmpty()) {
            statusView.setText(R.string.app_update_status_server_required);
        } else {
            checkNow();
        }
    }

    private void saveUpdateHost() {
        String entered = serverInput.getText().toString().trim();
        String normalized = AppUpdateChecker.normalizeUpdateHost(entered);
        if (normalized == null) {
            serverInput.setError(getString(R.string.app_update_server_invalid));
            return;
        }
        if (normalized.equals(savedUpdateHost)) {
            Toast.makeText(this, R.string.app_update_server_unchanged, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!AppUpdateChecker.setUpdateHost(this, normalized)) {
            serverInput.setError(getString(R.string.app_update_server_invalid));
            return;
        }

        savedUpdateHost = normalized;
        serverInput.setText(savedUpdateHost);
        serverInput.setError(null);
        if (savedUpdateHost.isEmpty()) {
            latestResult = null;
            latestVersionValue.setText(R.string.app_update_version_unavailable);
            releaseDateValue.setVisibility(View.GONE);
            updateButton.setVisibility(View.GONE);
            newsView.setText(R.string.app_update_no_whats_new);
            statusView.setText(R.string.app_update_status_server_required);
            checkButton.setEnabled(true);
            Toast.makeText(this, R.string.app_update_server_cleared, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, R.string.app_update_server_saved, Toast.LENGTH_SHORT).show();
        checkNow();
    }

    private int indexOfInterval(int[] supportedIntervals, int intervalMinutes) {
        for (int index = 0; index < supportedIntervals.length; index++) {
            if (supportedIntervals[index] == intervalMinutes) return index;
        }
        return 4;
    }

    private String getInstalledVersionName() {
        try {
            android.content.pm.PackageInfo info = getPackageManager()
                    .getPackageInfo(getPackageName(), 0);
            return info.versionName == null ? getString(R.string.app_update_version_unavailable)
                    : info.versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            return getString(R.string.app_update_version_unavailable);
        }
    }

    private void checkNow() {
        String visibleHost = AppUpdateChecker.normalizeUpdateHost(
                serverInput.getText().toString());
        if (visibleHost == null) {
            serverInput.setError(getString(R.string.app_update_server_invalid));
            return;
        }
        if (savedUpdateHost.isEmpty()) {
            serverInput.setError(getString(R.string.app_update_server_required));
            statusView.setText(R.string.app_update_status_server_required);
            return;
        }
        if (!savedUpdateHost.equals(visibleHost)) {
            Toast.makeText(this, R.string.app_update_server_save_before_check,
                    Toast.LENGTH_LONG).show();
            return;
        }
        String checkedHost = savedUpdateHost;
        checkButton.setEnabled(false);
        statusView.setText(R.string.app_update_status_checking);
        AppUpdateChecker.check(this, result -> {
            if (isFinishing() || isDestroyed()) return;
            checkButton.setEnabled(true);
            if (!checkedHost.equals(savedUpdateHost)
                    || !checkedHost.equals(AppUpdateChecker.getUpdateHost(this))) {
                return;
            }
            if (result == null || !result.successful) {
                latestResult = null;
                latestVersionValue.setText(R.string.app_update_version_unavailable);
                releaseDateValue.setVisibility(View.GONE);
                statusView.setText(R.string.app_update_status_failed);
                newsView.setText(R.string.app_update_no_whats_new);
                updateButton.setVisibility(View.GONE);
                return;
            }
            latestResult = result;
            latestVersionValue.setText(result.latestVersionName);
            if (result.releaseDate.isEmpty()) {
                releaseDateValue.setVisibility(View.GONE);
            } else {
                releaseDateValue.setVisibility(View.VISIBLE);
                releaseDateValue.setText(getString(R.string.app_update_release_date,
                        result.releaseDate));
            }
            statusView.setText(result.updateAvailable
                    ? R.string.app_update_status_available : R.string.app_update_status_current);
            if (result.releaseNotes.isEmpty()) {
                newsView.setText(R.string.app_update_no_whats_new);
            } else {
                newsView.setText(formatMarkdown(result.releaseNotes));
            }
            updateButton.setVisibility(result.updateAvailable ? View.VISIBLE : View.GONE);
        });
    }

    private Spanned formatMarkdown(String markdown) {
        StringBuilder html = new StringBuilder();
        String[] lines = markdown.replace("\r", "").split("\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                html.append("<br>");
                continue;
            }
            String escaped = escapeHtml(line);
            if (line.startsWith("### ")) {
                html.append("<b>").append(escapeHtml(line.substring(4))).append("</b><br>");
            } else if (line.startsWith("## ")) {
                html.append("<b>").append(escapeHtml(line.substring(3))).append("</b><br>");
            } else if (line.startsWith("# ")) {
                html.append("<b>").append(escapeHtml(line.substring(2))).append("</b><br>");
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                html.append("&#8226; ").append(escapeHtml(line.substring(2))).append("<br>");
            } else {
                Matcher bold = Pattern.compile("\\*\\*(.+?)\\*\\*").matcher(escaped);
                StringBuffer formatted = new StringBuffer();
                while (bold.find()) {
                    bold.appendReplacement(formatted, "<b>" + Matcher.quoteReplacement(bold.group(1)) + "</b>");
                }
                bold.appendTail(formatted);
                html.append(formatted).append("<br>");
            }
        }
        return Html.fromHtml(html.toString(), Html.FROM_HTML_MODE_COMPACT);
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
