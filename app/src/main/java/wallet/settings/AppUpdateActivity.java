package wallet.settings;

import android.os.Bundle;
import android.text.Html;
import android.text.Spanned;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.widget.Toolbar;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import wallet.main.R;
import wallet.ui.BaseActivity;

/** Settings screen for checking and viewing B-Lite releases. */
public class AppUpdateActivity extends BaseActivity {
    private TextView latestVersionValue;
    private TextView releaseDateValue;
    private TextView statusView;
    private TextView newsView;
    private Button checkButton;
    private Button updateButton;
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
        SwitchCompat automaticSwitch = findViewById(R.id.automaticUpdateSwitch);

        currentVersionValue.setText(getInstalledVersionName());
        automaticSwitch.setChecked(AppUpdateChecker.isAutomaticCheckEnabled(this));
        automaticSwitch.setOnCheckedChangeListener((button, checked) ->
                AppUpdateChecker.setAutomaticCheckEnabled(this, checked));
        checkButton.setOnClickListener(view -> checkNow());
        updateButton.setOnClickListener(view -> {
            if (latestResult != null && !AppUpdateChecker.openDownloadPage(
                    this, latestResult.downloadUrl)) {
                Toast.makeText(this, R.string.app_update_action_open_download_failed,
                        Toast.LENGTH_SHORT).show();
            }
        });

        checkNow();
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
        checkButton.setEnabled(false);
        statusView.setText(R.string.app_update_status_checking);
        AppUpdateChecker.check(this, result -> {
            if (isFinishing() || isDestroyed()) return;
            checkButton.setEnabled(true);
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
