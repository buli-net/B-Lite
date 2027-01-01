package wallet.settings;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;
import android.widget.TextView;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.util.Patterns;
import android.os.Handler;
import android.os.Looper;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.lang.ref.WeakReference;

import wallet.browser.BrowserActivity;
import wallet.main.R;

/** Fetches release metadata from the configured update endpoint. */
public final class AppUpdateChecker {
    private static final String PREFS_NAME = "app_update_preferences";
    private static final String KEY_UPDATE_HOST = "update_host";
    private static final String KEY_AUTOMATIC_CHECK = "automatic_check_enabled";
    private static final String KEY_AUTOMATIC_CHECK_INTERVAL_MINUTES =
            "automatic_check_interval_minutes";
    private static final int DEFAULT_AUTOMATIC_CHECK_INTERVAL_MINUTES = 360;
    private static final int[] SUPPORTED_AUTOMATIC_CHECK_INTERVALS_MINUTES =
            {15, 30, 60, 180, 360, 720, 1440};
    private static final String KEY_LAST_NOTIFIED_VERSION_CODE = "last_notified_version_code";
    private static final Object LIFECYCLE_LOCK = new Object();
    private static boolean lifecycleCallbacksRegistered;
    private static int startedActivityCount;
    private static boolean applicationInBackground = true;
    private static boolean foregroundCheckRequested;
    private static boolean automaticCheckInProgress;
    private static boolean skipNextForegroundCheck;
    private static Runnable backgroundTransitionRunnable;
    private static WeakReference<Activity> currentResumedActivity = new WeakReference<>(null);
    private static Result pendingAutomaticResult;
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private AppUpdateChecker() { }

    public interface Callback {
        void onComplete(Result result);
    }

    public static final class Result {
        public final String latestVersionName;
        public final long latestVersionCode;
        public final String releaseDate;
        public final String downloadUrl;
        public final String releaseNotes;
        public final boolean updateAvailable;
        public final boolean successful;

        private Result(long currentCode, RemoteVersion remote, String notes, boolean ok) {
            latestVersionName = remote == null ? null : remote.versionName;
            latestVersionCode = remote == null ? 0L : remote.versionCode;
            releaseDate = remote == null ? null : remote.releaseDate;
            downloadUrl = remote == null ? null : remote.downloadUrl;
            releaseNotes = notes == null ? "" : notes;
            updateAvailable = remote != null && remote.versionCode > currentCode;
            successful = ok;
        }
    }

    private static final class RemoteVersion {
        final long versionCode;
        final String versionName;
        final String releaseDate;
        final String downloadUrl;

        RemoteVersion(long code, String name, String date, String download) {
            versionCode = code;
            versionName = name;
            releaseDate = date;
            downloadUrl = download;
        }
    }

    /** Returns the user-configured HTTPS host for the update manifest, or an empty string. */
    public static String getUpdateHost(Context context) {
        String saved = preferences(context).getString(KEY_UPDATE_HOST, "");
        String normalized = normalizeUpdateHost(saved);
        return normalized == null ? "" : normalized;
    }

    /** Normalizes a bare domain or HTTPS origin. Returns null when the value is invalid. */
    public static String normalizeUpdateHost(String value) {
        if (value == null) return "";
        String candidate = value.trim();
        if (candidate.isEmpty()) return "";
        if (!candidate.contains("://")) candidate = "https://" + candidate;

        Uri uri = Uri.parse(candidate);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null) {
            return null;
        }
        String path = uri.getPath();
        if (path != null && !path.isEmpty() && !"/".equals(path)) return null;

        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        if (!Patterns.DOMAIN_NAME.matcher(host).matches()
                && !Patterns.IP_ADDRESS.matcher(host).matches()) {
            return null;
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) return null;
        return host + (port > 0 && port != 443 ? ":" + port : "");
    }

    /** Saves or clears the update host and invalidates notifications from the previous source. */
    public static boolean setUpdateHost(Context context, String value) {
        String normalized = normalizeUpdateHost(value);
        if (normalized == null) return false;
        Context appContext = context.getApplicationContext();
        if (normalized.equals(getUpdateHost(appContext))) return true;

        preferences(appContext).edit()
                .putString(KEY_UPDATE_HOST, normalized)
                .remove(KEY_LAST_NOTIFIED_VERSION_CODE)
                .apply();
        AppUpdateNotifications.cancel(appContext);
        synchronized (LIFECYCLE_LOCK) {
            pendingAutomaticResult = null;
            skipNextForegroundCheck = false;
        }
        return true;
    }

    public static boolean hasConfiguredUpdateHost(Context context) {
        return !getUpdateHost(context).isEmpty();
    }

    public static boolean isAutomaticCheckEnabled(Context context) {
        return preferences(context).getBoolean(KEY_AUTOMATIC_CHECK, true);
    }

    /** Returns the supported periodic intervals in minutes, ordered as shown in the settings UI. */
    public static int[] getSupportedAutomaticCheckIntervalsMinutes() {
        return SUPPORTED_AUTOMATIC_CHECK_INTERVALS_MINUTES.clone();
    }

    /** Returns the saved periodic interval in minutes, defaulting to six hours. */
    public static int getAutomaticCheckIntervalMinutes(Context context) {
        int saved = preferences(context).getInt(KEY_AUTOMATIC_CHECK_INTERVAL_MINUTES,
                DEFAULT_AUTOMATIC_CHECK_INTERVAL_MINUTES);
        return isSupportedAutomaticCheckInterval(saved)
                ? saved : DEFAULT_AUTOMATIC_CHECK_INTERVAL_MINUTES;
    }

    /** Saves the selected interval and replaces the periodic work when automatic checks are on. */
    public static void setAutomaticCheckIntervalMinutes(Context context, int intervalMinutes) {
        if (!isSupportedAutomaticCheckInterval(intervalMinutes)) return;

        Context appContext = context.getApplicationContext();
        if (getAutomaticCheckIntervalMinutes(appContext) == intervalMinutes) return;

        preferences(appContext).edit()
                .putInt(KEY_AUTOMATIC_CHECK_INTERVAL_MINUTES, intervalMinutes)
                .apply();

        if (isAutomaticCheckEnabled(appContext)) {
            try {
                AppUpdateWorkerScheduler.reschedule(appContext);
            } catch (RuntimeException ignored) {
                // The saved interval is applied the next time the schedule is initialized.
            }
        }
    }

    private static boolean isSupportedAutomaticCheckInterval(int intervalMinutes) {
        for (int supported : SUPPORTED_AUTOMATIC_CHECK_INTERVALS_MINUTES) {
            if (supported == intervalMinutes) return true;
        }
        return false;
    }

    public static void setAutomaticCheckEnabled(Context context, boolean enabled) {
        Context appContext = context.getApplicationContext();
        preferences(appContext).edit().putBoolean(KEY_AUTOMATIC_CHECK, enabled).apply();
        if (enabled) {
            try {
                AppUpdateWorkerScheduler.schedule(appContext);
            } catch (RuntimeException ignored) {
                // Foreground checks remain available if background scheduling is unavailable.
            }
            return;
        }

        try {
            AppUpdateWorkerScheduler.cancel(appContext);
        } catch (RuntimeException ignored) {
            // The saved preference prevents a running worker from publishing a notification.
        }
        AppUpdateNotifications.cancel(appContext);
        preferences(appContext).edit().remove(KEY_LAST_NOTIFIED_VERSION_CODE).apply();
        synchronized (LIFECYCLE_LOCK) {
            pendingAutomaticResult = null;
            foregroundCheckRequested = false;
        }
    }

    /** Refreshes device scheduling after the user restores the update preferences. */
    public static void onAppSettingsRestored(Context context) {
        if (context == null) return;
        Context appContext = context.getApplicationContext();
        try {
            preferences(appContext).edit().remove(KEY_LAST_NOTIFIED_VERSION_CODE).apply();
        } catch (RuntimeException ignored) {
            // Notification bookkeeping must not interrupt wallet restoration.
        }
        try {
            AppUpdateNotifications.cancel(appContext);
        } catch (RuntimeException ignored) {
            // Notification access may be unavailable or revoked on this device.
        }
        synchronized (LIFECYCLE_LOCK) {
            pendingAutomaticResult = null;
            foregroundCheckRequested = false;
            skipNextForegroundCheck = false;
        }
        try {
            if (isAutomaticCheckEnabled(appContext) && hasConfiguredUpdateHost(appContext)) {
                AppUpdateWorkerScheduler.reschedule(appContext);
            } else {
                AppUpdateWorkerScheduler.cancel(appContext);
            }
        } catch (RuntimeException ignored) {
            // Restored preferences remain valid; scheduling can be initialized on a later launch.
        }
    }

    static long getLastNotifiedVersionCode(Context context) {
        return preferences(context).getLong(KEY_LAST_NOTIFIED_VERSION_CODE, 0L);
    }

    static void setLastNotifiedVersionCode(Context context, long versionCode) {
        preferences(context).edit()
                .putLong(KEY_LAST_NOTIFIED_VERSION_CODE, versionCode)
                .apply();
    }

    /**
     * Tracks actual process foreground/background transitions. Register from the launcher
     * activity before its first onStart so switches between wallet activities do not count
     * as leaving the app.
     */
    public static void registerForegroundTracking(Application application) {
        synchronized (LIFECYCLE_LOCK) {
            if (lifecycleCallbacksRegistered) return;
            lifecycleCallbacksRegistered = true;
        }
        // Unique periodic work is idempotent; this also repairs a missing schedule
        // after process recreation or an app update.
        try {
            if (isAutomaticCheckEnabled(application)) {
                AppUpdateWorkerScheduler.schedule(application);
            } else {
                AppUpdateWorkerScheduler.cancel(application);
            }
        } catch (RuntimeException ignored) {
            // Foreground version checks remain available if WorkManager cannot initialize.
        }
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, android.os.Bundle state) { }
            @Override
            public void onActivityResumed(Activity activity) {
                boolean shouldCheck;
                synchronized (LIFECYCLE_LOCK) {
                    currentResumedActivity = new WeakReference<>(activity);
                    shouldCheck = foregroundCheckRequested;
                }
                if (shouldCheck) {
                    MAIN_HANDLER.post(() -> checkOnAppForeground(activity));
                }
            }

            @Override
            public void onActivityPaused(Activity activity) {
                synchronized (LIFECYCLE_LOCK) {
                    if (currentResumedActivity.get() == activity) {
                        currentResumedActivity = new WeakReference<>(null);
                    }
                }
            }
            @Override public void onActivitySaveInstanceState(Activity activity, android.os.Bundle state) { }
            @Override public void onActivityDestroyed(Activity activity) { }

            @Override
            public void onActivityStarted(Activity activity) {
                synchronized (LIFECYCLE_LOCK) {
                    if (backgroundTransitionRunnable != null) {
                        MAIN_HANDLER.removeCallbacks(backgroundTransitionRunnable);
                        backgroundTransitionRunnable = null;
                    }
                    if (startedActivityCount == 0 && applicationInBackground) {
                        applicationInBackground = false;
                        foregroundCheckRequested = true;
                    }
                    if (activity instanceof AppUpdateActivity
                            && activity.getIntent() != null
                            && activity.getIntent().getBooleanExtra(
                            AppUpdateActivity.EXTRA_OPENED_FROM_UPDATE_NOTIFICATION, false)) {
                        if (foregroundCheckRequested) {
                            // The update page performs its own explicit refresh; avoid
                            // opening a second automatic dialog over that page.
                            skipNextForegroundCheck = true;
                        }
                        activity.getIntent().removeExtra(
                                AppUpdateActivity.EXTRA_OPENED_FROM_UPDATE_NOTIFICATION);
                    }
                    startedActivityCount++;
                }
            }

            @Override
            public void onActivityStopped(Activity activity) {
                synchronized (LIFECYCLE_LOCK) {
                    if (startedActivityCount > 0) startedActivityCount--;
                    if (startedActivityCount == 0) {
                        backgroundTransitionRunnable = () -> {
                            synchronized (LIFECYCLE_LOCK) {
                                if (startedActivityCount == 0) {
                                    applicationInBackground = true;
                                }
                                backgroundTransitionRunnable = null;
                            }
                        };
                        // Debounce activity hand-offs (for example MainActivity -> BrowserActivity).
                        MAIN_HANDLER.postDelayed(backgroundTransitionRunnable, 700L);
                    }
                }
            }
        });
    }

    /** Runs an automatic check only when the app has genuinely entered the foreground. */
    public static void checkOnAppForeground(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (!hasConfiguredUpdateHost(activity)) {
            synchronized (LIFECYCLE_LOCK) {
                pendingAutomaticResult = null;
                foregroundCheckRequested = false;
                skipNextForegroundCheck = false;
            }
            AppUpdateNotifications.cancel(activity);
            return;
        }
        if (!isAutomaticCheckEnabled(activity)) {
            synchronized (LIFECYCLE_LOCK) {
                pendingAutomaticResult = null;
                skipNextForegroundCheck = false;
            }
            return;
        }

        showPendingAutomaticUpdate(activity);

        synchronized (LIFECYCLE_LOCK) {
            if (skipNextForegroundCheck) {
                skipNextForegroundCheck = false;
                foregroundCheckRequested = false;
                return;
            }
            if (!foregroundCheckRequested || automaticCheckInProgress) return;
            foregroundCheckRequested = false;
            automaticCheckInProgress = true;
        }

        Context appContext = activity.getApplicationContext();
        String checkedHost = getUpdateHost(appContext);
        EXECUTOR.execute(() -> {
            Result result = performCheck(appContext);
            if (!checkedHost.equals(getUpdateHost(appContext))) {
                result = null;
            }
            Result completedResult = result;
            MAIN_HANDLER.post(() -> {
                Activity target;
                synchronized (LIFECYCLE_LOCK) {
                    automaticCheckInProgress = false;
                    if (completedResult != null && completedResult.successful) {
                        if (completedResult.updateAvailable) {
                            notifyIfNewVersion(appContext, completedResult);
                            pendingAutomaticResult = completedResult;
                        } else {
                            AppUpdateNotifications.cancel(appContext);
                        }
                    }
                    target = currentResumedActivity.get();
                }
                if (target == null || target.isFinishing() || target.isDestroyed()) {
                    target = activity;
                }
                showPendingAutomaticUpdate(target);
            });
        });
    }

    /** Called by BaseActivity when a resumed window gains focus. */
    public static void showPendingAutomaticUpdate(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || !activity.hasWindowFocus()) {
            return;
        }
        if (!isAutomaticCheckEnabled(activity)) {
            synchronized (LIFECYCLE_LOCK) {
                pendingAutomaticResult = null;
            }
            return;
        }

        Result result;
        synchronized (LIFECYCLE_LOCK) {
            result = pendingAutomaticResult;
            if (result == null || !result.updateAvailable) return;
            pendingAutomaticResult = null;
        }

        String releaseNotes = result.releaseNotes == null ? "" : result.releaseNotes.trim();
        if (releaseNotes.isEmpty()) {
            releaseNotes = activity.getString(R.string.app_update_no_whats_new);
        }
        releaseNotes = releaseNotes.replaceAll("(?m)^#{1,6}\\s*", "")
                .replaceAll("(?m)^[-*]\\s*", "• ")
                .replace("**", "");

        View dialogView = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_app_update, null, false);
        TextView versionView = dialogView.findViewById(R.id.appUpdateDialogVersion);
        TextView notesView = dialogView.findViewById(R.id.appUpdateDialogNotes);
        Button updateButton = dialogView.findViewById(R.id.appUpdateDialogUpdateButton);
        Button laterButton = dialogView.findViewById(R.id.appUpdateDialogLaterButton);
        versionView.setText(activity.getString(R.string.app_update_dialog_version,
                result.latestVersionName));
        notesView.setText(releaseNotes);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(dialogView)
                .create();
        updateButton.setOnClickListener(view -> {
            dialog.dismiss();
            showDownloadOptions(activity, result.downloadUrl);
        });
        laterButton.setOnClickListener(view -> dialog.dismiss());
        dialog.show();
    }


    static synchronized void notifyIfNewVersion(Context context, Result result) {
        if (context == null || result == null || !result.successful
                || !result.updateAvailable || !isAutomaticCheckEnabled(context)
                || !AppUpdateNotifications.canPost(context)) {
            return;
        }
        if (getLastNotifiedVersionCode(context) >= result.latestVersionCode) {
            return;
        }
        if (AppUpdateNotifications.show(context, result.latestVersionName)) {
            setLastNotifiedVersionCode(context, result.latestVersionCode);
        }
    }

    public static void check(Context context, Callback callback) {
        Context appContext = context.getApplicationContext();
        String checkedHost = getUpdateHost(appContext);
        EXECUTOR.execute(() -> {
            Result checkedResult = performCheck(appContext);
            if (!checkedHost.equals(getUpdateHost(appContext))) {
                checkedResult = null;
            }
            if (checkedResult != null && checkedResult.successful) {
                if (checkedResult.updateAvailable) {
                    notifyIfNewVersion(appContext, checkedResult);
                } else {
                    AppUpdateNotifications.cancel(appContext);
                }
            }
            final Result callbackResult = checkedResult;
            if (callback != null) {
                MAIN_HANDLER.post(() -> callback.onComplete(callbackResult));
            }
        });
    }

    /** Shows an XML-based choice between the built-in browser and an external browser. */
    public static void showDownloadOptions(Activity activity, String downloadUrl) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()
                || !isAllowedDownloadUrl(downloadUrl)) {
            if (activity != null && !activity.isFinishing()) {
                Toast.makeText(activity, R.string.app_update_action_open_download_failed,
                        Toast.LENGTH_SHORT).show();
            }
            return;
        }

        View dialogView = LayoutInflater.from(activity)
                .inflate(R.layout.dialog_app_update_open_with, null, false);
        Button walletBrowserButton = dialogView.findViewById(R.id.appUpdateOpenInWalletBrowser);
        Button externalBrowserButton = dialogView.findViewById(R.id.appUpdateOpenInExternalBrowser);
        Button cancelButton = dialogView.findViewById(R.id.appUpdateOpenWithCancel);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(dialogView)
                .create();

        walletBrowserButton.setOnClickListener(view -> {
            dialog.dismiss();
            try {
                Intent browserIntent = new Intent(activity, BrowserActivity.class);
                browserIntent.putExtra(BrowserActivity.EXTRA_URL, downloadUrl);
                activity.startActivity(browserIntent);
            } catch (Exception ignored) {
                Toast.makeText(activity, R.string.app_update_action_open_download_failed,
                        Toast.LENGTH_SHORT).show();
            }
        });

        externalBrowserButton.setOnClickListener(view -> {
            dialog.dismiss();
            try {
                Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl));
                Intent chooser = Intent.createChooser(viewIntent,
                        activity.getString(R.string.app_update_open_with_external_title));
                synchronized (LIFECYCLE_LOCK) {
                    skipNextForegroundCheck = true;
                }
                activity.startActivity(chooser);
            } catch (Exception ignored) {
                synchronized (LIFECYCLE_LOCK) {
                    skipNextForegroundCheck = false;
                }
                Toast.makeText(activity, R.string.app_update_action_open_download_failed,
                        Toast.LENGTH_SHORT).show();
            }
        });
        cancelButton.setOnClickListener(view -> dialog.dismiss());
        dialog.show();
    }

    static Result performCheck(Context context) {
        long currentCode = getInstalledVersionCode(context);
        String updateHost = getUpdateHost(context);
        if (updateHost.isEmpty()) {
            return new Result(currentCode, null, "", false);
        }
        try {
            String manifestUrl = "https://" + updateHost + "/update/version.json?t="
                    + System.currentTimeMillis();
            JSONObject json = new JSONObject(downloadText(manifestUrl));
            long code = json.getLong("versionCode");
            String name = json.getString("versionName").trim();
            String date = json.optString("releaseDate", "").trim();
            String download = json.getString("downloadUrl").trim();
            JSONObject localizedNotes = json.getJSONObject("whatsNew");
            LocaleListCompat appLocales = AppCompatDelegate.getApplicationLocales();
            String language = appLocales != null && !appLocales.isEmpty()
                    && appLocales.get(0) != null
                    ? appLocales.get(0).getLanguage()
                    : context.getResources().getConfiguration().getLocales().get(0).getLanguage();
            String notes = localizedNotes.optString(language,
                    localizedNotes.optString("en", localizedNotes.optString("vi", ""))).trim();
            if (code <= 0 || name.isEmpty() || !isAllowedDownloadUrl(download)
                    || !isAllowedNotesUrl(notes, updateHost)) {
                throw new JSONException("version_manifest_invalid");
            }
            RemoteVersion remote = new RemoteVersion(code, name, date, download);
            String releaseNotes;
            try {
                releaseNotes = downloadText(notes + (notes.contains("?") ? "&" : "?")
                        + "t=" + System.currentTimeMillis());
            } catch (Exception ignored) {
                releaseNotes = "";
            }
            return new Result(currentCode, remote, releaseNotes, true);
        } catch (Exception ignored) {
            return new Result(currentCode, null, "", false);
        }
    }

    private static String downloadText(String address) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/json, text/plain, text/markdown, */*");
            connection.setRequestProperty("Cache-Control", "no-cache");
            int response = connection.getResponseCode();
            if (response < 200 || response >= 300) {
                throw new java.io.IOException("http_error_" + response);
            }
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(input, StandardCharsets.UTF_8))) {
                StringBuilder output = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (output.length() > 256 * 1024) {
                        throw new java.io.IOException("response_too_large");
                    }
                }
                return output.toString().trim();
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean isHttpsUrl(String value) {
        if (value == null || value.trim().isEmpty()) return false;
        Uri uri = Uri.parse(value.trim());
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
    }

    private static boolean isAllowedDownloadUrl(String value) {
        if (!isHttpsUrl(value)) return false;
        Uri uri = Uri.parse(value.trim());
        String path = uri.getPath();
        return "github.com".equalsIgnoreCase(uri.getHost())
                && path != null && path.matches("^/[^/]+/[^/]+/releases(?:/.*)?$");
    }

    private static boolean isAllowedNotesUrl(String value, String updateHost) {
        if (!isHttpsUrl(value)) return false;
        Uri uri = Uri.parse(value.trim());
        if (uri.getUserInfo() != null) return false;
        String remoteHost = uri.getHost() == null ? ""
                : uri.getHost().toLowerCase(java.util.Locale.ROOT);
        int remotePort = uri.getPort();
        String remoteOrigin = remoteHost
                + (remotePort > 0 && remotePort != 443 ? ":" + remotePort : "");
        // Release notes may be stored at any HTTPS path on the configured update host.
        return updateHost.equalsIgnoreCase(remoteOrigin);
    }

    private static long getInstalledVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.getLongVersionCode();
        } catch (PackageManager.NameNotFoundException ignored) {
            return 0L;
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
