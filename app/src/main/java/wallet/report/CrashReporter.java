package wallet.report;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;

import wallet.main.R;

/** Saves uncaught exception details locally for optional, user-initiated reporting. */
public final class CrashReporter {
    private static final String PREFS = "issue_report_settings";
    private static final String KEY_PROMPT_SHOWN = "crash_prompt_shown";
    private static final String CRASH_FILE = "crash-report.txt";

    private static volatile File crashFile;

    private CrashReporter() {
    }

    public static void initialize(Context context) {
        Context app = context.getApplicationContext();
        crashFile = new File(app.getFilesDir(), CRASH_FILE);
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous instanceof WalletExceptionHandler) {
            return;
        }
        Thread.setDefaultUncaughtExceptionHandler(new WalletExceptionHandler(app, previous));
    }

    public static boolean hasPendingCrash(Context context) {
        File file = resolveFile(context);
        return file.isFile() && file.length() > 0;
    }

    public static boolean shouldPrompt(Context context) {
        boolean pendingIncident = hasPendingCrash(context)
                || DiagnosticLogger.hasPendingIncident(context);
        return pendingIncident && !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PROMPT_SHOWN, false);
    }

    public static void markIncidentDetected(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_PROMPT_SHOWN, false).apply();
    }

    public static void markPromptShown(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_PROMPT_SHOWN, true).apply();
    }

    public static String readPendingCrash(Context context) throws IOException {
        File file = resolveFile(context);
        if (!file.isFile() || file.length() <= 0) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (result.length() > 250_000) {
                    result.append("\n").append(context.getString(R.string.report_crash_truncated));
                    break;
                }
                result.append(line).append('\n');
            }
        }
        return result.toString();
    }

    public static void clearPendingCrash(Context context) {
        resolveFile(context).delete();
        DiagnosticLogger.clearPendingIncident(context);
        markPromptShown(context);
    }

    private static File resolveFile(Context context) {
        File file = crashFile;
        if (file == null) {
            file = new File(context.getApplicationContext().getFilesDir(), CRASH_FILE);
            crashFile = file;
        }
        return file;
    }

    private static final class WalletExceptionHandler implements Thread.UncaughtExceptionHandler {
        private final Context appContext;
        private final Thread.UncaughtExceptionHandler previous;

        private WalletExceptionHandler(Context context, Thread.UncaughtExceptionHandler previous) {
            this.appContext = context;
            this.previous = previous;
        }

        @Override
        public void uncaughtException(Thread thread, Throwable throwable) {
            try {
                DiagnosticLogger.recordFatalCrash(thread, throwable);
            } catch (Throwable ignored) {
                // Continue to the regular crash report and platform handler.
            }
            try {
                saveCrash(thread, throwable);
            } catch (Throwable ignored) {
                // Always delegate to the platform handler, even if saving fails.
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        }

        private void saveCrash(Thread thread, Throwable throwable) {
            File file = resolveFile(appContext);
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return;
            }
            try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(
                    new FileOutputStream(file, false), StandardCharsets.UTF_8))) {
                writer.println(appContext.getString(R.string.report_crash_time_label,
                        DateFormat.getDateTimeInstance().format(new Date())));
                String threadName = thread == null
                        ? appContext.getString(R.string.report_crash_unknown_thread)
                        : thread.getName();
                writer.println(appContext.getString(R.string.report_crash_thread_label, threadName));
                writer.println();
                if (throwable != null) {
                    // printStackTrace includes the complete cause chain.
                    throwable.printStackTrace(writer);
                } else {
                    writer.println(appContext.getString(R.string.report_crash_unknown_exception));
                }
            } catch (IOException ignored) {
                // Crash handling must not throw another exception.
            }
            try {
                appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putBoolean(KEY_PROMPT_SHOWN, false).apply();
            } catch (RuntimeException ignored) {
                // Do not interrupt the platform's original crash handler.
            }
        }
    }
}
