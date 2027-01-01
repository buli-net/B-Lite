package wallet.sync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.IBinder;
import android.os.Handler;
import android.os.HandlerThread;
import android.net.TrafficStats;
import android.os.Process;
import android.os.SystemClock;
import android.os.PowerManager;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.graphics.Typeface;
import android.provider.Settings;
import android.net.Uri;
import androidx.core.app.NotificationCompat;

import org.bitcoinj.base.BitcoinNetwork;
import org.bitcoinj.base.Coin;
import org.bitcoinj.base.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.script.Script;
import org.bitcoinj.wallet.Wallet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import wallet.util.MoneyFormatter;
import wallet.network.NetworkConfig;
import wallet.core.WalletSelection;
import wallet.main.MainActivity;
import wallet.main.MainActivityContract;
import wallet.main.MainActivityPresenter;
import wallet.main.R;
import wallet.report.DiagnosticLogger;
import wallet.storage.ImportedWalletStore;
import wallet.watchonly.AccountXpubStore;

/**
 * Keeps the bitcoinj WalletAppKit alive independently of the Activity.
 * The Activity is only a UI client;
 this foreground service owns the sync lifecycle.
 */
public class BitcoinSyncService extends Service {

    private static final String CHANNEL_ID = "bitcoin_sync";
    private static final String TRANSACTION_CHANNEL_ID = "bitcoin_transactions";
    private static final int NOTIFICATION_ID = 1001;
    private static final String PREFS_NOTIFICATIONS = "transaction_notifications";
    private static final String KEY_RECEIVED_PREFIX = "received_";
    private static final String KEY_SENT_PREFIX = "sent_";
    private static final String PREFS_SYNC_NOTIFICATION_STATE = "sync_notification_state";
    private static final String KEY_SYNC_STOPPED = "sync_stopped";
    private static final String KEY_SYNC_STOP_REASON = "sync_stop_reason";
    private static final int SYNC_STOP_REASON_ANDROID_TIMEOUT = 1;
    public static final String ACTION_CONTINUE_SYNC = "wallet.sync.action.CONTINUE_SYNC";

    // A dataSync foreground-service start can be rejected after Android has
    // exhausted the app's rolling background time quota. Treat that as a paused
    // sync state instead of allowing the exception from onCreate() to crash the app.
    private boolean foregroundStartRejected;

    // Shared notification snapshot. The service updates these values from the same
    // one-second TrafficStats sample used by the sync chart.
    private static volatile float notificationRxRateKbPerSecond = Float.NaN;
    private static volatile float notificationTxRateKbPerSecond = Float.NaN;
    private static volatile long notificationSessionStartedAtElapsedRealtime;

    // Keep the service CPU-awake while the wallet engine is running. This is
    // important for long blockchain syncs when the device screen is off. The
    // app also requests the Android battery-optimization exemption from the
    // Sync screen; the wake lock prevents the foreground service thread from
    // being put to sleep between peer/network recovery checks.
    private PowerManager.WakeLock syncWakeLock;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private volatile boolean networkAvailable;
    private volatile Network activeNetwork;
    private volatile boolean serviceDestroyed;
    private volatile MainActivityPresenter walletPresenter;

    // Chart collection belongs to the long-lived sync service, not SyncActivity.
    // It therefore continues while the user views another screen or the app is backgrounded.
    private HandlerThread chartThread;
    private Handler chartHandler;
    private SyncChartHistoryStore chartHistoryStore;
    private BitcoinNetwork chartHistoryNetwork;
    private long previousChartRxBytes = -1L;
    private long previousChartTxBytes = -1L;
    private long previousChartTrafficAt;
    private long lastDiagnosticSyncSampleAt;
    private static final long CHART_SAMPLE_INTERVAL_MILLIS = 1000L;
    private final Runnable chartSampler = new Runnable() {
        @Override public void run() {
            sampleSyncChartHistory();
            Handler handler = chartHandler;
            if (handler != null) {
                handler.postDelayed(this, CHART_SAMPLE_INTERVAL_MILLIS);
            }
        }
    };

    public static void start(Context context) {
        Context app = context.getApplicationContext();
        Intent intent = new Intent(app, BitcoinSyncService.class);
        try {
            app.startForegroundService(intent);
        } catch (RuntimeException error) {
            if (!isDataSyncTimeLimitExhausted(error)) {
                throw error;
            }
            handleDataSyncTimeLimitExhausted(app, "startForegroundService", error);
        }
    }

    private static boolean isDataSyncTimeLimitExhausted(RuntimeException error) {
        return error != null
                && "android.app.ForegroundServiceStartNotAllowedException"
                        .equals(error.getClass().getName())
                && error.getMessage() != null
                && error.getMessage().contains(
                        "Time limit already exhausted for foreground service type dataSync");
    }

    private static void handleDataSyncTimeLimitExhausted(
            Context context, String stage, RuntimeException error) {
        saveSyncStoppedState(context, SYNC_STOP_REASON_ANDROID_TIMEOUT);
        DiagnosticLogger.logSync("foreground_start_rejected", "stage=" + stage
                + ", exception=" + error.getClass().getSimpleName());
        createNotificationChannels(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            try {
                manager.notify(NOTIFICATION_ID,
                        buildSyncNotification(context, 0, 0, 0, false));
            } catch (RuntimeException notificationError) {
                DiagnosticLogger.recordNonFatal(
                        "sync_service", "publish_quota_paused_notification", notificationError);
            }
        }
    }

    private boolean startForegroundSafely(String stage) {
        try {
            startForeground(NOTIFICATION_ID,
                    buildSyncNotification(this, 0, 0, 0, true));
            return true;
        } catch (RuntimeException error) {
            if (!isDataSyncTimeLimitExhausted(error)) {
                throw error;
            }
            foregroundStartRejected = true;
            handleDataSyncTimeLimitExhausted(this, stage, error);
            return false;
        }
    }

    /** Returns whether Android Doze is allowed to restrict this app. */
    public static boolean isBatteryOptimizationIgnored(Context context) {
        if (context == null) {
            return true;
        }
        PowerManager powerManager =
                (PowerManager) context.getApplicationContext().getSystemService(Context.POWER_SERVICE);
        return powerManager == null
                || powerManager.isIgnoringBatteryOptimizations(context.getPackageName());
    }

    /**
     * Opens the standard Android settings page for this app.
     *
     * This deliberately uses only public Android APIs and contains no OEM-specific
     * package names, activities, or manufacturer checks. Every supported Android
     * device therefore follows the same code path. The OEM may expose its own
     * battery/background controls from this app-specific settings page.
     */
    /**
     * Requests the standard Android battery-optimization exemption for this app.
     * This uses only the public Android API and works on all Android devices
     * that support Doze/battery optimization.
     */
    public static boolean requestBatteryOptimizationExemption(Context context) {
        if (context == null || isBatteryOptimizationIgnored(context)) {
            return false;
        }

        Context app = context.getApplicationContext();
        try {
            // Let the user select this app in the system list; the direct exemption prompt
            // requires REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and is restricted by Play policy.
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(intent);
            return true;
        } catch (Exception ignored) {
            return openBatteryOptimizationSettings(app);
        }
    }

    public static boolean openBatteryOptimizationSettings(Context context) {
        if (context == null) {
            return false;
        }

        Context app = context.getApplicationContext();

        // Universal: open this application's own App info page.
        // This never opens a list of all installed applications and does not
        // depend on the manufacturer, brand, ROM, or a private OEM activity.
        try {
            Intent appInfo = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            appInfo.setData(Uri.parse("package:" + app.getPackageName()));
            appInfo.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(appInfo);
            return true;
        } catch (Exception ignored) {
        }

        // Last-resort public Android screen.
        try {
            Intent battery = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            battery.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(battery);
            return true;
        } catch (Exception ignored) {
        }
        return false;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        DiagnosticLogger.logSync("service_created", "processId=" + Process.myPid());
        DiagnosticLogger.logMemorySnapshot("sync_service_created");
        notificationSessionStartedAtElapsedRealtime = SystemClock.elapsedRealtime();
        notificationRxRateKbPerSecond = Float.NaN;
        notificationTxRateKbPerSecond = Float.NaN;
        createNotificationChannels(this);
        if (!startForegroundSafely("onCreate")) {
            return;
        }
        chartThread = new HandlerThread("sync-chart-history");
        chartThread.start();
        chartHandler = new Handler(chartThread.getLooper());
        acquireSyncWakeLock();
        registerNetworkCallback();
        ensureWalletPresenter();
        startChartSampling();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        DiagnosticLogger.logSync("service_start_requested", "startId=" + startId
                + ", flags=" + flags + ", action="
                + (intent == null ? "none" : String.valueOf(intent.getAction())));
        DiagnosticLogger.logMemorySnapshot("sync_service_start_requested");
        if (foregroundStartRejected) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        // A new service start means the user or the app has resumed synchronization.
        // Clear the persisted stopped state before publishing the active notification.
        clearSyncStoppedState(this);
        // Keep the service foreground whenever Android recreates it. The service
        // owns WalletAppKit; Activities are only UI clients.
        if (!startForegroundSafely("onStartCommand")) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        acquireSyncWakeLock();
        registerNetworkCallback();
        ensureWalletPresenter();
        startChartSampling();
        return START_STICKY;
    }

    /**
     * Keeps network recovery separate from the wallet lifecycle. Losing the
     * network must never stop WalletAppKit;
     when Android reports a usable
     * network again, the presenter gets one recovery signal and decides whether
     * a peer reconnect/restart is actually necessary.
     */
    private void registerNetworkCallback() {
        if (networkCallback != null) {
            return;
        }

        ConnectivityManager manager =
                (ConnectivityManager) getApplicationContext()
                        .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) {
            return;
        }

        connectivityManager = manager;
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                boolean wasUnavailable = !networkAvailable;
                activeNetwork = network;
                networkAvailable = true;
                if (wasUnavailable) {
                    DiagnosticLogger.logSync("network_available", "state=available");
                    MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
                    if (presenter != null) {
                        presenter.onNetworkAvailable();
                    }
                }
            }

            @Override
            public void onLost(Network network) {
                // Do not stop WalletAppKit. bitcoinj can keep its local wallet
                // state alive and will reconnect when a network is available.
                if (network.equals(activeNetwork)) {
                    activeNetwork = null;
                    networkAvailable = false;
                    DiagnosticLogger.logSync("network_lost", "state=unavailable");
                }
            }
        };

        try {
            manager.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception error) {
            DiagnosticLogger.recordNonFatal("sync_service", "register_network_callback", error);
            networkCallback = null;
            connectivityManager = null;
        }
    }

    private void unregisterNetworkCallback() {
        ConnectivityManager manager = connectivityManager;
        ConnectivityManager.NetworkCallback callback = networkCallback;
        networkCallback = null;
        connectivityManager = null;
        networkAvailable = false;
        activeNetwork = null;
        if (manager != null && callback != null) {
            try {
                manager.unregisterNetworkCallback(callback);
            } catch (Exception ignored) {
            }
        }
    }

    private void acquireSyncWakeLock() {
        if (syncWakeLock != null && syncWakeLock.isHeld()) {
            return;
        }
        PowerManager powerManager =
                (PowerManager) getApplicationContext().getSystemService(Context.POWER_SERVICE);
        if (powerManager == null) {
            return;
        }
        try {
            syncWakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    getPackageName() + ":bitcoin-sync");
            syncWakeLock.setReferenceCounted(false);
            syncWakeLock.acquire(24L * 60L * 60L * 1000L);
        } catch (Exception error) {
            DiagnosticLogger.recordNonFatal("sync_service", "acquire_wake_lock", error);
            syncWakeLock = null;
        }
    }

    private void releaseSyncWakeLock() {
        PowerManager.WakeLock wakeLock = syncWakeLock;
        syncWakeLock = null;
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void startChartSampling() {
        Handler handler = chartHandler;
        if (handler == null) {
            return;
        }
        handler.removeCallbacks(chartSampler);
        handler.post(chartSampler);
    }

    private void ensureChartHistoryStore(BitcoinNetwork network) {
        BitcoinNetwork selected = network == null ? NetworkConfig.get(this) : network;
        if (chartHistoryStore != null && chartHistoryNetwork == selected) return;

        boolean changedNetwork = chartHistoryNetwork != null && chartHistoryNetwork != selected;
        SyncChartHistoryStore replacement = new SyncChartHistoryStore(
                getApplicationContext(), selected);
        if (chartHistoryStore != null) chartHistoryStore.close();
        chartHistoryStore = replacement;
        chartHistoryNetwork = selected;

        // Do not calculate a traffic-rate sample across a Mainnet/Signet switch.
        previousChartRxBytes = -1L;
        previousChartTxBytes = -1L;
        previousChartTrafficAt = 0L;
        if (changedNetwork) {
            notificationRxRateKbPerSecond = Float.NaN;
            notificationTxRateKbPerSecond = Float.NaN;
            notificationSessionStartedAtElapsedRealtime = SystemClock.elapsedRealtime();
        }
    }

    private void sampleSyncChartHistory() {
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active == null) return;
        ensureChartHistoryStore(active.getActiveNetwork());
        if (chartHistoryStore == null) return;

        long now = System.currentTimeMillis();
        long rxBytes = TrafficStats.getUidRxBytes(Process.myUid());
        long txBytes = TrafficStats.getUidTxBytes(Process.myUid());
        float rxRate = Float.NaN;
        float txRate = Float.NaN;
        if (rxBytes >= 0L && txBytes >= 0L && previousChartRxBytes >= 0L
                && previousChartTxBytes >= 0L && previousChartTrafficAt > 0L
                && now > previousChartTrafficAt) {
            float seconds = (now - previousChartTrafficAt) / 1000f;
            rxRate = Math.max(0L, rxBytes - previousChartRxBytes) / 1024f / seconds;
            txRate = Math.max(0L, txBytes - previousChartTxBytes) / 1024f / seconds;
        }
        previousChartRxBytes = rxBytes;
        previousChartTxBytes = txBytes;
        previousChartTrafficAt = now;

        int current = active.getCurrentBlock();
        int target = active.getNetworkBlock();
        long bestTime = active.getBestChainTimeSeconds();
        float blockAge = bestTime <= 0L ? Float.NaN
                : Math.max(0L, now / 1000L - bestTime);
        long ping = active.getAveragePeerPingMs();
        long diagnosticNow = SystemClock.elapsedRealtime();
        if (diagnosticNow - lastDiagnosticSyncSampleAt >= 5L * 60L * 1000L) {
            lastDiagnosticSyncSampleAt = diagnosticNow;
            DiagnosticLogger.logSyncSnapshot(String.valueOf(active.getActiveNetwork()),
                    active.isSyncing(), active.getSyncPercent(), active.getBestChainHeight(),
                    target, active.getConnectedPeerCount(), active.getPendingPeerCount(),
                    ping, networkAvailable);
        }
        long totalRefresh = active.getLastRefreshTotalMs();
        long processingRefresh = active.getLastRefreshProcessingMs();
        SyncChartHistoryStore.Sample sample = new SyncChartHistoryStore.Sample(
                now, active.getBestChainHeight(), target, active.getSyncPercent(), blockAge,
                (float) active.getSyncBlocksPerSecond(), active.getConnectedPeerCount(),
                active.getPendingPeerCount(), ping < 0L ? Float.NaN : ping,
                Math.max(0, target - current), rxRate, txRate,
                totalRefresh < 0L ? Float.NaN : totalRefresh,
                processingRefresh < 0L ? Float.NaN : processingRefresh);
        notificationRxRateKbPerSecond = rxRate;
        notificationTxRateKbPerSecond = txRate;
        try {
            chartHistoryStore.save(sample);
        } catch (Exception error) {
            DiagnosticLogger.recordNonFatal("sync_service", "save_chart_history", error);
            // Chart history is auxiliary; a storage error must never interrupt wallet sync.
        }

        // Keep the expanded foreground notification current even when the chain
        // height or displayed percentage has not changed.
        updateSyncNotification(getApplicationContext(), active.getSyncPercent(),
                current, target, active.isSyncing());
    }

    private void ensureWalletPresenter() {
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active != null) {
            walletPresenter = active;
            active.subscribe();
            logCurrentSyncState(active, "presenter_reused");
            return;
        }

        if (MainActivityPresenter.isPresenterShutdownInProgress()) {
            MainActivityPresenter.afterPresenterShutdown(this::createWalletPresenterIfNeeded);
            return;
        }
        createWalletPresenterIfNeeded();
    }

    private void createWalletPresenterIfNeeded() {
        if (serviceDestroyed) {
            return;
        }
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active == null) {
            try {
                active = new MainActivityPresenter(
                        new ServiceView(getApplicationContext()));
            } catch (IllegalStateException lifecycleRace) {
                DiagnosticLogger.logApp("presenter_initialization_race",
                        "component=sync_service, action=reuse_active_presenter");
                // An Activity or another service callback may have won the
                // lifecycle lock. Reuse that owner instead of opening another kit.
                active = MainActivityPresenter.getActivePresenter();
            }
        }
        if (active != null) {
            walletPresenter = active;
            active.subscribe();
            logCurrentSyncState(active, "presenter_ready");
        }
    }

    private void logCurrentSyncState(MainActivityPresenter active, String event) {
        if (active == null) {
            return;
        }
        DiagnosticLogger.logSync(event, "network=" + active.getActiveNetwork()
                + ", syncing=" + active.isSyncing()
                + ", progressPercent=" + active.getSyncPercent()
                + ", currentBlock=" + active.getBestChainHeight()
                + ", targetBlock=" + active.getNetworkBlock()
                + ", connectedPeers=" + active.getConnectedPeerCount()
                + ", pendingPeers=" + active.getPendingPeerCount()
                + ", networkAvailable=" + networkAvailable);
    }

    public static void updateSyncNotification(
            Context context,
            int percent,
            int currentBlock,
            int targetBlock,
            boolean syncing) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        manager.notify(
                NOTIFICATION_ID,
                buildSyncNotification(app, percent, currentBlock, targetBlock, syncing));
    }

    private static final class NotificationWalletScope {
        final String name;
        final Set<Script> scripts = new LinkedHashSet<>();
        final List<String> outputLines = new ArrayList<>();
        Coin received = Coin.ZERO;
        Coin spent = Coin.ZERO;

        NotificationWalletScope(String name) {
            this.name = name;
        }
    }

    private static final class WalletTransactionActivity {
        final List<NotificationWalletScope> scopes = new ArrayList<>();
        final Map<Script, NotificationWalletScope> scopesByScript = new HashMap<>();
        final Set<Script> importedScripts = new java.util.HashSet<>();
        final Set<Script> requestScripts = new java.util.HashSet<>();
        final Set<Script> watchedScripts = new java.util.HashSet<>();
        NotificationWalletScope mainScope;
        final List<NotificationWalletScope> receivingScopes = new ArrayList<>();
        final List<NotificationWalletScope> sendingScopes = new ArrayList<>();
        final Set<String> sourceAddresses = new LinkedHashSet<>();
        Coin totalReceived = Coin.ZERO;
        Coin totalSent = Coin.ZERO;
        Coin senderChange = Coin.ZERO;
        Coin receivedOutputs = Coin.ZERO;
        int receivedOutputCount;
        Coin allOutputs = Coin.ZERO;
    }

    /**
     * Builds every independently selectable wallet scope represented by the live
     * bitcoinj wallet. Main HD keys, each imported WIF, each imported account-xpub,
     * and each unlinked watched address remain separate scopes.
     */
    private static WalletTransactionActivity analyzeWalletTransaction(
            Context context, Wallet wallet, Transaction transaction) {
        WalletTransactionActivity activity = new WalletTransactionActivity();
        if (context == null || wallet == null || transaction == null) return activity;

        Context app = context.getApplicationContext();
        activity.mainScope = new NotificationWalletScope(
                app.getString(R.string.notification_wallet_main));
        activity.scopes.add(activity.mainScope);

        activity.importedScripts.addAll(WalletSelection.getImportedScripts(app, wallet));
        activity.requestScripts.addAll(WalletSelection.getRequestNestedScripts(app, wallet));
        activity.watchedScripts.addAll(wallet.getWatchedScripts());
        Set<Script> importedScripts = activity.importedScripts;
        Set<Script> requestScripts = activity.requestScripts;
        Set<Script> watchedScripts = activity.watchedScripts;

        List<String> importedAddresses = WalletSelection.getImportedAddresses(app, wallet);
        for (int i = 0; i < importedAddresses.size(); i++) {
            String address = importedAddresses.get(i);
            Script script = WalletSelection.findImportedScriptForAddress(wallet, address);
            if (script == null) continue;
            NotificationWalletScope scope = new NotificationWalletScope(
                    ImportedWalletStore.getName(app, address, i + 1));
            addNotificationScope(activity, scope, script);
        }

        Set<Script> accountScripts = new java.util.HashSet<>();
        try {
            Map<Script, String> accountLabels =
                    AccountXpubStore.accountLabelsByScript(app, wallet);
            Map<String, NotificationWalletScope> accountScopes = new LinkedHashMap<>();
            for (Map.Entry<Script, String> entry : accountLabels.entrySet()) {
                Script script = entry.getKey();
                if (script == null || !watchedScripts.contains(script)
                        || importedScripts.contains(script) || requestScripts.contains(script)) {
                    continue;
                }
                String ownership = entry.getValue();
                if (ownership == null || ownership.trim().isEmpty()) continue;
                int pathStart = ownership.lastIndexOf(" · m/");
                String accountName = pathStart > 0
                        ? ownership.substring(0, pathStart) : ownership;
                NotificationWalletScope scope = accountScopes.computeIfAbsent(
                        accountName, NotificationWalletScope::new);
                scope.scripts.add(script);
                accountScripts.add(script);
            }
            for (NotificationWalletScope scope : accountScopes.values()) {
                activity.scopes.add(scope);
                for (Script script : scope.scripts) {
                    activity.scopesByScript.putIfAbsent(script, scope);
                }
            }
        } catch (Exception ignored) {
            // A damaged xpub record must not hide the main, WIF, or standalone watch scopes.
        }

        for (Script script : watchedScripts) {
            if (script == null || importedScripts.contains(script)
                    || requestScripts.contains(script) || accountScripts.contains(script)
                    || activity.scopesByScript.containsKey(script)) {
                continue;
            }
            String address;
            try {
                address = script.getToAddress(wallet.getParams()).toString();
            } catch (Exception ignored) {
                address = script.toString();
            }
            String shortAddress = address.length() > 18
                    ? app.getString(R.string.notification_wallet_short_address,
                            address.substring(0, 9), address.substring(address.length() - 7))
                    : address;
            NotificationWalletScope scope = new NotificationWalletScope(
                    app.getString(R.string.notification_wallet_watch_address, shortAddress));
            addNotificationScope(activity, scope, script);
        }

        Map<Sha256Hash, Transaction> walletTransactions = indexWalletTransactions(wallet);
        for (TransactionOutput output : transaction.getOutputs()) {
            activity.allOutputs = activity.allOutputs.add(output.getValue());
            NotificationWalletScope scope = notificationScopeForOutput(
                    app, wallet, output, activity);
            if (scope == null) continue;
            scope.received = scope.received.add(output.getValue());
            scope.outputLines.add(addressOfOutput(app, wallet, output) + " ("
                    + scriptType(app, output) + "): "
                    + MoneyFormatter.format(app, output.getValue()));
        }

        for (TransactionInput input : transaction.getInputs()) {
            TransactionOutput previous = findConnectedOutput(walletTransactions, input);
            if (previous == null) continue;
            NotificationWalletScope scope = notificationScopeForOutput(
                    app, wallet, previous, activity);
            if (scope != null) {
                scope.spent = scope.spent.add(previous.getValue());
            }
            String source = addressOfInput(app, wallet, input, previous);
            if (source != null && !source.isEmpty()
                    && !source.equals(app.getString(R.string.transaction_unknown_address))) {
                activity.sourceAddresses.add(source);
            }
        }

        for (NotificationWalletScope scope : activity.scopes) {
            Coin net = scope.received.subtract(scope.spent);
            if (net.isPositive()) {
                activity.receivingScopes.add(scope);
                activity.totalReceived = activity.totalReceived.add(net);
                activity.receivedOutputs = activity.receivedOutputs.add(scope.received);
                activity.receivedOutputCount += scope.outputLines.size();
            } else if (net.isNegative()) {
                activity.sendingScopes.add(scope);
                Coin spentNet = Coin.ZERO.subtract(net);
                activity.totalSent = activity.totalSent.add(spentNet);
                activity.senderChange = activity.senderChange.add(scope.received);
            }
        }
        return activity;
    }

    private static void addNotificationScope(
            WalletTransactionActivity activity, NotificationWalletScope scope, Script script) {
        if (activity == null || scope == null || script == null
                || activity.scopesByScript.containsKey(script)) return;
        scope.scripts.add(script);
        activity.scopes.add(scope);
        activity.scopesByScript.put(script, scope);
    }

    private static NotificationWalletScope notificationScopeForOutput(
            Context context, Wallet wallet, TransactionOutput output,
            WalletTransactionActivity activity) {
        if (context == null || wallet == null || output == null || activity == null) return null;
        Script script = output.getScriptPubKey();
        if (isMainWalletOutput(wallet, output, activity)) return activity.mainScope;
        return activity.scopesByScript.get(script);
    }

    /** Mirrors TransactionMapper.belongsToMainWalletScope() without rebuilding sets per output. */
    private static boolean isMainWalletOutput(
            Wallet wallet, TransactionOutput output, WalletTransactionActivity activity) {
        if (wallet == null || output == null || activity == null) return false;
        Script script = output.getScriptPubKey();
        if (activity.importedScripts.contains(script)) return false;
        if (activity.requestScripts.contains(script)) return true;
        if (org.bitcoinj.script.ScriptPattern.isP2SH(script)) return false;
        return output.isMine(wallet) && !activity.watchedScripts.contains(script);
    }

    private static String walletScopeNames(
            Context context, List<NotificationWalletScope> scopes) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        if (scopes != null) {
            for (NotificationWalletScope scope : scopes) {
                if (scope != null && scope.name != null && !scope.name.trim().isEmpty()) {
                    names.add(scope.name.trim());
                }
            }
        }
        if (names.isEmpty()) return context.getString(R.string.notification_wallet_unknown);
        return android.text.TextUtils.join(
                context.getString(R.string.notification_wallet_names_separator), names);
    }

    /** Calculates net received value across every wallet scope, not just the selected UI wallet. */
    public static Coin calculateReceivedAmount(
            Context context, Wallet wallet, Transaction transaction) {
        if (context == null || wallet == null || transaction == null) return Coin.ZERO;
        return analyzeWalletTransaction(context, wallet, transaction).totalReceived;
    }

    public static void notifyReceived(
            Context context, Coin amount, Transaction transaction, Wallet wallet) {
        notifyReceived(context, transaction, wallet);
    }

    public static Coin notifyReceived(Context context, Transaction transaction, Wallet wallet) {
        if (context == null || wallet == null || transaction == null) return Coin.ZERO;
        WalletTransactionActivity activity = analyzeWalletTransaction(context, wallet, transaction);
        if (!activity.totalReceived.isPositive()) return Coin.ZERO;
        postReceivedTransactionNotification(context, activity, transaction, wallet);
        return activity.totalReceived;
    }

    /** A single expanded notification with the exact receiving wallet scopes and transaction data. */
    private static void postReceivedTransactionNotification(
            Context context, WalletTransactionActivity activity,
            Transaction transaction, Wallet targetWallet) {
        if (context == null || targetWallet == null || transaction == null
                || activity == null || !activity.totalReceived.isPositive()) return;

        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        String title = appText(app, R.string.notification_bitcoin_received);
        String hash = transaction.getTxId().toString();
        if (!hash.isEmpty() && !markTransactionNotificationSeen(app, title, hash)) return;
        Coin receivedAmount = activity.totalReceived;
        String receivingWalletNames = walletScopeNames(app, activity.receivingScopes);
        String receivedTotalLine = appText(app, R.string.notification_received_total,
                MoneyFormatter.format(app, receivedAmount));
        String compactLine = appText(app, R.string.notification_received_compact,
                receivingWalletNames, receivedTotalLine);
        Map<Sha256Hash, Transaction> walletTransactions = indexWalletTransactions(targetWallet);
        int inputCount = transaction.getInputs().size();
        int knownInputCount = 0;
        Coin knownInputTotal = Coin.ZERO;
        for (TransactionInput input : transaction.getInputs()) {
            TransactionOutput previous = findConnectedOutput(walletTransactions, input);
            Coin inputValue = previous != null ? previous.getValue() : input.getValue();
            if (inputValue != null && !inputValue.isZero()) {
                knownInputCount++;
                knownInputTotal = knownInputTotal.add(inputValue);
            }
        }

        Coin allOutputTotal = Coin.ZERO;
        for (TransactionOutput output : transaction.getOutputs()) {
            allOutputTotal = allOutputTotal.add(output.getValue());
        }

        Coin fee = null;
        if (inputCount > 0 && knownInputCount == inputCount) {
            Coin calculatedFee = knownInputTotal.subtract(allOutputTotal);
            if (!calculatedFee.isNegative()) fee = calculatedFee;
        }
        if (fee == null) {
            try {
                Coin transactionFee = transaction.getFee();
                // A zero result is not proof that the fee is known when one or more
                // prevouts are unavailable. Only use a positive fallback; a verified
                // zero fee is already handled by the complete-input calculation above.
                if (transactionFee != null && transactionFee.isPositive()) fee = transactionFee;
            } catch (Exception ignored) { }
        }

        List<String> ownedOutputLines = new ArrayList<>();
        for (NotificationWalletScope scope : activity.receivingScopes) {
            ownedOutputLines.addAll(scope.outputLines);
        }

        SpannableStringBuilder details = new SpannableStringBuilder();
        appendPriorityLine(details, receivedTotalLine, true);
        appendPriorityLine(details, appText(app, R.string.notification_received_wallets,
                receivingWalletNames), false);
        if (inputCount > 0 && knownInputCount == inputCount) {
            appendPriorityLine(details, appText(app, R.string.notification_received_input_total,
                    MoneyFormatter.format(app, knownInputTotal),
                    app.getResources().getQuantityString(
                            R.plurals.ui_quantity_inputs, inputCount, inputCount)), false);
        } else if (knownInputCount > 0) {
            appendPriorityLine(details, appText(app, R.string.notification_received_input_partial,
                    MoneyFormatter.format(app, knownInputTotal), knownInputCount,
                    app.getResources().getQuantityString(
                            R.plurals.ui_quantity_inputs, inputCount, inputCount)), false);
        } else if (inputCount > 0) {
            appendPriorityLine(details, appText(app, R.string.notification_received_input_unknown,
                    app.getResources().getQuantityString(
                            R.plurals.ui_quantity_inputs, inputCount, inputCount)), false);
        }
        appendPriorityLine(details, fee == null
                ? appText(app, R.string.notification_received_fee_unknown)
                : appText(app, R.string.notification_received_fee, MoneyFormatter.format(app, fee)), false);
        appendPriorityLine(details, appText(app, R.string.notification_received_outputs_total,
                MoneyFormatter.format(app, activity.receivedOutputs),
                app.getResources().getQuantityString(R.plurals.ui_quantity_outputs,
                        activity.receivedOutputCount, activity.receivedOutputCount)), false);
        if (!activity.sourceAddresses.isEmpty()) {
            appendPriorityLine(details, appText(app, R.string.notification_received_sources,
                    app.getResources().getQuantityString(R.plurals.ui_quantity_addresses,
                            activity.sourceAddresses.size(), activity.sourceAddresses.size()),
                    app.getResources().getQuantityString(
                            R.plurals.ui_quantity_inputs, inputCount, inputCount)), false);
            for (String source : activity.sourceAddresses) {
                appendPriorityLine(details, source, false);
            }
        }
        for (String outputLine : ownedOutputLines) appendPriorityLine(details, outputLine, false);
        details.append("\n").append(appText(app, R.string.notification_transaction_id, hash));

        Notification notification = new NotificationCompat.Builder(app, TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(title)
                .setContentText(compactLine)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(details))
                .setContentIntent(mainActivityPendingIntent(app))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setDefaults(NotificationCompat.DEFAULT_SOUND)
                .build();
        int notificationId = ((title + ":" + hash).hashCode() & 0x7fffffff);
        if (notificationId == 0) notificationId = 1;
        manager.notify(notificationId, notification);
    }

    private static TransactionOutput findConnectedOutput(
            Map<Sha256Hash, Transaction> walletTransactions, TransactionInput input) {
        if (input == null) return null;
        try {
            TransactionOutput connected = input.getConnectedOutput();
            if (connected != null) return connected;
        } catch (Exception ignored) { }
        try {
            org.bitcoinj.core.TransactionOutPoint outpoint = input.getOutpoint();
            if (outpoint == null || outpoint.hash() == null) return null;
            Transaction parent = walletTransactions.get(outpoint.hash());
            long index = outpoint.index();
            if (parent == null || index < 0 || index >= parent.getOutputs().size()) return null;
            return parent.getOutput((int) index);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String addressOfInput(
            Context context, Wallet targetWallet, TransactionInput input, TransactionOutput previous) {
        if (previous != null) return addressOfOutput(context, targetWallet, previous);
        try {
            java.lang.reflect.Method method = input.getClass().getMethod("getFromAddress");
            Object address = method.invoke(input);
            return address == null ? null : address.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String addressOfOutput(Context context, Wallet targetWallet, TransactionOutput output) {
        try {
            return output.getScriptPubKey().getToAddress(targetWallet.getParams()).toString();
        } catch (Exception ignored) {
            return context.getString(R.string.transaction_unknown_address);
        }
    }

    private static String scriptType(Context context, TransactionOutput output) {
        Object type = output.getScriptPubKey().getScriptType();
        return type == null
                ? context.getString(R.string.transaction_type_unknown)
                : type.toString();
    }

    /** Returns the total net amount leaving every sending wallet scope in this transaction. */
    public static Coin calculateExternalSentAmount(Context context, Wallet wallet, Transaction transaction) {
        if (context == null || wallet == null || transaction == null) return Coin.ZERO;
        return analyzeWalletTransaction(context, wallet, transaction).totalSent;
    }

    private static Map<Sha256Hash, Transaction> indexWalletTransactions(Wallet wallet) {
        Map<Sha256Hash, Transaction> index = new HashMap<>();
        if (wallet != null) {
            for (Transaction item : wallet.getTransactions(true)) {
                index.put(item.getTxId(), item);
            }
        }
        return index;
    }

    public static void notifySent(
            Context context, Coin amount, Transaction transaction, Wallet wallet) {
        notifySent(context, transaction, wallet);
    }

    public static Coin notifySent(Context context, Transaction transaction, Wallet wallet) {
        if (context == null || wallet == null || transaction == null) return Coin.ZERO;
        // Recompute direction and the source-wallet list at the notification boundary.
        WalletTransactionActivity activity = analyzeWalletTransaction(context, wallet, transaction);
        if (activity.totalSent.isPositive()) {
            postSentTransactionNotification(context, activity, transaction, wallet);
            return activity.totalSent;
        }
        return Coin.ZERO;
    }

    /** One grouped notification with all source wallet names and transaction details. */
    private static void postSentTransactionNotification(
            Context context, WalletTransactionActivity activity,
            Transaction transaction, Wallet mainWallet) {
        if (context == null || transaction == null || activity == null
                || !activity.totalSent.isPositive()) {
            return;
        }
        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        String title = appText(app, R.string.notification_bitcoin_sent);
        String hash = transaction.getTxId().toString();
        if (!hash.isEmpty() && !markTransactionNotificationSeen(app, title, hash)) return;

        Coin totalSent = activity.totalSent;
        String sendingWalletNames = walletScopeNames(app, activity.sendingScopes);
        Map<Sha256Hash, Transaction> walletTransactions = indexWalletTransactions(mainWallet);
        Coin fee = calculateKnownTransactionFee(transaction, walletTransactions);
        Coin change = activity.senderChange;
        Coin recipient = activity.allOutputs.subtract(change);
        if (recipient.isNegative()) recipient = Coin.ZERO;
        Coin fundsUsed = totalSent.add(change);
        String totalLine = appText(app, R.string.notification_sent_total, MoneyFormatter.format(app, totalSent));
        String compactLine = appText(app, R.string.notification_sent_compact,
                sendingWalletNames, totalLine);
        String feeLine = fee == null
                ? appText(app, R.string.notification_sent_fee_unknown)
                : appText(app, R.string.notification_sent_fee, MoneyFormatter.format(app, fee));
        String recipientLine = appText(app, R.string.notification_sent_recipient, MoneyFormatter.format(app, recipient));
        String fundsUsedLine = appText(app, R.string.notification_sent_funds_used, MoneyFormatter.format(app, fundsUsed));
        String changeLine = appText(app, R.string.notification_sent_change, MoneyFormatter.format(app, change));

        SpannableStringBuilder details = new SpannableStringBuilder();
        appendPriorityLine(details, totalLine, true);
        appendPriorityLine(details, appText(app, R.string.notification_sent_wallets,
                sendingWalletNames), false);
        appendPriorityLine(details, feeLine, false);
        appendPriorityLine(details, recipientLine, false);
        appendPriorityLine(details, fundsUsedLine, false);
        appendPriorityLine(details, changeLine, false);
        details.append("\n").append(appText(app, R.string.notification_transaction_id, hash));

        Notification notification = new NotificationCompat.Builder(app, TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(appText(app, R.string.notification_sent_title))
                .setContentText(compactLine)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(details))
                .setContentIntent(mainActivityPendingIntent(app))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setDefaults(NotificationCompat.DEFAULT_SOUND)
                .build();
        int notificationId = ((title + ":" + hash).hashCode() & 0x7fffffff);
        if (notificationId == 0) notificationId = 1;
        manager.notify(notificationId, notification);
    }

    private static Coin calculateKnownTransactionFee(
            Transaction transaction, Map<Sha256Hash, Transaction> walletTransactions) {
        if (transaction == null || transaction.getInputs().isEmpty()) return null;

        Coin inputTotal = Coin.ZERO;
        int knownInputs = 0;
        for (TransactionInput input : transaction.getInputs()) {
            TransactionOutput previous = findConnectedOutput(walletTransactions, input);
            Coin inputValue = previous != null ? previous.getValue() : input.getValue();
            if (inputValue != null && inputValue.isPositive()) {
                inputTotal = inputTotal.add(inputValue);
                knownInputs++;
            }
        }

        if (knownInputs == transaction.getInputs().size()) {
            Coin outputTotal = Coin.ZERO;
            for (TransactionOutput output : transaction.getOutputs()) {
                outputTotal = outputTotal.add(output.getValue());
            }
            Coin derivedFee = inputTotal.subtract(outputTotal);
            if (!derivedFee.isNegative()) return derivedFee;
        }

        try {
            Coin transactionFee = transaction.getFee();
            if (transactionFee != null && transactionFee.isPositive()) return transactionFee;
        } catch (Exception ignored) { }
        return null;
    }

    private static void appendPriorityLine(
            SpannableStringBuilder builder, String line, boolean bold) {
        if (builder.length() > 0) builder.append('\n');
        int start = builder.length();
        builder.append(line);
        if (bold) builder.setSpan(new StyleSpan(Typeface.BOLD), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static String appText(Context context, int resId, Object... args) {
        return context.getString(resId, args);
    }

    private static boolean markTransactionNotificationSeen(
            Context context, String title, String txid) {
        org.bitcoinj.base.BitcoinNetwork network = NetworkConfig.get(context);
        String prefsName = network == org.bitcoinj.base.BitcoinNetwork.MAINNET
                ? PREFS_NOTIFICATIONS
                : PREFS_NOTIFICATIONS + "_" + NetworkConfig.storageName(network);
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        String prefix = context.getString(R.string.notification_bitcoin_sent).equals(title)
                ? KEY_SENT_PREFIX
                : KEY_RECEIVED_PREFIX;
        String key = prefix + txid;
        synchronized (BitcoinSyncService.class) {
            if (prefs.getBoolean(key, false)) {
                return false;
            }
            prefs.edit().putBoolean(key, true).apply();
            return true;
        }
    }

    private static PendingIntent mainActivityPendingIntent(Context context) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 2001, intent, flags);
    }

    private static PendingIntent continueSyncPendingIntent(Context context) {
        // Bring the wallet Activity to the foreground first. Android 15 may reject
        // a new dataSync FGS while its background quota is exhausted; the user's
        // Activity interaction resets that quota before MainActivity starts the service.
        Intent intent = new Intent(context, MainActivity.class);
        intent.setAction(ACTION_CONTINUE_SYNC);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 2002, intent, flags);
    }

    private static void saveSyncStoppedState(Context context, int reason) {
        context.getSharedPreferences(PREFS_SYNC_NOTIFICATION_STATE, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SYNC_STOPPED, true)
                .putInt(KEY_SYNC_STOP_REASON, reason)
                .apply();
    }

    private static void clearSyncStoppedState(Context context) {
        context.getSharedPreferences(PREFS_SYNC_NOTIFICATION_STATE, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_SYNC_STOPPED)
                .remove(KEY_SYNC_STOP_REASON)
                .apply();
    }

    private static Notification buildSyncNotification(
            Context context,
            int percent,
            int currentBlock,
            int targetBlock,
            boolean syncing) {
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        int safePercent = Math.max(0, Math.min(100,
                presenter == null ? percent : presenter.getSyncPercent()));
        int safeCurrentBlock = Math.max(0,
                presenter == null ? currentBlock : presenter.getBestChainHeight());
        int safeTargetBlock = Math.max(0,
                presenter == null ? targetBlock : presenter.getNetworkBlock());
        boolean safeSyncing = presenter == null ? syncing : presenter.isSyncing();
        android.content.SharedPreferences syncState = context.getSharedPreferences(
                PREFS_SYNC_NOTIFICATION_STATE, Context.MODE_PRIVATE);
        boolean syncStopped = syncState.getBoolean(KEY_SYNC_STOPPED, false);
        int stopReason = syncState.getInt(KEY_SYNC_STOP_REASON, 0);
        if (syncStopped) {
            safeSyncing = false;
        }

        org.bitcoinj.base.BitcoinNetwork network = presenter == null
                ? NetworkConfig.get(context) : presenter.getActiveNetwork();
        String title = context.getString(network == org.bitcoinj.base.BitcoinNetwork.SIGNET
                ? R.string.notification_sync_title_signet
                : R.string.notification_sync_title_mainnet);

        String status = syncStopped
                ? context.getString(R.string.notification_sync_stopped_status)
                : context.getString(presenter == null
                        ? (safeSyncing ? R.string.sync_status_starting : R.string.sync_status_live)
                        : presenter.getSyncStatusResId());
        int connectedPeers = presenter == null ? 0 : presenter.getConnectedPeerCount();
        int pendingPeers = presenter == null ? 0 : presenter.getPendingPeerCount();
        long pingMillis = presenter == null ? -1L : presenter.getAveragePeerPingMs();
        double blocksPerSecond = presenter == null ? 0.0 : presenter.getSyncBlocksPerSecond();
        long latestBlockTimeSeconds = presenter == null ? 0L : presenter.getBestChainTimeSeconds();

        String formattedCurrent = formatNotificationInteger(context, safeCurrentBlock);
        String formattedTarget = formatNotificationInteger(context, safeTargetBlock);
        String formattedBehind = formatNotificationInteger(
                context, Math.max(0, safeTargetBlock - safeCurrentBlock));
        String formattedPing = pingMillis < 0L ? context.getString(R.string.notification_sync_ping_unknown)
                : formatNotificationInteger(context, pingMillis);
        String formattedRate = formatNotificationDecimal(context, blocksPerSecond, 2);
        String formattedRx = formatNotificationDecimal(context,
                notificationRxRateKbPerSecond, 1);
        String formattedTx = formatNotificationDecimal(context,
                notificationTxRateKbPerSecond, 1);
        String latestBlockTime = latestBlockTimeSeconds <= 0L
                ? context.getString(R.string.notification_sync_time_unknown)
                : new SimpleDateFormat("HH:mm", notificationLocale(context))
                        .format(new Date(latestBlockTimeSeconds * 1000L));
        long sessionStarted = notificationSessionStartedAtElapsedRealtime;
        if (sessionStarted <= 0L) {
            notificationSessionStartedAtElapsedRealtime = SystemClock.elapsedRealtime();
            sessionStarted = notificationSessionStartedAtElapsedRealtime;
        }
        String sessionDuration = formatNotificationDuration(
                context, SystemClock.elapsedRealtime() - sessionStarted);

        String statusLine = context.getString(R.string.notification_sync_status_line, status);
        String stoppedReasonLine = null;
        if (syncStopped && stopReason == SYNC_STOP_REASON_ANDROID_TIMEOUT) {
            stoppedReasonLine = context.getString(
                    R.string.notification_sync_stopped_reason_timeout);
        }
        String progressLine = context.getString(R.string.notification_sync_progress_line,
                safePercent, formattedCurrent, formattedTarget);
        String blockchainLine = context.getString(R.string.notification_sync_blockchain_line,
                formattedCurrent, formattedBehind);
        String peersLine = context.getResources().getQuantityString(
                R.plurals.notification_sync_peers_line, connectedPeers,
                connectedPeers, pendingPeers, formattedPing);
        String rateLine = context.getString(R.string.notification_sync_rate_line, formattedRate);
        String trafficLine = context.getString(R.string.notification_sync_traffic_line,
                formattedRx, formattedTx);
        String latestLine = context.getString(R.string.notification_sync_latest_line,
                latestBlockTime, sessionDuration);

        StringBuilder details = new StringBuilder();
        appendNotificationLine(details, statusLine);
        if (stoppedReasonLine != null) {
            appendNotificationLine(details, context.getString(
                    R.string.notification_sync_stopped_reason_line, stoppedReasonLine));
            appendNotificationLine(details, context.getString(
                    R.string.notification_sync_stopped_timeout_detail));
        }
        appendNotificationLine(details, progressLine);
        appendNotificationLine(details, blockchainLine);
        appendNotificationLine(details, peersLine);
        appendNotificationLine(details, rateLine);
        appendNotificationLine(details, trafficLine);
        appendNotificationLine(details, latestLine);

        String compactText = context.getString(R.string.notification_sync_compact,
                status, safePercent, formattedCurrent, formattedTarget);

        NotificationCompat.Builder builder =
                new NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_bitcoin_notification)
                        .setContentTitle(title)
                        .setContentText(compactText)
                        .setStyle(new NotificationCompat.BigTextStyle().bigText(details))
                        .setOnlyAlertOnce(true)
                        .setCategory(NotificationCompat.CATEGORY_SERVICE)
                        .setPriority(NotificationCompat.PRIORITY_LOW)
                        // Keep the notification visible after the foreground service exits.
                        .setOngoing(true)
                        .setProgress(100, safePercent, false);

        builder.setContentIntent(mainActivityPendingIntent(context));
        if (syncStopped) {
            builder.addAction(0, context.getString(R.string.notification_sync_continue),
                    continueSyncPendingIntent(context));
        }
        return builder.build();
    }

    private static void appendNotificationLine(StringBuilder builder, String line) {
        if (builder.length() > 0) {
            builder.append('\n');
        }
        builder.append(line);
    }

    private static Locale notificationLocale(Context context) {
        return context.getResources().getConfiguration().getLocales().get(0);
    }

    private static String formatNotificationInteger(Context context, long value) {
        NumberFormat format = NumberFormat.getIntegerInstance(notificationLocale(context));
        return format.format(Math.max(0L, value));
    }

    private static String formatNotificationDecimal(Context context, double value, int fractionDigits) {
        NumberFormat format = NumberFormat.getNumberInstance(notificationLocale(context));
        format.setGroupingUsed(false);
        format.setMinimumFractionDigits(fractionDigits);
        format.setMaximumFractionDigits(fractionDigits);
        return format.format(Double.isFinite(value) ? Math.max(0.0, value) : 0.0);
    }

    private static String formatNotificationDuration(Context context, long durationMillis) {
        long seconds = Math.max(0L, durationMillis / 1000L);
        long hours = seconds / 3600L;
        long minutes = (seconds % 3600L) / 60L;
        long remainder = seconds % 60L;
        return String.format(notificationLocale(context), "%02d:%02d:%02d",
                hours, minutes, remainder);
    }

    private static void createNotificationChannels(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel syncChannel = new NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_sync),
                NotificationManager.IMPORTANCE_LOW);
        syncChannel.setDescription(
                context.getString(R.string.notification_channel_sync_description));
        manager.createNotificationChannel(syncChannel);

        NotificationChannel transactionChannel = new NotificationChannel(
                TRANSACTION_CHANNEL_ID,
                context.getString(R.string.notification_channel_transactions),
                NotificationManager.IMPORTANCE_DEFAULT);
        transactionChannel.setDescription(
                context.getString(R.string.notification_channel_transactions_description));
        manager.createNotificationChannel(transactionChannel);
    }

    /**
     * Android 15+ enforces a rolling six-hour quota for dataSync foreground
     * services while the app is in the background. Stop immediately when the
     * system reports the timeout; cleanup is performed by onDestroy().
     */
    @Override
    public void onTimeout(int startId, int foregroundServiceType) {
        DiagnosticLogger.logSync("service_timeout", "startId=" + startId
                + ", foregroundServiceType=" + foregroundServiceType);
        DiagnosticLogger.logMemorySnapshot("service_timeout");
        // Preserve a non-dismissible notification with the exact stop reason and a
        // user action to reopen the wallet. Do not keep this dataSync service running:
        // Android requires it to stop immediately after the timeout callback.
        saveSyncStoppedState(this, SYNC_STOP_REASON_ANDROID_TIMEOUT);
        MainActivityPresenter presenter = walletPresenter;
        if (presenter == null) {
            presenter = MainActivityPresenter.getActivePresenter();
        }
        int percent = presenter == null ? 0 : presenter.getSyncPercent();
        int currentBlock = presenter == null ? 0 : presenter.getBestChainHeight();
        int targetBlock = presenter == null ? 0 : presenter.getNetworkBlock();
        Notification stoppedNotification = buildSyncNotification(
                this, percent, currentBlock, targetBlock, false);
        stopForeground(Service.STOP_FOREGROUND_DETACH);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, stoppedNotification);
        }
        // stopSelf() is unconditional because this service can have multiple startIds.
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        DiagnosticLogger.logSync("task_removed", "service_kept_running=true");
        // Do not stop the service when the wallet task is removed from Recents.
        // START_STICKY keeps the sync engine alive/restartable independently of the UI task.
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        android.content.SharedPreferences syncState = getSharedPreferences(
                PREFS_SYNC_NOTIFICATION_STATE, MODE_PRIVATE);
        DiagnosticLogger.logSync("service_destroyed", "serviceStopped="
                + syncState.getBoolean(KEY_SYNC_STOPPED, false)
                + ", stopReason=" + syncState.getInt(KEY_SYNC_STOP_REASON, 0));
        DiagnosticLogger.logMemorySnapshot("sync_service_destroyed");
        serviceDestroyed = true;
        Handler handler = chartHandler;
        HandlerThread thread = chartThread;
        chartHandler = null;
        chartThread = null;
        if (handler != null) {
            handler.removeCallbacks(chartSampler);
            handler.post(() -> {
                if (chartHistoryStore != null) {
                    chartHistoryStore.close();
                    chartHistoryStore = null;
                    chartHistoryNetwork = null;
                }
                if (thread != null) {
                    thread.quitSafely();
                }
            });
        } else if (thread != null) {
            thread.quitSafely();
        }
        unregisterNetworkCallback();
        releaseSyncWakeLock();
        MainActivityPresenter presenter = walletPresenter;
        walletPresenter = null;
        if (presenter != null
                && presenter == MainActivityPresenter.getActivePresenter()) {
            presenter.unsubscribe();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static final class ServiceView implements MainActivityContract.MainActivityView {
        private final Context context;

        ServiceView(Context context) {
            this.context = context.getApplicationContext();
        }

        @Override
        public void setPresenter(MainActivityContract.MainActivityPresenter presenter) { }
        @Override
        public void displayDownloadContent(boolean shown) { }
        @Override
        public void displayProgress(int percent) { }
        @Override
        public void displayPercentage(int percent) { }
        @Override
        public void displayMyBalance(String balance) { }
        @Override
        public void displayBalanceState(String available, String pending) { }
        @Override
        public void displayMyAddress(String address) { }
        @Override
        public void displayWalletType(String type) { }
        @Override
        public void displayWalletLoading(String message, boolean loading) { }
        @Override
        public boolean isWalletLoadingVisible() {
            return false;
        }
        @Override
        public void displayTransactions(java.util.List<wallet.model.TransactionItem> transactions) { }
        @Override
        public void displayBalanceHistory(
                java.util.List<wallet.model.BalanceHistoryPoint> points,
                long historyStartTimeMillis,
                boolean available) { }
        @Override
        public void showToastMessage(String message) { }
        @Override
        public void showRestoreFailure(String message) { }
        @Override
        public Context getActivityContext() {
            return context;
        }
    }
}
