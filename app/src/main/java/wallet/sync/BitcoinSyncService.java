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
import android.net.NetworkCapabilities;
import android.os.IBinder;
import android.os.Handler;
import android.os.HandlerThread;
import android.net.TrafficStats;
import android.os.Process;
import android.text.format.DateFormat;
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
import java.util.Date;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import wallet.transaction.TransactionMapper;
import wallet.util.MoneyFormatter;
import wallet.network.NetworkConfig;
import wallet.core.WalletSelection;
import wallet.main.MainActivity;
import wallet.main.MainActivityContract;
import wallet.main.MainActivityPresenter;
import wallet.main.R;

/**
 * Keeps the bitcoinj WalletAppKit alive independently of the Activity.
 * The Activity is only a UI client;
 this foreground service owns the sync lifecycle.
 */
public class BitcoinSyncService extends Service {

    private static final String CHANNEL_ID = "bitcoin_sync";
    private static final String PAUSED_CHANNEL_ID = "bitcoin_sync_paused";
    private static final String TRANSACTION_CHANNEL_ID = "bitcoin_transactions";
    private static final int NOTIFICATION_ID = 1001;
    private static final int PAUSED_NOTIFICATION_ID = 1002;
    private static volatile BitcoinSyncService activeService;
    private static final String PREFS_NOTIFICATIONS = "transaction_notifications";
    private static final String KEY_RECEIVED_PREFIX = "received_";
    private static final String KEY_SENT_PREFIX = "sent_";

    private static volatile boolean serviceRunning;
    private static volatile boolean serviceStartPending;
    private static volatile boolean serviceStopInProgress;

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
    private volatile long serviceStartedAtMillis;
    private volatile float notificationDownloadKiBPerSecond = Float.NaN;
    private volatile float notificationUploadKiBPerSecond = Float.NaN;
    private long previousNotificationRxBytes = -1L;
    private long previousNotificationTxBytes = -1L;
    private long previousNotificationSampleAt;
    private long previousChartRxBytes = -1L;
    private long previousChartTxBytes = -1L;
    private long previousChartTrafficAt;
    private volatile boolean lastNotificationSyncing = true;

    // Chart collection belongs to the long-lived sync service, not SyncActivity.
    // It therefore continues while the user views another screen or the app is backgrounded.
    private HandlerThread chartThread;
    private Handler chartHandler;
    private SyncChartHistoryStore chartHistoryStore;
    private BitcoinNetwork chartHistoryNetwork;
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

    /** Starts sync once; repeated Activity refreshes must not enqueue duplicate start IDs. */
    public static boolean start(Context context) {
        return requestStart(context, false);
    }

    /** Explicit user-initiated recovery after Android or the system stopped the service. */
    public static boolean startFromUser(Context context) {
        return requestStart(context, true);
    }

    private static synchronized boolean requestStart(Context context, boolean userInitiated) {
        if (context == null) return false;
        if (serviceRunning || serviceStartPending) return true;
        if (serviceStopInProgress) return false;

        Context app = context.getApplicationContext();
        serviceStartPending = true;
        SyncServiceStateStore.markStartRequested(app, userInitiated);
        try {
            Intent intent = new Intent(app, BitcoinSyncService.class);
            app.startForegroundService(intent);
            return true;
        } catch (RuntimeException startError) {
            serviceStartPending = false;
            SyncServiceStateStore.markStartFailed(app);
            return false;
        }
    }

    public static boolean isServiceRunning() {
        return serviceRunning;
    }

    public static boolean isStartPending() {
        return serviceStartPending;
    }

    public static boolean isStopInProgress() {
        return serviceStopInProgress;
    }

    /** True only when Android reports a validated Internet-capable active network. */
    public static boolean isInternetAvailable(Context context) {
        if (context == null) return false;
        ConnectivityManager manager = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return false;
        try {
            Network network = manager.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            return capabilities != null
                    && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (SecurityException ignored) {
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
        activeService = this;
        serviceStartedAtMillis = System.currentTimeMillis();
        serviceStartPending = false;
        serviceStopInProgress = false;
        serviceRunning = true;
        SyncServiceStateStore.markServiceStarted(this);
        createNotificationChannels();
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null) notificationManager.cancel(PAUSED_NOTIFICATION_ID);
        startForeground(NOTIFICATION_ID, buildSyncNotification(this, 0, 0, 0, true));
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
        serviceStartPending = false;
        serviceRunning = true;
        SyncServiceStateStore.markServiceStarted(this);
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null) notificationManager.cancel(PAUSED_NOTIFICATION_ID);
        // Keep the service foreground whenever Android recreates it. The service
        // owns WalletAppKit; Activities are only UI clients.
        startForeground(NOTIFICATION_ID, buildSyncNotification(this, 0, 0, 0, true));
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
                    SyncServiceStateStore.recordNetworkAvailable(BitcoinSyncService.this);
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
                    boolean wasAvailable = networkAvailable;
                    networkAvailable = false;
                    if (wasAvailable) {
                        SyncServiceStateStore.recordNetworkLost(BitcoinSyncService.this);
                    }
                }
            }
        };

        try {
            manager.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception ignored) {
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
        } catch (Exception ignored) {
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

        SyncChartHistoryStore replacement = new SyncChartHistoryStore(
                getApplicationContext(), selected);
        if (chartHistoryStore != null) chartHistoryStore.close();
        chartHistoryStore = replacement;
        chartHistoryNetwork = selected;

        // Do not calculate a traffic-rate sample across a Mainnet/Signet switch.
        previousNotificationRxBytes = -1L;
        previousNotificationTxBytes = -1L;
        previousNotificationSampleAt = 0L;
        notificationDownloadKiBPerSecond = Float.NaN;
        notificationUploadKiBPerSecond = Float.NaN;
        previousChartRxBytes = -1L;
        previousChartTxBytes = -1L;
        previousChartTrafficAt = 0L;
    }

    private void sampleSyncChartHistory() {
        // Initialize/switch the history store before reading counters: store setup
        // resets both baselines, so it must happen before this second's sample.
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active != null) {
            ensureChartHistoryStore(active.getActiveNetwork());
        }

        long now = System.currentTimeMillis();
        long rxBytes = TrafficStats.getUidRxBytes(Process.myUid());
        long txBytes = TrafficStats.getUidTxBytes(Process.myUid());

        // Notification traffic is independent from chart persistence and continues
        // to update even when no Activity presenter is attached.
        sampleNotificationTraffic(now, rxBytes, txBytes);
        publishDetailedSyncNotification(active, now);
        if (active == null || chartHistoryStore == null) return;

        float chartRxRate = Float.NaN;
        float chartTxRate = Float.NaN;
        if (rxBytes >= 0L && txBytes >= 0L && previousChartRxBytes >= 0L
                && previousChartTxBytes >= 0L && previousChartTrafficAt > 0L
                && now > previousChartTrafficAt) {
            float seconds = (now - previousChartTrafficAt) / 1000f;
            chartRxRate = Math.max(0L, rxBytes - previousChartRxBytes) / 1024f / seconds;
            chartTxRate = Math.max(0L, txBytes - previousChartTxBytes) / 1024f / seconds;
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
        long totalRefresh = active.getLastRefreshTotalMs();
        long processingRefresh = active.getLastRefreshProcessingMs();
        SyncChartHistoryStore.Sample sample = new SyncChartHistoryStore.Sample(
                now, active.getBestChainHeight(), target, active.getSyncPercent(), blockAge,
                (float) active.getSyncBlocksPerSecond(), active.getConnectedPeerCount(),
                active.getPendingPeerCount(), ping < 0L ? Float.NaN : ping,
                Math.max(0, target - current), chartRxRate, chartTxRate,
                totalRefresh < 0L ? Float.NaN : totalRefresh,
                processingRefresh < 0L ? Float.NaN : processingRefresh);
        try {
            chartHistoryStore.save(sample);
        } catch (Exception ignored) {
            // Chart history is auxiliary; a storage error must never interrupt wallet sync.
        }
    }

    private void sampleNotificationTraffic(long now, long rxBytes, long txBytes) {
        float rxRate = Float.NaN;
        float txRate = Float.NaN;
        if (rxBytes >= 0L && txBytes >= 0L && previousNotificationRxBytes >= 0L
                && previousNotificationTxBytes >= 0L && previousNotificationSampleAt > 0L
                && now > previousNotificationSampleAt) {
            float seconds = (now - previousNotificationSampleAt) / 1000f;
            rxRate = Math.max(0L, rxBytes - previousNotificationRxBytes) / 1024f / seconds;
            txRate = Math.max(0L, txBytes - previousNotificationTxBytes) / 1024f / seconds;
        }
        previousNotificationRxBytes = rxBytes;
        previousNotificationTxBytes = txBytes;
        previousNotificationSampleAt = now;
        notificationDownloadKiBPerSecond = rxRate;
        notificationUploadKiBPerSecond = txRate;
    }

    private void ensureWalletPresenter() {
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active != null) {
            walletPresenter = active;
            active.subscribe();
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
                // An Activity or another service callback may have won the
                // lifecycle lock. Reuse that owner instead of opening another kit.
                active = MainActivityPresenter.getActivePresenter();
            }
        }
        if (active != null) {
            walletPresenter = active;
            active.subscribe();
        }
    }

    public static void updateSyncNotification(
            Context context,
            int percent,
            int currentBlock,
            int targetBlock,
            boolean syncing) {
        if (context == null || !serviceRunning) return;
        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        BitcoinSyncService service = activeService;
        if (service != null) service.lastNotificationSyncing = syncing;
        Notification notification = buildSyncNotification(
                app, percent, currentBlock, targetBlock, syncing);
        manager.notify(NOTIFICATION_ID, notification);
    }

    private void publishDetailedSyncNotification(MainActivityPresenter presenter, long now) {
        if (serviceDestroyed || !serviceRunning) return;
        MainActivityPresenter active = presenter != null
                ? presenter : MainActivityPresenter.getActivePresenter();
        int percent = active == null ? 0 : active.getSyncPercent();
        int current = active == null ? 0 : active.getCurrentBlock();
        int target = active == null ? 0 : active.getNetworkBlock();
        boolean syncing = lastNotificationSyncing;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.notify(NOTIFICATION_ID,
                buildSyncNotification(getApplicationContext(), percent, current, target, syncing));
    }

    /**
     * Calculate the net amount received by the exact selected wallet scope. The
     * receive listener's balance delta can include other wallet scopes because
     * bitcoinj's Wallet also contains imported/watched scripts; use the same
     * ownership rule as the transaction list and detail screen instead.
     */
    public static Coin calculateReceivedAmount(
            Context context, Wallet wallet, Transaction transaction) {
        if (context == null || wallet == null || transaction == null) return Coin.ZERO;

        Script selectedScope = selectedWalletScope(context, wallet);
        Coin received;
        Coin spent;
        if (selectedScope != null) {
            Map<Sha256Hash, Transaction> transactions = indexWalletTransactions(wallet);
            received = TransactionMapper.valueReceivedForScript(transaction, selectedScope);
            spent = TransactionMapper.valueSentFromScript(
                    transactions, transaction, selectedScope);
        } else {
            received = TransactionMapper.valueSentToMainWallet(context, wallet, transaction);
            spent = TransactionMapper.valueSentFromMainWallet(context, wallet, transaction);
        }
        Coin net = received.subtract(spent);
        return net.isPositive() ? net : Coin.ZERO;
    }

    public static void notifyReceived(
            Context context, Coin amount, Transaction transaction, Wallet wallet) {
        postReceivedTransactionNotification(context, amount, transaction, wallet);
    }

    /** A single expanded notification with received value, known inputs, fee, and owned outputs. */
    private static void postReceivedTransactionNotification(
            Context context, Coin receivedAmount, Transaction transaction, Wallet targetWallet) {
        if (context == null || targetWallet == null || transaction == null
                || receivedAmount == null || !receivedAmount.isPositive()) return;

        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        String title = appText(app, R.string.notification_bitcoin_received);
        String hash = transaction.getTxId().toString();
        if (!hash.isEmpty() && !markTransactionNotificationSeen(app, title, hash)) return;

        Map<Sha256Hash, Transaction> walletTransactions = indexWalletTransactions(targetWallet);
        int inputCount = transaction.getInputs().size();
        int knownInputCount = 0;
        Coin knownInputTotal = Coin.ZERO;
        Set<String> sourceAddresses = new LinkedHashSet<>();
        for (TransactionInput input : transaction.getInputs()) {
            TransactionOutput previous = findConnectedOutput(walletTransactions, input);
            Coin inputValue = previous != null ? previous.getValue() : input.getValue();
            if (inputValue != null && !inputValue.isZero()) {
                knownInputCount++;
                knownInputTotal = knownInputTotal.add(inputValue);
            }
            String source = addressOfInput(app, targetWallet, input, previous);
            if (source != null && !source.isEmpty()
                    && !source.equals(app.getString(R.string.transaction_unknown_address))) {
                sourceAddresses.add(source);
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
                if (transactionFee != null && !transactionFee.isNegative()) fee = transactionFee;
            } catch (Exception ignored) { }
        }

        Script selectedScope = selectedWalletScope(app, targetWallet);
        List<String> ownedOutputLines = new ArrayList<>();
        Coin ownedOutputTotal = Coin.ZERO;
        for (TransactionOutput output : transaction.getOutputs()) {
            if (!TransactionMapper.belongsToSelectedWalletScope(
                    app, targetWallet, output, selectedScope)) continue;
            ownedOutputTotal = ownedOutputTotal.add(output.getValue());
            ownedOutputLines.add(addressOfOutput(app, targetWallet, output) + " ("
                    + scriptType(app, output) + "): " + MoneyFormatter.format(app, output.getValue()));
        }

        SpannableStringBuilder details = new SpannableStringBuilder();
        appendPriorityLine(details, appText(app, R.string.notification_received_total,
                MoneyFormatter.format(app, receivedAmount)), true);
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
                MoneyFormatter.format(app, ownedOutputTotal),
                app.getResources().getQuantityString(R.plurals.ui_quantity_outputs,
                        ownedOutputLines.size(), ownedOutputLines.size())), false);
        if (!sourceAddresses.isEmpty()) {
            appendPriorityLine(details, appText(app, R.string.notification_received_sources,
                    app.getResources().getQuantityString(R.plurals.ui_quantity_addresses,
                            sourceAddresses.size(), sourceAddresses.size()),
                    app.getResources().getQuantityString(
                            R.plurals.ui_quantity_inputs, inputCount, inputCount)), false);
            for (String source : sourceAddresses) {
                appendPriorityLine(details, source, false);
            }
        }
        for (String outputLine : ownedOutputLines) appendPriorityLine(details, outputLine, false);
        details.append("\n").append(appText(app, R.string.notification_transaction_id, hash));

        Notification notification = new NotificationCompat.Builder(app, TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(title)
                .setContentText(appText(app, R.string.notification_received_total,
                        MoneyFormatter.format(app, receivedAmount)))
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

    /**
     * Returns the total net amount leaving the currently selected wallet scope:
     * its inputs minus outputs returned to that same scope. The result includes
     * the fee, matching the signed amount shown at the top of transaction details.
     * Main-wallet Request Nested P2SH change is resolved through the registered
     * Request scripts rather than TransactionOutput.isMine() alone.
     */
    public static Coin calculateExternalSentAmount(Context context, Wallet wallet, Transaction transaction) {
        if (wallet == null || transaction == null) return Coin.ZERO;

        // Match the transaction-detail screen exactly: sum outputs outside the
        // selected wallet scope, then add the transaction fee. Do not derive the
        // amount from balance deltas or subtract a potentially misclassified change
        // output from bitcoinj's aggregate wallet value.
        Script selectedScope = selectedWalletScope(context, wallet);
        Coin externalOutputs = Coin.ZERO;
        for (org.bitcoinj.core.TransactionOutput output : transaction.getOutputs()) {
            if (!TransactionMapper.belongsToSelectedWalletScope(
                    context, wallet, output, selectedScope)) {
                externalOutputs = externalOutputs.add(output.getValue());
            }
        }

        Coin fee = Coin.ZERO;
        try {
            Coin txFee = transaction.getFee();
            if (txFee != null && txFee.isPositive()) fee = txFee;
        } catch (Exception ignored) { }

        Coin total = externalOutputs.add(fee);
        return total.isPositive() ? total : Coin.ZERO;
    }

    private static Script selectedWalletScope(Context context, Wallet wallet) {
        if (context == null || wallet == null) return null;
        Script watched = WalletSelection.findSelectedScript(context, wallet);
        return watched != null ? watched : WalletSelection.findSelectedImportedScript(context, wallet);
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

    private static Coin valueSentToExternalOutputs(
            Context context, Wallet wallet, Transaction transaction) {
        Script selectedScope = selectedWalletScope(context, wallet);
        Coin total = Coin.ZERO;
        for (org.bitcoinj.core.TransactionOutput output : transaction.getOutputs()) {
            if (!TransactionMapper.belongsToSelectedWalletScope(
                    context, wallet, output, selectedScope)) {
                total = total.add(output.getValue());
            }
        }
        return total;
    }

    private static Coin valueReturnedToCurrentScope(
            Context context, Wallet wallet, Transaction transaction) {
        Script selectedScope = selectedWalletScope(context, wallet);
        if (selectedScope != null) {
            return TransactionMapper.valueReceivedForScript(transaction, selectedScope);
        }
        return TransactionMapper.valueSentToMainWallet(context, wallet, transaction);
    }

    public static void notifySent(
            Context context, Coin amount, Transaction transaction, Wallet wallet) {
        postSentTransactionNotification(context, amount, transaction, wallet);
    }

    /** One grouped notification: total leaving the selected scope, fee, recipient total, inputs, and change. */
    private static void postSentTransactionNotification(
            Context context, Coin totalSent, Transaction transaction, Wallet mainWallet) {
        if (context == null || transaction == null || totalSent == null || !totalSent.isPositive()) {
            return;
        }
        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        String title = appText(app, R.string.notification_bitcoin_sent);
        String hash = transaction.getTxId().toString();
        if (!hash.isEmpty() && !markTransactionNotificationSeen(app, title, hash)) return;

        Coin fee = Coin.ZERO;
        try {
            Coin txFee = transaction.getFee();
            if (txFee != null && txFee.isPositive()) fee = txFee;
        } catch (Exception ignored) { }

        Coin change = Coin.ZERO;
        try {
            change = valueReturnedToCurrentScope(app, mainWallet, transaction);
            if (change == null || !change.isPositive()) change = Coin.ZERO;
        } catch (Exception ignored) { }

        Coin recipient = Coin.ZERO;
        try {
            recipient = valueSentToExternalOutputs(app, mainWallet, transaction);
            if (recipient == null || recipient.isNegative()) recipient = Coin.ZERO;
        } catch (Exception ignored) { }
        Coin fundsUsed = totalSent.add(change);
        String totalLine = appText(app, R.string.notification_sent_total, MoneyFormatter.format(app, totalSent));
        String feeLine = appText(app, R.string.notification_sent_fee, MoneyFormatter.format(app, fee));
        String recipientLine = appText(app, R.string.notification_sent_recipient, MoneyFormatter.format(app, recipient));
        String fundsUsedLine = appText(app, R.string.notification_sent_funds_used, MoneyFormatter.format(app, fundsUsed));
        String changeLine = appText(app, R.string.notification_sent_change, MoneyFormatter.format(app, change));

        SpannableStringBuilder details = new SpannableStringBuilder();
        appendPriorityLine(details, totalLine, true);
        appendPriorityLine(details, feeLine, false);
        appendPriorityLine(details, recipientLine, false);
        appendPriorityLine(details, fundsUsedLine, false);
        appendPriorityLine(details, changeLine, false);
        details.append("\n").append(appText(app, R.string.notification_transaction_id, hash));

        Notification notification = new NotificationCompat.Builder(app, TRANSACTION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(appText(app, R.string.notification_sent_title))
                .setContentText(totalLine)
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

    private static PendingIntent syncActivityPendingIntent(Context context) {
        Intent intent = new Intent(context, SyncActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 2003, intent, flags);
    }

    private static Notification buildSyncNotification(
            Context context, int percent, int currentBlock, int targetBlock, boolean syncing) {
        int safePercent = Math.max(0, Math.min(100, percent));
        long now = System.currentTimeMillis();
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        BitcoinSyncService service = activeService;

        int bestChainHeight = presenter == null ? currentBlock : presenter.getBestChainHeight();
        int connectedPeers = presenter == null ? 0 : presenter.getConnectedPeerCount();
        int pendingPeers = presenter == null ? 0 : presenter.getPendingPeerCount();
        double blocksPerSecond = presenter == null ? Double.NaN : presenter.getSyncBlocksPerSecond();
        long averagePing = presenter == null ? -1L : presenter.getAveragePeerPingMs();
        long bestBlockTime = presenter == null ? 0L : presenter.getBestChainTimeSeconds();
        float downloadRate = service == null ? Float.NaN : service.notificationDownloadKiBPerSecond;
        float uploadRate = service == null ? Float.NaN : service.notificationUploadKiBPerSecond;
        long startedAt = service == null ? 0L : service.serviceStartedAtMillis;
        long elapsedSeconds = startedAt <= 0L ? 0L : Math.max(0L, (now - startedAt) / 1000L);
        boolean internetAvailable = isInternetAvailable(context);

        SyncServiceStateStore.saveSyncSnapshot(context, safePercent, currentBlock,
                targetBlock, bestChainHeight, connectedPeers, pendingPeers,
                syncing, internetAvailable, (float) blocksPerSecond,
                downloadRate, uploadRate, averagePing,
                bestBlockTime, elapsedSeconds, now);

        BitcoinNetwork activeNetwork = presenter != null
                ? presenter.getActiveNetwork() : NetworkConfig.get(context);
        String networkName = context.getString(activeNetwork == BitcoinNetwork.SIGNET
                ? R.string.notification_sync_network_signet
                : R.string.notification_sync_network_mainnet);
        String title = context.getString(R.string.notification_sync_title, networkName);
        int blocksRemaining = targetBlock > 0
                ? Math.max(0, targetBlock - currentBlock) : 0;

        // The collapsed title contains metrics only. Android renders its timestamp
        // (for example, "now") at the right of this same row. Do not put status text
        // in the collapsed title or contentText; status belongs to the expanded view.
        int compactPercent = syncing ? safePercent : 100;
        int compactProgress = compactPercent;
        String currentBlockLabel = formatBlockHeight(currentBlock);
        String targetBlockLabel = targetBlock > 0
                ? formatBlockHeight(targetBlock)
                : context.getString(R.string.notification_sync_value_unknown_block);
        String compactMetrics = context.getString(
                R.string.notification_sync_compact_metrics,
                compactPercent, currentBlockLabel, targetBlockLabel);

        String unknown = context.getString(R.string.notification_sync_value_unknown);
        String blockTarget = targetBlock > 0
                ? context.getString(R.string.notification_sync_value_block_pair,
                        currentBlockLabel, targetBlockLabel)
                : currentBlockLabel;
        String statusText = resolveSyncNotificationStatus(
                context, presenter, internetAvailable, syncing, pendingPeers);
        String peerValue = context.getString(R.string.notification_sync_value_peers,
                connectedPeers, pendingPeers);
        String rateValue = Double.isNaN(blocksPerSecond) || Double.isInfinite(blocksPerSecond)
                ? unknown
                : context.getString(R.string.notification_sync_value_block_rate,
                        String.format(Locale.getDefault(), "%.2f", blocksPerSecond));
        String trafficValue = (Float.isNaN(downloadRate) || Float.isNaN(uploadRate))
                ? unknown
                : context.getString(R.string.notification_sync_value_traffic,
                        formatKiBRate(downloadRate), formatKiBRate(uploadRate));
        String pingValue = averagePing < 0L ? unknown
                : context.getString(R.string.notification_sync_value_ping, averagePing);
        String bestTimeValue = bestBlockTime <= 0L ? unknown
                : DateFormat.getTimeFormat(context).format(new Date(bestBlockTime * 1000L));

        // Android owns the collapsed/expanded presentation. Keep the compact
        // summary in ContentText; BigTextStyle supplies additional text only for
        // the expanded notification view.
        String compactContent = context.getString(
                R.string.notification_sync_compact_content, statusText, compactMetrics);
        StringBuilder expandedDetails = new StringBuilder();
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_status, statusText));
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_progress_blocks, safePercent, blockTarget));
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_chain_remaining,
                formatBlockHeight(bestChainHeight), formatBlockHeight(blocksRemaining)));
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_peers_ping, peerValue, pingValue));
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_speed, rateValue));
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_app_traffic, trafficValue));
        appendNotificationDetail(expandedDetails, context.getString(
                R.string.notification_sync_detail_elapsed_updated,
                bestTimeValue, formatElapsed(elapsedSeconds)));
        NotificationCompat.BigTextStyle expanded = new NotificationCompat.BigTextStyle()
                .setBigContentTitle(title)
                .bigText(expandedDetails.toString());

        return new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(title)
                .setContentText(compactContent)
                .setStyle(expanded)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setProgress(100, compactProgress, false)
                .setWhen(now)
                .setShowWhen(true)
                .setContentIntent(syncActivityPendingIntent(context))
                .build();
    }

    private static String resolveSyncNotificationStatus(
            Context context,
            MainActivityPresenter presenter,
            boolean internetAvailable,
            boolean syncing,
            int pendingPeers) {
        if (!syncing) {
            return context.getString(internetAvailable
                    ? R.string.notification_sync_status_up_to_date
                    : R.string.notification_sync_status_up_to_date_offline);
        }
        if (!internetAvailable) {
            return context.getString(R.string.notification_sync_status_no_internet);
        }
        if (presenter == null) {
            return context.getString(R.string.notification_sync_status_starting);
        }

        int state = presenter.getSyncStatusResId();
        if (state == R.string.sync_status_reconnecting) {
            return context.getString(R.string.notification_sync_status_reconnecting);
        }
        if (state == R.string.sync_status_starting) {
            return context.getString(R.string.notification_sync_status_starting);
        }
        if (state == R.string.sync_status_no_peers) {
            long recoveryWaitSeconds = presenter.getAutomaticRecoveryWaitSeconds();
            if (recoveryWaitSeconds > 0L) {
                return context.getString(R.string.notification_sync_status_recovery_wait,
                        recoveryWaitSeconds);
            }
            if (pendingPeers > 0) {
                return context.getResources().getQuantityString(
                        R.plurals.notification_sync_status_connecting_peers,
                        pendingPeers,
                        pendingPeers);
            }
            return context.getString(R.string.notification_sync_status_waiting_peers);
        }
        if (state == R.string.sync_status_stalled) {
            long recoveryWaitSeconds = presenter.getAutomaticRecoveryWaitSeconds();
            if (recoveryWaitSeconds > 0L) {
                return context.getString(R.string.notification_sync_status_recovery_wait,
                        recoveryWaitSeconds);
            }
            return context.getString(R.string.notification_sync_status_stalled);
        }
        if (state == R.string.sync_status_live) {
            return context.getString(R.string.notification_sync_status_up_to_date);
        }
        return context.getString(R.string.notification_sync_status_syncing);
    }

    private static void appendNotificationDetail(StringBuilder target, String line) {
        if (target.length() > 0) {
            target.append('\n');
        }
        target.append(line);
    }

    private static String formatBlockHeight(int height) {
        return NumberFormat.getIntegerInstance(Locale.getDefault()).format(Math.max(0, height));
    }

    private static String formatKiBRate(float rate) {
        if (Float.isNaN(rate) || Float.isInfinite(rate) || rate < 0f) return "--";
        return String.format(Locale.getDefault(), "%.1f", rate);
    }

    private static String formatElapsed(long totalSeconds) {
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds);
    }

    private static void showPausedSyncNotification(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        NotificationManager manager =
                (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        SyncServiceStateStore.SyncSnapshot snapshot = SyncServiceStateStore.getSyncSnapshot(app);
        String reason = SyncServiceStateStore.getLastStopReason(app);
        boolean timeout = SyncServiceStateStore.REASON_TIMEOUT.equals(reason);
        String networkName = app.getString(NetworkConfig.get(app) == BitcoinNetwork.SIGNET
                ? R.string.notification_sync_network_signet
                : R.string.notification_sync_network_mainnet);
        String title = app.getString(R.string.notification_sync_title, networkName);
        int pauseReasonRes = timeout
                ? R.string.notification_sync_paused_reason_timeout
                : SyncServiceStateStore.REASON_START_FAILED.equals(reason)
                        ? R.string.notification_sync_paused_reason_start_failed
                        : R.string.notification_sync_paused_reason_stopped;
        String reasonText = app.getString(pauseReasonRes);
        String unknown = app.getString(R.string.notification_sync_value_unknown);
        int pausedPercent = snapshot != null ? snapshot.percent : 0;
        String pausedBlock = snapshot != null
                ? formatBlockHeight(snapshot.currentBlock) : unknown;
        String pausedTarget = snapshot != null && snapshot.targetBlock > 0
                ? formatBlockHeight(snapshot.targetBlock)
                : app.getString(R.string.notification_sync_value_unknown_block);
        String pausedMetrics = app.getString(
                R.string.notification_sync_compact_metrics,
                pausedPercent, pausedBlock, pausedTarget);
        String pausedCompactContent = app.getString(
                R.string.notification_sync_compact_content, reasonText, pausedMetrics);

        StringBuilder pausedExpandedDetails = new StringBuilder();
        appendNotificationDetail(pausedExpandedDetails, app.getString(
                R.string.notification_sync_detail_status, reasonText));
        if (snapshot != null && !snapshot.internetAvailable) {
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_status,
                    app.getString(R.string.notification_sync_status_no_internet)));
        }
        if (snapshot != null) {
            String pausedBlocks = snapshot.targetBlock > 0
                    ? app.getString(R.string.notification_sync_value_block_pair,
                            formatBlockHeight(snapshot.currentBlock),
                            formatBlockHeight(snapshot.targetBlock))
                    : formatBlockHeight(snapshot.currentBlock);
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_progress_blocks,
                    snapshot.percent, pausedBlocks));
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_chain_remaining,
                    formatBlockHeight(snapshot.bestChainHeight),
                    formatBlockHeight(snapshot.targetBlock > 0
                            ? Math.max(0, snapshot.targetBlock - snapshot.currentBlock) : 0)));

            String peerValue = app.getString(R.string.notification_sync_value_peers,
                    snapshot.connectedPeers, snapshot.pendingPeers);
            String pingValue = snapshot.averagePeerPingMillis < 0L ? unknown
                    : app.getString(R.string.notification_sync_value_ping,
                            snapshot.averagePeerPingMillis);
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_peers_ping, peerValue, pingValue));

            String blockRate = Float.isNaN(snapshot.blocksPerSecond)
                    || Float.isInfinite(snapshot.blocksPerSecond) ? unknown
                    : app.getString(R.string.notification_sync_value_block_rate,
                            String.format(Locale.getDefault(), "%.2f", snapshot.blocksPerSecond));
            String traffic = (Float.isNaN(snapshot.downloadKiBPerSecond)
                    || Float.isNaN(snapshot.uploadKiBPerSecond)) ? unknown
                    : app.getString(R.string.notification_sync_value_traffic,
                            formatKiBRate(snapshot.downloadKiBPerSecond),
                            formatKiBRate(snapshot.uploadKiBPerSecond));
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_speed, blockRate));
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_app_traffic, traffic));

            String lastBlock = snapshot.bestBlockTimeSeconds <= 0L ? unknown
                    : DateFormat.getTimeFormat(app).format(
                            new Date(snapshot.bestBlockTimeSeconds * 1000L));
            appendNotificationDetail(pausedExpandedDetails, app.getString(
                    R.string.notification_sync_detail_elapsed_updated,
                    lastBlock, formatElapsed(snapshot.elapsedSeconds)));
        }
        NotificationCompat.BigTextStyle expanded = new NotificationCompat.BigTextStyle()
                .setBigContentTitle(title)
                .bigText(pausedExpandedDetails.toString());

        PendingIntent continueIntent = syncActivityPendingIntent(app);
        Notification notification = new NotificationCompat.Builder(app, PAUSED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_bitcoin_notification)
                .setContentTitle(title)
                .setContentText(pausedCompactContent)
                .setStyle(expanded)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setOnlyAlertOnce(true)
                .setDefaults(0)
                .setAutoCancel(true)
                .setOngoing(false)
                .setProgress(100, Math.max(0, Math.min(100, pausedPercent)), false)
                .setWhen(System.currentTimeMillis())
                .setShowWhen(true)
                .setContentIntent(continueIntent)
                .addAction(new NotificationCompat.Action.Builder(
                        R.drawable.ic_menu_sync_24dp,
                        app.getString(R.string.notification_sync_action_continue),
                        continueIntent).build())
                .build();
        manager.notify(PAUSED_NOTIFICATION_ID, notification);
    }

    private void createNotificationChannels() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        NotificationChannel syncChannel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_sync),
                NotificationManager.IMPORTANCE_LOW);
        syncChannel.setDescription(
                getString(R.string.notification_channel_sync_description));
        manager.createNotificationChannel(syncChannel);

        NotificationChannel pausedChannel = new NotificationChannel(
                PAUSED_CHANNEL_ID,
                getString(R.string.notification_channel_sync_paused),
                NotificationManager.IMPORTANCE_DEFAULT);
        pausedChannel.setDescription(
                getString(R.string.notification_channel_sync_paused_description));
        pausedChannel.setSound(null, null);
        pausedChannel.enableVibration(false);
        manager.createNotificationChannel(pausedChannel);

        NotificationChannel transactionChannel = new NotificationChannel(
                TRANSACTION_CHANNEL_ID,
                getString(R.string.notification_channel_transactions),
                NotificationManager.IMPORTANCE_DEFAULT);
        transactionChannel.setDescription(
                getString(R.string.notification_channel_transactions_description));
        manager.createNotificationChannel(transactionChannel);
    }

    /**
     * Android 15+ enforces a rolling six-hour quota for dataSync foreground
     * services while the app is in the background. Stop immediately when the
     * system reports the timeout; cleanup is performed by onDestroy().
     */
    @Override
    public void onTimeout(int startId, int foregroundServiceType) {
        // Persist the reason before requesting termination so the UI can distinguish
        // an Android quota timeout from a network outage or a regular service stop.
        // The last detailed snapshot is refreshed once per second. Do not query
        // WalletAppKit here: timeout callbacks have a strict stop deadline.
        SyncServiceStateStore.markTimedOut(this);
        serviceRunning = false;
        serviceStartPending = false;
        serviceStopInProgress = true;
        // Android gives a dataSync foreground service only a few seconds to stop.
        // This service can receive multiple start requests (MainActivity, SyncActivity,
        // NetworkActivity and boot recovery), so stopSelf(startId) may refuse to stop
        // when a newer startId exists. Stop the service unconditionally and immediately;
        // onDestroy() performs best-effort asynchronous WalletAppKit and resource cleanup.
        stopForeground(Service.STOP_FOREGROUND_REMOVE);
        stopSelf();
        // A separate non-foreground notification survives removal of the FGS
        // notification and gives the user a direct way back to the Sync screen.
        showPausedSyncNotification(this);
    }

    private void captureLastKnownSyncSnapshot() {
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active == null) return;
        long now = System.currentTimeMillis();
        long startedAt = serviceStartedAtMillis;
        SyncServiceStateStore.saveSyncSnapshot(this,
                active.getSyncPercent(), active.getCurrentBlock(), active.getNetworkBlock(),
                active.getBestChainHeight(), active.getConnectedPeerCount(),
                active.getPendingPeerCount(), lastNotificationSyncing,
                isInternetAvailable(this), (float) active.getSyncBlocksPerSecond(),
                notificationDownloadKiBPerSecond, notificationUploadKiBPerSecond,
                active.getAveragePeerPingMs(), active.getBestChainTimeSeconds(),
                startedAt <= 0L ? 0L : Math.max(0L, (now - startedAt) / 1000L), now);
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Do not stop the service when the wallet task is removed from Recents.
        // START_STICKY keeps the sync engine alive/restartable independently of the UI task.
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        serviceDestroyed = true;
        serviceRunning = false;
        serviceStartPending = false;
        serviceStopInProgress = true;
        boolean timedOut = SyncServiceStateStore.REASON_TIMEOUT.equals(
                SyncServiceStateStore.getLastStopReason(this));
        if (!timedOut) {
            captureLastKnownSyncSnapshot();
        }
        SyncServiceStateStore.markServiceStopped(this);
        if (!timedOut) {
            showPausedSyncNotification(this);
        }
        if (activeService == this) activeService = null;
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
        serviceStopInProgress = false;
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
