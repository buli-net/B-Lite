package wallet.settings;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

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

/** Fetches B-Lite release metadata from the project's GitHub Pages endpoint. */
public final class AppUpdateChecker {
    public static final String VERSION_MANIFEST_URL =
            "https://buli-net.github.io/update/version.json";
    private static final String PREFS_NAME = "app_update_preferences";
    private static final String KEY_AUTOMATIC_CHECK = "automatic_check_enabled";
    private static volatile boolean automaticCheckStarted;
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private AppUpdateChecker() { }

    public interface Callback {
        void onComplete(Result result);
    }

    public static final class Result {
        public final String latestVersionName;
        public final String releaseDate;
        public final String downloadUrl;
        public final String releaseNotes;
        public final boolean updateAvailable;
        public final boolean successful;

        private Result(long currentCode, RemoteVersion remote, String notes, boolean ok) {
            latestVersionName = remote == null ? null : remote.versionName;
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

    public static boolean isAutomaticCheckEnabled(Context context) {
        return preferences(context).getBoolean(KEY_AUTOMATIC_CHECK, true);
    }

    public static void setAutomaticCheckEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(KEY_AUTOMATIC_CHECK, enabled).apply();
    }

    public static void checkAtStartup(Context context, Callback callback) {
        if (!isAutomaticCheckEnabled(context)) return;
        synchronized (AppUpdateChecker.class) {
            if (automaticCheckStarted) return;
            automaticCheckStarted = true;
        }
        check(context, callback);
    }

    public static void check(Context context, Callback callback) {
        Context appContext = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            Result result = performCheck(appContext);
            if (callback != null) {
                MAIN_HANDLER.post(() -> callback.onComplete(result));
            }
        });
    }

    public static boolean openDownloadPage(Context context, String downloadUrl) {
        if (!isAllowedDownloadUrl(downloadUrl)) return false;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl));
            context.startActivity(intent);
            return true;
        } catch (Exception ignored) {
            // The caller's screen remains usable if no browser can handle the URL.
            return false;
        }
    }

    private static Result performCheck(Context context) {
        long currentCode = getInstalledVersionCode(context);
        try {
            String manifestUrl = VERSION_MANIFEST_URL + "?t=" + System.currentTimeMillis();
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
                    || !isAllowedNotesUrl(notes)) {
                throw new JSONException("Invalid version manifest");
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
                throw new java.io.IOException("HTTP " + response);
            }
            try (InputStream input = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(input, StandardCharsets.UTF_8))) {
                StringBuilder output = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (output.length() > 256 * 1024) {
                        throw new java.io.IOException("Response too large");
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
                && path != null && path.startsWith("/buli-net/B-Lite/releases/");
    }

    private static boolean isAllowedNotesUrl(String value) {
        if (!isHttpsUrl(value)) return false;
        Uri uri = Uri.parse(value.trim());
        String path = uri.getPath();
        return "buli-net.github.io".equalsIgnoreCase(uri.getHost())
                && path != null && path.startsWith("/update/whatsnew/");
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
