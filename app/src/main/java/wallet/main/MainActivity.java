package wallet.main;

import android.annotation.SuppressLint;
import wallet.forwarding.ForwardingServiceActivity;
import wallet.widget.BalanceWidgetProvider;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import android.os.Bundle;
import android.os.Build;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.appcompat.widget.Toolbar;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.util.ArrayList;
import java.util.List;

import wallet.Constants;
import wallet.model.TransactionItem;
import wallet.model.BalanceHistoryPoint;
import wallet.qr.QrCodeGenerator;
import wallet.qr.ReceiveQrDialog;
import wallet.request.RequestCoinsActivity;
import wallet.transaction.TransactionAdapter;
import wallet.storage.WalletFileMigration;
import wallet.ui.TextViewUtils;
import wallet.ui.WalletSelectorAdapter;
import wallet.ui.BaseActivity;
import wallet.sync.BitcoinSyncService;
import wallet.settings.CurrencyUnitActivity;
import wallet.ui.LocalizedErrors;
import wallet.util.MoneyFormatter;
import wallet.network.NetworkActivity;
import wallet.network.NetworkConfig;
import wallet.nfc.NfcCopyActivity;
import wallet.nfc.NfcReaderActivity;
import wallet.nfc.NfcSecurityActivity;
import wallet.nfc.NfcWriteActivity;
import wallet.paperwallet.PaperWalletActivity;
import wallet.sync.SyncActivity;
import wallet.importwallet.WalletImportWifActivity;
import wallet.core.WalletSelection;
import wallet.watchonly.WatchOnlyWalletActivity;
import wallet.watchonly.AccountXpubStore;
import wallet.report.CrashReporter;
import wallet.report.ReportIssueActivity;

/** Main wallet screen. UI structure lives in XML; this class handles wallet events. */
public class MainActivity extends BaseActivity
        implements MainActivityContract.MainActivityView {

    public static final String EXTRA_SHOW_TRANSACTIONS = "wallet.main.show_transactions";

    public static final String ACTION_SHOW_WIDGET_QR =
            "wallet.widget.action.SHOW_QR";
    public static final String EXTRA_WIDGET_QR_ADDRESS =
            "wallet.widget.extra.QR_ADDRESS";
    private static final String ACTION_SHORTCUT_SCAN =
            "wallet.main.action.SHORTCUT_SCAN";
    private static final String ACTION_SHORTCUT_REQUEST =
            "wallet.main.action.SHORTCUT_REQUEST";

    private final ActivityResultLauncher<ScanOptions> barcodeLauncher =
            registerForActivityResult(new ScanContract(), result -> {
                if (!TextUtils.isEmpty(result.getContents())) {
                    handleScannedAddress(result.getContents());
                }
            });

    private final ActivityResultLauncher<Intent> addressBookLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    String selectedAddress = result.getData().getStringExtra(
                            wallet.contacts.AddressBookActivity.EXTRA_SELECTED_ADDRESS);
                    if (!TextUtils.isEmpty(selectedAddress)) {
                        Intent send = new Intent(this, wallet.send.SendActivity.class);
                        send.putExtra(wallet.send.SendActivity.EXTRA_RECIPIENT, selectedAddress);
                        startActivity(send);
                    }
                }
            });

    private final ActivityResultLauncher<String> transactionExportLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), uri -> {
                if (uri != null) {
                    exportTransactionsTo(uri);
                }
            });

    private static final String STATE_TRANSACTION_FILTER = "transaction_filter";
    private static final String STATE_TRANSACTION_LIMIT = "transaction_limit";
    private static final String STATE_BALANCE_HISTORY_RANGE = "balance_history_range";
    private static final String MAIN_SCREEN_PREFERENCES = "main_screen_preferences";
    private static final String PREF_TRANSACTION_FILTER = "transaction_filter";
    private static final String PREF_BALANCE_HISTORY_RANGE = "balance_history_range";
    private static final int FILTER_ALL = 0;
    private static final int FILTER_SENT = 1;
    private static final int FILTER_RECEIVED = 2;

    private MainActivityContract.MainActivityPresenter presenter;
    private boolean presenterRecoveryScheduled;
    private boolean mainScreenResumed;
    private androidx.core.widget.NestedScrollView transactionsScroll;

    private View startupSplash;
    private View walletMainContent;
    private Toolbar toolbar;
    private LinearLayout walletLoadingStatus;
    private android.widget.ProgressBar walletLoadingProgress;
    private TextView walletLoadingText;
    private SwipeRefreshLayout swipeRefresh;
    private TextView balanceText;
    private TextView availableBalanceText;
    private TextView pendingBalanceText;
    private TextView networkBadge;
    private TextView addressText;
    private ImageView copyAddress;
    private ImageView receiveQr;
    private String lastReceiveQrAddress;
    private int receiveQrGeneration;
    private ImageButton walletSelectorButton;
    private TextView walletTypeText;
    private BalanceHistoryChartView balanceHistoryChart;
    private RadioGroup balanceHistoryRanges;
    private int balanceHistoryRange = BalanceHistoryChartView.RANGE_1_YEAR;

    private final List<TransactionItem> allTransactions = new ArrayList<>();
    private final List<TransactionItem> filteredTransactions = new ArrayList<>();

    private TransactionAdapter transactionAdapter;
    private TextView transactionsEmpty;
    private TextView transactionsCount;
    private ImageButton transactionsExpand;
    private android.widget.Button transactionsExport;
    private RadioGroup transactionFilters;
    private int transactionFilter = FILTER_ALL;
    /** -1 means all matching transactions. */
    private int transactionLimit = -1;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        requestNotificationPermissionIfNeeded();

        android.content.SharedPreferences screenPreferences = getSharedPreferences(
                MAIN_SCREEN_PREFERENCES, MODE_PRIVATE);
        transactionFilter = screenPreferences.getInt(PREF_TRANSACTION_FILTER, FILTER_ALL);
        balanceHistoryRange = screenPreferences.getInt(PREF_BALANCE_HISTORY_RANGE,
                BalanceHistoryChartView.RANGE_1_YEAR);
        if (state != null) {
            transactionFilter = state.getInt(STATE_TRANSACTION_FILTER, transactionFilter);
            transactionLimit = state.getInt(STATE_TRANSACTION_LIMIT, -1);
            balanceHistoryRange = state.getInt(STATE_BALANCE_HISTORY_RANGE,
                    balanceHistoryRange);
        }
        transactionFilter = normalizeTransactionFilter(transactionFilter);
        balanceHistoryRange = normalizeBalanceHistoryRange(balanceHistoryRange);

        bindViews();
        setupToolbar();
        updateNetworkBadge();
        setupTransactionList();
        setupTransactionFilters();
        setupBalanceHistory();
        setupActions();
        showStartupSplash();
        initPresenter();
        handleWidgetQrIntent(getIntent());
        handleShortcutIntent(getIntent());
        handleLandscapeNavigationIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleWidgetQrIntent(intent);
        handleShortcutIntent(intent);
        handleLandscapeNavigationIntent(intent);
        refreshLandscapeWalletNavigation();
        if (BitcoinSyncService.ACTION_CONTINUE_SYNC.equals(intent.getAction())) {
            ensurePresenterAndSyncService();
        }
    }

    private void handleLandscapeNavigationIntent(Intent intent) {
        if (getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE
                || intent == null) {
            return;
        }
        if (intent.getBooleanExtra(EXTRA_SHOW_TRANSACTIONS, false)) {
            showTransactionsFromNavigation();
        } else {
            showOverviewFromNavigation();
        }
    }

    public void showTransactionsFromNavigation() {
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            View summary = findViewById(R.id.landscapeOverviewSummaryScroll);
            if (summary != null) {
                summary.setVisibility(View.GONE);
            }
        }
        if (transactionsScroll != null) {
            transactionsScroll.post(() -> {
                transactionsScroll.scrollTo(0, 0);
                transactionsScroll.requestFocus();
            });
        }
    }

    public void showOverviewFromNavigation() {
        View summary = findViewById(R.id.landscapeOverviewSummaryScroll);
        if (summary instanceof android.widget.ScrollView) {
            summary.setVisibility(View.VISIBLE);
            summary.post(() -> ((android.widget.ScrollView) summary).smoothScrollTo(0, 0));
        }
    }

    private void handleShortcutIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        intent.setAction(null);
        if (ACTION_SHORTCUT_SCAN.equals(action)) {
            getWindow().getDecorView().postDelayed(this::openScanner, 950L);
        } else if (ACTION_SHORTCUT_REQUEST.equals(action)) {
            getWindow().getDecorView().postDelayed(
                    () -> startActivity(new Intent(this, RequestCoinsActivity.class)), 950L);
        }
    }

    private void handleWidgetQrIntent(Intent intent) {
        if (intent == null || !ACTION_SHOW_WIDGET_QR.equals(intent.getAction())) {
            return;
        }
        final String address = intent.getStringExtra(EXTRA_WIDGET_QR_ADDRESS);
        intent.setAction(null);
        if (TextUtils.isEmpty(address)) {
            return;
        }
        getWindow().getDecorView().postDelayed(
                () -> ReceiveQrDialog.show(this, address),
                950L);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    4101);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        mainScreenResumed = true;

        // Apply transaction changes accumulated while the detail screen covered
        // this Activity. Keep RecyclerView child mutations on the resumed screen.
        if (transactionAdapter != null) {
            applyTransactionFilter();
        }

        // Resume only after the previous WalletAppKit has fully stopped. Android
        // may have ended the dataSync service at its background execution quota.
        ensurePresenterAndSyncService();

        // WalletSelection is shared with SendActivity. Refresh the Main screen
        // when returning from Send so a selection made there is reflected here.
        updateNetworkBadge();
        // Rebind cached transaction amounts with the currently selected display unit.
        // This is a presentation-only update; transaction history is not reloaded for unit changes.
        if (transactionAdapter != null) {
            transactionAdapter.refreshDisplay();
        }
        if (balanceHistoryChart != null) {
            balanceHistoryChart.refreshDisplayUnit();
        }
        if (presenter != null) {
            presenter.refresh();
        }

        maybePromptForPreviousCrash();
    }

    private void maybePromptForPreviousCrash() {
        if (!CrashReporter.shouldPrompt(this) || isFinishing() || isDestroyed()) {
            return;
        }
        CrashReporter.markPromptShown(this);
        new AlertDialog.Builder(this)
                .setTitle(R.string.report_crash_prompt_title)
                .setMessage(R.string.report_crash_prompt_message)
                .setPositiveButton(R.string.report_crash_prompt_review, (dialog, which) ->
                        startActivity(new Intent(this, ReportIssueActivity.class)))
                .setNegativeButton(R.string.report_crash_prompt_later, null)
                .show();
    }

    private void bindViews() {
        startupSplash = findViewById(R.id.startupSplash);
        walletMainContent = findViewById(R.id.walletMainContent);
        toolbar = findViewById(R.id.toolbar);
        walletLoadingStatus = findViewById(R.id.walletLoadingStatus);
        walletLoadingProgress = findViewById(R.id.walletLoadingProgress);
        walletLoadingText = findViewById(R.id.walletLoadingText);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        balanceText = findViewById(R.id.balanceText);
        availableBalanceText = findViewById(R.id.availableBalanceText);
        pendingBalanceText = findViewById(R.id.pendingBalanceText);
        networkBadge = findViewById(R.id.networkBadge);
        addressText = findViewById(R.id.addressText);
        TextViewUtils.configureSelectableMiddleEllipsis(addressText);
        copyAddress = findViewById(R.id.copyAddress);
        receiveQr = findViewById(R.id.receiveQr);
        walletSelectorButton = findViewById(R.id.walletSelectorButton);
        walletTypeText = findViewById(R.id.walletTypeText);
        balanceHistoryChart = findViewById(R.id.balanceHistoryChart);
        balanceHistoryRanges = findViewById(R.id.balanceHistoryRanges);
    }

    private void updateNetworkBadge() {
        if (networkBadge == null) {
            return;
        }
        org.bitcoinj.base.BitcoinNetwork network = NetworkConfig.get(this);
        networkBadge.setText(network == org.bitcoinj.base.BitcoinNetwork.SIGNET
                ? R.string.network_badge_signet
                : R.string.network_badge_mainnet);
    }

    private void setupToolbar() {
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.wallet_title);
        }
    }

    private void setupTransactionList() {
        transactionsScroll = findViewById(R.id.transactionsScroll);
        RecyclerView list = findViewById(R.id.transactionsList);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setNestedScrollingEnabled(false);
        // A NestedScrollView must not retain focus on a RecyclerView item that
        // DiffUtil may recycle after this screen is covered by another Activity.
        list.setPreserveFocusAfterLayout(false);
        transactionAdapter = new TransactionAdapter(filteredTransactions);
        list.setAdapter(transactionAdapter);
        transactionsEmpty = findViewById(R.id.transactionsEmpty);
        transactionsCount = findViewById(R.id.transactionsCount);
        transactionsExpand = findViewById(R.id.transactionsExpand);
        transactionsExport = findViewById(R.id.transactionsExport);
    }

    private void setupTransactionFilters() {
        transactionFilters = findViewById(R.id.transactionFilters);
        transactionFilters.setOnCheckedChangeListener((group, checkedId) -> {
            if (checkedId == R.id.filterSent) {
                selectTransactionFilter(FILTER_SENT);
            } else if (checkedId == R.id.filterReceived) {
                selectTransactionFilter(FILTER_RECEIVED);
            } else {
                selectTransactionFilter(FILTER_ALL);
            }
        });
        updateTransactionFilter();
        updateTransactionLimitLabel();
        transactionsExpand.setOnClickListener(v -> showTransactionLimitDialog());
        transactionsExport.setOnClickListener(v -> exportTransactions());
    }

    private void setupBalanceHistory() {
        int checkedId;
        switch (balanceHistoryRange) {
            case BalanceHistoryChartView.RANGE_1_DAY:
                checkedId = R.id.balanceRange1d;
                break;
            case BalanceHistoryChartView.RANGE_7_DAYS:
                checkedId = R.id.balanceRange7d;
                break;
            case BalanceHistoryChartView.RANGE_1_MONTH:
                checkedId = R.id.balanceRange1m;
                break;
            case BalanceHistoryChartView.RANGE_3_MONTHS:
                checkedId = R.id.balanceRange3m;
                break;
            case BalanceHistoryChartView.RANGE_6_MONTHS:
                checkedId = R.id.balanceRange6m;
                break;
            case BalanceHistoryChartView.RANGE_ALL:
                checkedId = R.id.balanceRangeAll;
                break;
            case BalanceHistoryChartView.RANGE_1_YEAR:
            default:
                balanceHistoryRange = BalanceHistoryChartView.RANGE_1_YEAR;
                checkedId = R.id.balanceRange1y;
                break;
        }
        balanceHistoryRanges.check(checkedId);
        styleBalanceHistoryRangeButtons(checkedId);
        balanceHistoryChart.setRange(balanceHistoryRange);
        balanceHistoryRanges.setOnCheckedChangeListener((group, selectedId) -> {
            if (selectedId == R.id.balanceRange1d) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_1_DAY;
            } else if (selectedId == R.id.balanceRange7d) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_7_DAYS;
            } else if (selectedId == R.id.balanceRange1m) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_1_MONTH;
            } else if (selectedId == R.id.balanceRange3m) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_3_MONTHS;
            } else if (selectedId == R.id.balanceRange6m) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_6_MONTHS;
            } else if (selectedId == R.id.balanceRange1y) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_1_YEAR;
            } else if (selectedId == R.id.balanceRangeAll) {
                balanceHistoryRange = BalanceHistoryChartView.RANGE_ALL;
            }
            styleBalanceHistoryRangeButtons(selectedId);
            balanceHistoryChart.setRange(balanceHistoryRange);
            saveMainScreenPreferences();
        });
    }

    private void styleBalanceHistoryRangeButtons(int selectedId) {
        if (balanceHistoryRanges == null) return;
        for (int i = 0; i < balanceHistoryRanges.getChildCount(); i++) {
            View child = balanceHistoryRanges.getChildAt(i);
            if (child instanceof Button) {
                applyChoiceButtonState((Button) child, child.getId() == selectedId);
            }
        }
    }

    private void selectTransactionFilter(int selectedFilter) {
        transactionFilter = normalizeTransactionFilter(selectedFilter);
        applyTransactionFilter();
        saveMainScreenPreferences();
    }

    private int normalizeTransactionFilter(int value) {
        return value == FILTER_SENT || value == FILTER_RECEIVED ? value : FILTER_ALL;
    }

    private int normalizeBalanceHistoryRange(int value) {
        switch (value) {
            case BalanceHistoryChartView.RANGE_1_DAY:
            case BalanceHistoryChartView.RANGE_7_DAYS:
            case BalanceHistoryChartView.RANGE_1_MONTH:
            case BalanceHistoryChartView.RANGE_3_MONTHS:
            case BalanceHistoryChartView.RANGE_6_MONTHS:
            case BalanceHistoryChartView.RANGE_1_YEAR:
            case BalanceHistoryChartView.RANGE_ALL:
                return value;
            default:
                return BalanceHistoryChartView.RANGE_1_YEAR;
        }
    }

    private void saveMainScreenPreferences() {
        getSharedPreferences(MAIN_SCREEN_PREFERENCES, MODE_PRIVATE)
                .edit()
                .putInt(PREF_TRANSACTION_FILTER, transactionFilter)
                .putInt(PREF_BALANCE_HISTORY_RANGE, balanceHistoryRange)
                .apply();
    }

    private void updateTransactionFilter() {
        int checkedId;
        if (transactionFilter == FILTER_SENT) {
            checkedId = R.id.filterSent;
        } else if (transactionFilter == FILTER_RECEIVED) {
            checkedId = R.id.filterReceived;
        } else {
            checkedId = R.id.filterAll;
        }
        transactionFilters.check(checkedId);
    }

    private void applyTransactionFilter() {
        filteredTransactions.clear();
        String sent = getString(R.string.transaction_sent);
        String received = getString(R.string.transaction_received);

        int sentCount = 0;
        int receivedCount = 0;
        int otherCount = 0;
        for (TransactionItem item : allTransactions) {
            boolean include = transactionFilter == FILTER_ALL
                    || (transactionFilter == FILTER_SENT && sent.equals(item.type))
                    || (transactionFilter == FILTER_RECEIVED && received.equals(item.type));
            if (!include) {
                continue;
            }

            if (transactionLimit >= 0) {
                if (sent.equals(item.type)) {
                    if (sentCount >= transactionLimit) continue;
                    sentCount++;
                } else if (received.equals(item.type)) {
                    if (receivedCount >= transactionLimit) continue;
                    receivedCount++;
                } else {
                    if (transactionFilter == FILTER_ALL && otherCount >= transactionLimit) continue;
                    otherCount++;
                }
            }
            filteredTransactions.add(item);
        }

        if (!mainScreenResumed) {
            return;
        }
        transactionAdapter.refreshItems();
        transactionsEmpty.setVisibility(
                filteredTransactions.isEmpty() ? View.VISIBLE : View.GONE);
        updateTransactionLimitLabel();
    }

    private void updateTransactionLimitLabel() {
        if (transactionsCount == null) {
            return;
        }
        String filterLabel;
        if (transactionFilter == FILTER_SENT) {
            filterLabel = getString(R.string.filter_sent);
        } else if (transactionFilter == FILTER_RECEIVED) {
            filterLabel = getString(R.string.filter_received);
        } else {
            filterLabel = getString(R.string.filter_all);
        }
        String countLabel = transactionLimit < 0
                ? getString(R.string.transaction_limit_all)
                : getString(R.string.transaction_limit_per_type, transactionLimit);
        transactionsCount.setText(getString(
                R.string.transactions_summary,
                filterLabel,
                countLabel,
                filteredTransactions.size(),
                allTransactions.size()));
    }

    private void showTransactionLimitDialog() {
        final String[] labels = getResources().getStringArray(R.array.transaction_limit_options);
        final int[] values = {-1, 10, 20, 30, 50, 100};
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == transactionLimit) {
                checked = i;
                break;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.transaction_limit_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    transactionLimit = values[which];
                    applyTransactionFilter();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void setupActions() {

        swipeRefresh.setOnRefreshListener(() -> {
            if (presenter != null) {
                displayWalletLoading(getString(R.string.wallet_status_loading_data), true);
                presenter.refresh();
            } else {
                swipeRefresh.setRefreshing(false);
            }
        });

        copyAddress.setOnClickListener(v -> copyAddress());
        addressText.setOnClickListener(v -> showAddressTools());
        receiveQr.setOnClickListener(v -> showReceiveQr());
        walletSelectorButton.setOnClickListener(v -> showWalletSelector());
    }

    private void initPresenter() {
        if (NetworkConfig.get(this) == org.bitcoinj.base.BitcoinNetwork.MAINNET) {
            WalletFileMigration.migrate(this, Constants.WALLET_NAME);
        }

        ensurePresenterAndSyncService();
    }

    private void ensurePresenterAndSyncService() {
        MainActivityPresenter active = MainActivityPresenter.getActivePresenter();
        if (active != null) {
            presenter = active;
            presenter.attachView(this);
            presenter.subscribe();
            BitcoinSyncService.start(this);
            return;
        }

        if (presenterRecoveryScheduled) {
            return;
        }
        presenterRecoveryScheduled = true;
        MainActivityPresenter.afterPresenterShutdown(() -> runOnUiThread(() -> {
            presenterRecoveryScheduled = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }

            MainActivityPresenter current = MainActivityPresenter.getActivePresenter();
            if (current == null) {
                try {
                    presenter = new MainActivityPresenter(this);
                } catch (IllegalStateException lifecycleRace) {
                    // A concurrent service/activity callback owns the new session.
                    current = MainActivityPresenter.getActivePresenter();
                    if (current == null) {
                        return;
                    }
                    presenter = current;
                    current.attachView(this);
                }
            } else {
                presenter = current;
                current.attachView(this);
            }
            if (presenter != null) {
                presenter.subscribe();
                BitcoinSyncService.start(this);
            }
        }));
    }

    @Override
    @SuppressLint("RestrictedApi")
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);

        if (menu instanceof MenuBuilder) {
            ((MenuBuilder) menu).setOptionalIconsVisible(true);
        }

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int itemId = item.getItemId();
        if (itemId == R.id.menuScan) {
            openScanner();
            return true;
        } else if (itemId == R.id.menuSend) {
            startActivity(new Intent(this, wallet.send.SendActivity.class));
            return true;
        } else if (itemId == R.id.menuRequestCoins) {
            startActivity(new Intent(this, RequestCoinsActivity.class));
            return true;
        } else if (itemId == R.id.menuSecurity) {
            startActivity(new Intent(this, wallet.security.SecurityActivity.class));
            return true;
        } else if (itemId == R.id.menuAddressBook) {
            addressBookLauncher.launch(
                    new Intent(this, wallet.contacts.AddressBookActivity.class));
            return true;
        } else if (itemId == R.id.menuImportWif) {
            startActivity(new Intent(this, wallet.importwallet.WalletImportWifActivity.class));
            return true;
        } else if (itemId == R.id.menuWatchOnlyWallet) {
            startActivity(new Intent(this, wallet.watchonly.WatchOnlyWalletActivity.class));
            return true;
        } else if (itemId == R.id.menuPaperWallet) {
            startActivity(new Intent(this, wallet.paperwallet.PaperWalletActivity.class));
            return true;
        } else if (itemId == R.id.menuSignVerifyMessage) {
            startActivity(new Intent(this, wallet.security.SignVerifyMessageActivity.class));
            return true;
        } else if (itemId == R.id.menuCalculator) {
            startActivity(new Intent(this, wallet.tools.CalculatorActivity.class));
            return true;
        } else if (itemId == R.id.menuExpenseManager) {
            startActivity(new Intent(this, wallet.tools.ExpenseManagerActivity.class));
            return true;
        } else if (itemId == R.id.menuNotepad) {
            startActivity(new Intent(this, wallet.notepad.NotepadActivity.class));
            return true;
        } else if (itemId == R.id.menuBrowser) {
            startActivity(new Intent(this, wallet.browser.BrowserActivity.class));
            return true;
        } else if (itemId == R.id.menuGameTetris) {
            startActivity(new Intent(this, wallet.games.TetrisActivity.class));
            return true;
        } else if (itemId == R.id.menuGameSnake) {
            startActivity(new Intent(this, wallet.games.SnakeActivity.class));
            return true;
        } else if (itemId == R.id.menuQrScan) {
            startActivity(new Intent(this, wallet.qr.QrScanActivity.class));
            return true;
        } else if (itemId == R.id.menuQrGenerate) {
            startActivity(new Intent(this, wallet.qr.QrGenerateActivity.class));
            return true;
        } else if (itemId == R.id.menuQrHistory) {
            startActivity(new Intent(this, wallet.qr.QrHistoryActivity.class));
            return true;
        } else if (itemId == R.id.menuNfcReader) {
            startActivity(new Intent(this, wallet.nfc.NfcReaderActivity.class));
            return true;
        } else if (itemId == R.id.menuNfcWriter) {
            startActivity(new Intent(this, wallet.nfc.NfcWriteActivity.class));
            return true;
        } else if (itemId == R.id.menuNfcCopy) {
            startActivity(new Intent(this, wallet.nfc.NfcCopyActivity.class));
            return true;
        } else if (itemId == R.id.menuNfcSecurity) {
            startActivity(new Intent(this, wallet.nfc.NfcSecurityActivity.class));
            return true;
        } else if (itemId == R.id.menuReportIssue) {
            startActivity(new Intent(this, ReportIssueActivity.class));
            return true;
        } else if (itemId == R.id.menuAbout) {
            startActivity(new Intent(this, wallet.about.AboutActivity.class));
            return true;
        } else if (itemId == R.id.menuForwardingService) {
            startActivity(new Intent(this, wallet.forwarding.ForwardingServiceActivity.class));
            return true;
        } else if (itemId == R.id.menuBluetoothMerchant) {
            startActivity(new Intent(this, wallet.settings.BluetoothMerchantSettingsActivity.class));
            return true;
        } else if (itemId == R.id.menuNetwork) {
            startActivity(new Intent(this, wallet.network.NetworkActivity.class));
            return true;
        } else if (itemId == R.id.menuCurrencyUnit) {
            startActivity(new Intent(this, wallet.settings.CurrencyUnitActivity.class));
            return true;
        } else if (itemId == R.id.menuSync) {
            startActivity(new Intent(this, wallet.sync.SyncActivity.class));
            return true;
        } else if (itemId == R.id.menuDeviceMonitor) {
            startActivity(new Intent(this, wallet.device.DeviceMonitorActivity.class));
            return true;
        } else if (itemId == R.id.menuAppUpdate) {
            startActivity(new Intent(this, wallet.settings.AppUpdateActivity.class));
            return true;
        } else if (itemId == R.id.menuBackupRecovery) {
            startActivity(new Intent(this, wallet.backup.BackupRecoveryActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void openScanner() {
        ScanOptions options = new ScanOptions()
                .setPrompt(getString(R.string.scan_bitcoin_address));
        barcodeLauncher.launch(options);
    }

    private void handleScannedAddress(String value) {
        if (TextUtils.isEmpty(value)) return;
        String scanned = value.trim();
        Intent send = new Intent(this, wallet.send.SendActivity.class);
        if (scanned.regionMatches(true, 0, Constants.BITCOIN_URI_SCHEME, 0,
                Constants.BITCOIN_URI_SCHEME.length())) {
            send.setAction(Intent.ACTION_VIEW);
            send.setData(android.net.Uri.parse(scanned));
        } else {
            send.putExtra(wallet.send.SendActivity.EXTRA_RECIPIENT, scanned);
        }
        startActivity(send);
    }

    private void copyAddress() {
        String address = addressText.getText().toString().trim();
        if (TextUtils.isEmpty(address) || address.equals(getString(R.string.loading))) {
            showToastMessage(getString(R.string.wallet_address_missing));
            return;
        }

        ClipboardManager clipboard =
                (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(
                getString(R.string.bitcoin_address_clip_label), address));
        showToastMessage(getString(R.string.address_copied));
    }

    private void exportTransactions() {
        if (allTransactions.isEmpty()) {
            showToastMessage(getString(R.string.no_transactions_to_export));
            return;
        }
        transactionExportLauncher.launch(getString(R.string.export_transactions_default_filename));
    }

    private void showAddressTools() {
        String address = addressText.getText().toString().trim();
        if (TextUtils.isEmpty(address) || address.equals(getString(R.string.loading))) {
            showToastMessage(getString(R.string.wallet_address_missing));
            return;
        }

        View content = getLayoutInflater().inflate(R.layout.dialog_address_tools, null);
        TextView type = content.findViewById(R.id.addressToolsType);
        TextView addressValue = content.findViewById(R.id.addressToolsAddress);
        TextViewUtils.setTextIfChanged(type, walletTypeText.getText());
        TextViewUtils.configureSelectableMiddleEllipsis(addressValue);
        TextViewUtils.setTextIfChanged(addressValue, address);

        new AlertDialog.Builder(this)
                .setTitle(R.string.address_tools_title)
                .setView(content)
                .setPositiveButton(R.string.copy_address, (dialog, which) -> copyAddress())
                .setNeutralButton(R.string.receive_qr_title, (dialog, which) -> showReceiveQr())
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void showWalletSelector() {
        final org.bitcoinj.wallet.Wallet wallet = MainActivityPresenter.getActiveWallet();
        if (wallet == null) {
            showToastMessage(getString(R.string.wallet_not_ready));
            return;
        }

        // Keep one dialog window alive for the whole operation. Its XML content
        // starts with the loading panel and changes to the wallet list in place.
        View selectorContent = getLayoutInflater().inflate(
                R.layout.dialog_wallet_selector, null);
        android.widget.ListView list = selectorContent.findViewById(R.id.walletSelectorList);
        View loadingPanel = selectorContent.findViewById(R.id.walletSelectorLoading);
        list.setVisibility(View.GONE);
        loadingPanel.setVisibility(View.VISIBLE);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.wallet_selector_title_network,
                        NetworkConfig.displayName(this,
                                AccountXpubStore.networkForWallet(wallet))))
                .setView(selectorContent)
                .setNegativeButton(R.string.close, null)
                .create();
        final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        dialog.setOnCancelListener(ignored -> cancelled.set(true));
        dialog.show();

        new Thread(() -> {
            java.util.List<WalletSelectorAdapter.Entry> entries;
            Exception failure = null;
            try {
                entries = WalletSelectorAdapter.loadEntries(this, wallet);
            } catch (Exception error) {
                entries = java.util.Collections.emptyList();
                failure = error;
            }
            final java.util.List<WalletSelectorAdapter.Entry> loadedEntries = entries;
            final Exception loadFailure = failure;
            runOnUiThread(() -> {
                if (cancelled.get() || !dialog.isShowing()) return;
                if (isFinishing() || isDestroyed()) {
                    dialog.dismiss();
                    return;
                }
                if (MainActivityPresenter.getActiveWallet() != wallet) {
                    dialog.dismiss();
                    return;
                }
                if (loadFailure != null) {
                    dialog.dismiss();
                    showToastMessage(getString(R.string.wallet_selector_failed,
                            LocalizedErrors.resolve(this, loadFailure)));
                    return;
                }

                populateWalletSelectorDialog(wallet, loadedEntries, list, dialog);
                loadingPanel.setVisibility(View.GONE);
                list.setVisibility(View.VISIBLE);
            });
        }, "wallet-selector-load").start();
    }

    private void populateWalletSelectorDialog(
            org.bitcoinj.wallet.Wallet wallet,
            java.util.List<WalletSelectorAdapter.Entry> entries,
            android.widget.ListView list,
            AlertDialog dialog) {
        String selectedWatch = WalletSelection.getSelectedWatchAddress(this);
        String selectedImported = WalletSelection.getSelectedImportedAddress(this);
        int checked = 0;
        for (int i = 1; i < entries.size(); i++) {
            WalletSelectorAdapter.Entry entry = entries.get(i);
            if ((entry.kind == WalletSelectorAdapter.KIND_IMPORTED
                    && entry.address != null && entry.address.equals(selectedImported))
                    || (entry.kind == WalletSelectorAdapter.KIND_WATCH
                    && entry.address != null && entry.address.equals(selectedWatch))) {
                checked = i;
                break;
            }
        }

        // Wallet selection is a row action; children must not steal the touch event.
        list.setItemsCanFocus(false);
        list.setChoiceMode(android.widget.ListView.CHOICE_MODE_SINGLE);
        WalletSelectorAdapter adapter = new WalletSelectorAdapter(this, wallet, entries,
                wallet.currentReceiveAddress().toString(), checked);
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, row, position, id) -> {
            WalletSelectorAdapter.Entry entry = adapter.getItem(position);
            if (entry.kind == WalletSelectorAdapter.KIND_GROUP) return;
            String previousWatch = WalletSelection.getSelectedWatchAddress(this);
            String previousImported = WalletSelection.getSelectedImportedAddress(this);
            boolean sameSelection = entry.kind == WalletSelectorAdapter.KIND_MAIN
                    ? previousWatch == null && previousImported == null
                    : entry.kind == WalletSelectorAdapter.KIND_IMPORTED
                    ? entry.address.equals(previousImported)
                    : entry.address.equals(previousWatch);
            if (sameSelection) {
                dialog.dismiss();
                return;
            }

            if (entry.kind == WalletSelectorAdapter.KIND_MAIN) WalletSelection.selectMain(this);
            else if (entry.kind == WalletSelectorAdapter.KIND_IMPORTED) {
                WalletSelection.selectImportedAddress(this, entry.address);
            } else {
                WalletSelection.selectWatchAddress(this, entry.address);
            }
            displayWalletLoading(getString(R.string.wallet_status_switching), true);
            BalanceWidgetProvider.requestRefresh(this);
            dialog.dismiss();
            if (presenter != null) {
                presenter.refresh();
            } else {
                displayWalletLoading(getString(R.string.wallet_status_load_failed), false);
            }
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static final long STARTUP_SPLASH_MAX_VISIBLE_MS = 12000L;

    private void showStartupSplash() {
        if (walletMainContent != null) {
            walletMainContent.setVisibility(View.GONE);
        }
        if (startupSplash == null) {
            if (walletMainContent != null) {
                walletMainContent.setVisibility(View.VISIBLE);
            }
            return;
        }
        startupSplash.setVisibility(View.VISIBLE);
        // Wallet startup normally completes this transition through the real
        // WalletAppKit-ready/failure callbacks. Keep a fail-safe for stalled startup.
        startupSplash.removeCallbacks(startupSplashTimeout);
        startupSplash.postDelayed(startupSplashTimeout, STARTUP_SPLASH_MAX_VISIBLE_MS);
    }

    private final Runnable startupSplashTimeout = this::hideStartupSplash;

    private void hideStartupSplash() {
        if (startupSplash != null) {
            startupSplash.removeCallbacks(startupSplashTimeout);
            startupSplash.setVisibility(View.GONE);
        }
        if (walletMainContent != null) {
            walletMainContent.setVisibility(View.VISIBLE);
        }
    }

    private void showReceiveQr() {
        String address = addressText.getText().toString().trim();
        if (TextUtils.isEmpty(address) || address.equals(getString(R.string.loading))) {
            showToastMessage(getString(R.string.wallet_address_missing));
            return;
        }

        ReceiveQrDialog.show(this, address);
    }

    @Override
    public void setPresenter(MainActivityContract.MainActivityPresenter presenter) {
        this.presenter = presenter;
    }

    @Override
    public void displayDownloadContent(boolean shown) {
        // Sync is a background service concern. The wallet screen remains visible.
    }

    @Override
    public void displayProgress(int percent) {
        // Sync progress is shown on the Sync page and in the system notification.
    }

    @Override
    public void displayPercentage(int percent) {
        // Sync progress is shown on the Sync page and in the system notification.
    }

    @Override
    public void displayWalletLoading(String message, boolean loading) {
        if (getString(R.string.wallet_status_loading_data).equals(message)
                || getString(R.string.wallet_status_load_failed).equals(message)) {
            // WalletAppKit is ready (sync may still be incomplete), or startup failed.
            // The existing walletLoadingProgress below continues to show sync/loading state.
            hideStartupSplash();
        }
        if (walletLoadingStatus == null || walletLoadingText == null
                || walletLoadingProgress == null) {
            return;
        }
        boolean visible = !TextUtils.isEmpty(message);
        walletLoadingStatus.setVisibility(visible ? View.VISIBLE : View.GONE);
        walletLoadingText.setText(visible ? message : "");
        walletLoadingProgress.setVisibility(visible && loading ? View.VISIBLE : View.GONE);
        if (!loading || !getString(R.string.wallet_status_switching).equals(message)) {
            walletSelectorButton.setEnabled(true);
        } else {
            // Only prevent repeated wallet-selection taps during a scope change;
            // the rest of the wallet UI remains available.
            walletSelectorButton.setEnabled(false);
        }
        if (!loading) {
            swipeRefresh.setRefreshing(false);
        }
    }

    @Override
    public boolean isWalletLoadingVisible() {
        return walletLoadingStatus != null
                && walletLoadingStatus.getVisibility() == View.VISIBLE;
    }

    @Override
    public void displayMyBalance(String balance) {
        balanceText.setText(balance);
        // Hide the startup overlay only after the wallet refresh has produced
        // actual wallet data. The existing walletLoadingProgress remains untouched.
        hideStartupSplash();
    }

    @Override
    public void displayBalanceState(String available, String pending) {
        availableBalanceText.setText(available);
        pendingBalanceText.setText(pending);
    }

    @Override
    public void displayWalletType(String type) {
        walletTypeText.setText(type);
    }

    @Override
    public void displayBalanceHistory(List<BalanceHistoryPoint> points,
                                      long historyStartTimeMillis,
                                      boolean available) {
        if (balanceHistoryChart != null) {
            balanceHistoryChart.setHistory(points, historyStartTimeMillis, available);
            balanceHistoryChart.setRange(balanceHistoryRange);
        }
    }

    @Override
    public void displayMyAddress(String address) {
        if (TextUtils.isEmpty(address)) {
            return;
        }

        TextViewUtils.setTextIfChanged(addressText, address);
        updateReceiveQr(address);

        if (swipeRefresh.isRefreshing()) {
            swipeRefresh.setRefreshing(false);
        }
    }

    private void updateReceiveQr(String address) {
        if (TextUtils.isEmpty(address) || receiveQr == null) {
            return;
        }
        if (address.equals(lastReceiveQrAddress)) {
            return;
        }

        lastReceiveQrAddress = address;
        final int generation = ++receiveQrGeneration;
        new Thread(() -> {
            try {
                final android.graphics.Bitmap qr = QrCodeGenerator.generate(address, 300);
                runOnUiThread(() -> {
                    if (!isFinishing() && generation == receiveQrGeneration) {
                        receiveQr.setImageBitmap(qr);
                    }
                });
            } catch (Exception ignored) {
                // QR display failure does not affect wallet operation.
            }
        }, "receive-qr-generator").start();
    }

    @Override
    public void displayTransactions(List<TransactionItem> transactions) {
        allTransactions.clear();
        if (transactions != null) {
            allTransactions.addAll(transactions);
        }
        applyTransactionFilter();
    }

    @Override
    public Context getActivityContext() {
        return this;
    }

    @Override
    public void showToastMessage(String message) {
        runOnUiThread(() ->
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
    }

    @Override
    public void showRestoreFailure(String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }


    private void exportTransactionsTo(android.net.Uri destination) {
        new Thread(() -> {
            try (java.io.OutputStream output = getContentResolver().openOutputStream(destination);
                 java.io.OutputStreamWriter writer = new java.io.OutputStreamWriter(output, java.nio.charset.StandardCharsets.UTF_8)) {
                if (output == null) throw new java.io.IOException(getString(R.string.export_destination_open_failed));
                writer.write(getString(R.string.export_transactions_csv_header));
                for (TransactionItem item : allTransactions) {
                    writer.write(csv(item.type));
                    writer.write(",");
                    // Export from the exact Coin value using the currently selected display unit.
                    // item.amount is a cached display string and may reflect an older unit choice.
                    writer.write(csv(MoneyFormatter.format(this, item.rawAmount)));
                    writer.write(",");
                    writer.write(csv(item.time));
                    writer.write(",");
                    writer.write(csv(item.confirmations));
                    writer.write(",");
                    writer.write(csv(item.state));
                    writer.write(",");
                    writer.write(csv(item.peers));
                    writer.write(",");
                    writer.write(csv(item.txid));
                    writer.write("\n");
                }
                writer.flush();
                runOnUiThread(() -> showToastMessage(getString(R.string.export_transactions_success)));
            } catch (Exception error) {
                runOnUiThread(() -> showToastMessage(getString(R.string.export_transactions_failed,
                        LocalizedErrors.resolve(this, error))));
            }
        }, "transaction-export").start();
    }

    private String csv(String value) {
        String safe = value == null ? "" : value.replace("\"", "\"\"");
        return "\"" + safe + "\"";
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putInt(STATE_TRANSACTION_FILTER, transactionFilter);
        outState.putInt(STATE_TRANSACTION_LIMIT, transactionLimit);
        outState.putInt(STATE_BALANCE_HISTORY_RANGE, balanceHistoryRange);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onPause() {
        mainScreenResumed = false;
        if (transactionsScroll != null) {
            transactionsScroll.clearFocus();
            RecyclerView list = transactionsScroll.findViewById(R.id.transactionsList);
            if (list != null) {
                list.clearFocus();
            }
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mainScreenResumed = false;
        super.onDestroy();
        if (presenter != null) {
            // The foreground sync service owns WalletAppKit. Destroying this
            // Activity must only detach the UI, not stop blockchain sync.
            presenter.detachView();
        }
    }
}
