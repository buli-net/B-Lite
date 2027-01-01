package wallet.watchonly;

import wallet.ui.LocalizedErrors;

import wallet.util.MoneyFormatter;
import wallet.ui.BaseActivity;

import android.os.Bundle;
import android.graphics.Bitmap;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import androidx.appcompat.widget.Toolbar;
import android.widget.TextView;
import android.widget.Toast;
import org.bitcoinj.core.NetworkParameters;
import org.bitcoinj.wallet.Wallet;
import wallet.main.MainActivityPresenter;
import wallet.core.WalletSelection;
import wallet.main.R;
import androidx.appcompat.app.AlertDialog;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import androidx.activity.result.ActivityResultLauncher;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import org.bitcoinj.base.Address;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.script.Script;
import org.bitcoinj.wallet.listeners.WalletChangeEventListener;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import wallet.ui.TextViewUtils;
import wallet.security.WalletSecurity;
import org.bitcoinj.crypto.AesKey;
import wallet.network.NetworkConfig;
import wallet.model.TransactionItem;
import wallet.transaction.TransactionMapper;
import wallet.transaction.TransactionDetailActivity;

public final class WatchOnlyWalletActivity extends BaseActivity {
    // Declared before ActivityResultLaunchers because their field-initializer callbacks
    // reference this input (Java rejects a forward reference here).
    private EditText accountXpubInput;

    private final ActivityResultLauncher<ScanOptions> barcodeLauncher =
            registerForActivityResult(new ScanContract(), result -> {
                if (!TextUtils.isEmpty(result.getContents())) {
                    EditText input = findViewById(R.id.watchAddressInput);
                    input.setText(result.getContents().trim());
                    input.setSelection(input.length());
                }
            });
    private final ActivityResultLauncher<ScanOptions> accountXpubBarcodeLauncher =
            registerForActivityResult(new ScanContract(), result -> {
                if (!TextUtils.isEmpty(result.getContents()) && accountXpubInput != null) {
                    String scannedKey = result.getContents().trim();
                    accountXpubInput.setText(scannedKey);
                    accountXpubInput.setSelection(accountXpubInput.length());
                }
            });
    private EditText watchAddressInput;
    private EditText watchDateInput;
    private Button addWatchAddressButton;
    private TextView watchedAddressEmpty;
    private Button deleteWatchedButton;
    private Button watchAddressLoadMoreButton;
    private Button accountXpubTransactionsMoreButton;
    private LinearLayout watchedAddressList;
    private TextView watchedBalanceSummary;
    private Spinner accountXpubFormat;
    private Spinner accountXpubAddressCountSpinner;
    private EditText accountXpubCustomAddressCountInput;
    private TextView accountXpubCount;
    private TextView accountXpubNetwork;
    private TextView accountXpubListEmpty;
    private LinearLayout accountXpubList;
    private Button importAccountXpubButton;
    private Button exportAccountXpubButton;
    private View accountXpubTransactionsPanel;
    private TextView accountXpubTransactionsEmpty;
    private LinearLayout accountXpubTransactionList;
    private String lastAccountXpubHistoryKey;
    private Wallet lastAccountHistoryWallet;
    private AccountHistorySnapshot lastAccountHistorySnapshot;
    private int maxVisibleWatchedAddresses = 60;
    private int maxVisibleAccountTransactions = 50;
    private WatchRefreshSnapshot lastWatchSnapshot;
    private final ExecutorService watchRefreshExecutor = Executors.newSingleThreadExecutor(r ->
            new Thread(r, "watch-only-refresh"));
    private final AtomicLong watchRefreshVersion = new AtomicLong();
    private final AtomicBoolean watchRefreshWorkerActive = new AtomicBoolean(false);
    private volatile Instant pendingAccountXpubRescanFrom;
    private boolean accountXpubRescanScheduled;
    private Wallet watchedWallet;
    private WalletChangeEventListener walletChangeListener;
    private final Set<Script> selectedWatchedScripts = new HashSet<>();
    private final Map<String, View> watchedRows = new HashMap<>();
    private final Map<String, TextView> watchedGroupHeaders = new java.util.LinkedHashMap<>();
    private MainActivityPresenter syncPresenter;
    private final android.os.Handler watchRefreshHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean watchRefreshQueued;
    private static final long WATCH_REFRESH_DEBOUNCE_MS = 500L;
    private final Runnable syncStateListener = () -> runOnUiThread(() -> {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        attachWalletListener();
        updateActiveNetworkLabel();
        updateAccountXpubCount();
        refreshAccountXpubList();
        scheduleWatchedRefresh();
        maybeStartPendingAccountXpubRescan();
    });

    private Wallet getWallet() {
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        if (presenter == null || !presenter.isWalletReady()) {
            return null;
        }
        // wallet() is acquired atomically with the WalletAppKit lifecycle check.
        // During a rescan/restart this simply returns null until the replacement kit is ready.
        return MainActivityPresenter.getActiveWallet();
    }

    private void show(int messageId) {
        Toast.makeText(this, messageId, Toast.LENGTH_LONG).show();
    }

    private void show(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_watch_only_wallet);
        Toolbar toolbar = findViewById(R.id.toolbar_watch_only);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.watch_only_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());
        syncPresenter = MainActivityPresenter.getActivePresenter();
        if (syncPresenter != null) {
            syncPresenter.addSyncStateListener(syncStateListener);
        }
        watchAddressInput = findViewById(R.id.watchAddressInput);
        watchDateInput = findViewById(R.id.watchDateInput);
        addWatchAddressButton = findViewById(R.id.addWatchAddressButton);
        deleteWatchedButton = findViewById(R.id.deleteWatchedButton);
        watchAddressLoadMoreButton = findViewById(R.id.watchAddressLoadMoreButton);
        accountXpubTransactionsMoreButton = findViewById(R.id.accountXpubTransactionsMoreButton);
        watchedBalanceSummary = findViewById(R.id.watchedBalanceSummary);
        watchedAddressList = findViewById(R.id.watchedAddressList);
        watchedAddressEmpty = findViewById(R.id.watchedAddressEmpty);
        accountXpubInput = findViewById(R.id.accountXpubInput);
        accountXpubFormat = findViewById(R.id.accountXpubFormat);
        accountXpubAddressCountSpinner = findViewById(R.id.accountXpubAddressCountSpinner);
        accountXpubCustomAddressCountInput = findViewById(R.id.accountXpubCustomAddressCountInput);
        accountXpubCount = findViewById(R.id.accountXpubCount);
        accountXpubNetwork = findViewById(R.id.accountXpubNetwork);
        accountXpubListEmpty = findViewById(R.id.accountXpubListEmpty);
        accountXpubList = findViewById(R.id.accountXpubList);
        importAccountXpubButton = findViewById(R.id.importAccountXpubButton);
        exportAccountXpubButton = findViewById(R.id.exportAccountXpubButton);
        accountXpubTransactionsPanel = findViewById(R.id.accountXpubTransactionsPanel);
        accountXpubTransactionsEmpty = findViewById(R.id.accountXpubTransactionsEmpty);
        accountXpubTransactionList = findViewById(R.id.accountXpubTransactionList);
        accountXpubInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence text, int start, int count, int after) { }

            @Override
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                selectAccountXpubFormatForInput(text);
            }

            @Override
            public void afterTextChanged(Editable editable) { }
        });
        configureAccountXpubFormats();
        configureAccountXpubAddressCount();
        importAccountXpubButton.setOnClickListener(v -> importAccountXpub());
        exportAccountXpubButton.setOnClickListener(v -> requestAccountXpubExport());
        Button scanAccountXpubQrButton = findViewById(R.id.scanAccountXpubQrButton);
        scanAccountXpubQrButton.setOnClickListener(v -> {
            ScanOptions options = new ScanOptions()
                    .setPrompt(getString(R.string.account_xpub_scan_qr))
                    .setBeepEnabled(false);
            accountXpubBarcodeLauncher.launch(options);
        });
        updateAccountXpubCount();
        refreshAccountXpubList();
        Button scanWatchAddressQrButton = findViewById(R.id.scanWatchAddressQrButton);
        addWatchAddressButton.setOnClickListener(v -> addWatchAddress());
        scanWatchAddressQrButton.setOnClickListener(v -> {
            ScanOptions options = new ScanOptions()
                    .setPrompt(getString(R.string.scan_watch_address_qr));
            barcodeLauncher.launch(options);
        });
        deleteWatchedButton.setOnClickListener(v -> deleteSelectedWatchedAddresses());
        if (watchAddressLoadMoreButton != null) {
            watchAddressLoadMoreButton.setOnClickListener(v -> {
                maxVisibleWatchedAddresses += 60;
                if (lastWatchSnapshot != null) renderWatchRefreshSnapshot(lastWatchSnapshot);
            });
        }
        if (accountXpubTransactionsMoreButton != null) {
            accountXpubTransactionsMoreButton.setOnClickListener(v -> {
                maxVisibleAccountTransactions += 50;
                if (lastAccountHistorySnapshot != null) {
                    renderAccountXpubTransactions(lastAccountHistorySnapshot);
                }
            });
        }
        attachWalletListener();
        updateActiveNetworkLabel();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (syncPresenter == null) {
            syncPresenter = MainActivityPresenter.getActivePresenter();
        }
        if (syncPresenter != null) {
            syncPresenter.addSyncStateListener(syncStateListener);
        }
        attachWalletListener();
        updateActiveNetworkLabel();
        updateAccountXpubCount();
        refreshAccountXpubList();
        refreshWatchedAddresses();
        maybeStartPendingAccountXpubRescan();
    }
    @Override
    protected void onPause() {
        if (syncPresenter != null) {
            syncPresenter.removeSyncStateListener(syncStateListener);
        }
        detachWalletListener();
        watchRefreshHandler.removeCallbacksAndMessages(null);
        watchRefreshQueued = false;
        super.onPause();
    }
    @Override
    protected void onDestroy() {
        if (syncPresenter != null) {
            syncPresenter.removeSyncStateListener(syncStateListener);
        }
        detachWalletListener();
        watchRefreshHandler.removeCallbacksAndMessages(null);
        watchRefreshQueued = false;
        watchRefreshVersion.incrementAndGet();
        watchRefreshExecutor.shutdownNow();
        super.onDestroy();
    }

    private void updateActiveNetworkLabel() {
        Wallet wallet = getWallet();
        if (wallet == null) return;
        org.bitcoinj.base.BitcoinNetwork network = AccountXpubStore.networkForWallet(wallet);
        String display = NetworkConfig.displayName(this, network);
        if (accountXpubNetwork != null) {
            accountXpubNetwork.setText(getString(R.string.account_xpub_active_network, display));
        }
        updateAccountXpubInputHint(network);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(getString(R.string.watch_only_title_network, display));
        }
    }

    /** One format selector for both supported networks; network differences are encoding only. */
    private void configureAccountXpubFormats() {
        if (accountXpubFormat == null || accountXpubInput == null) return;
        int selectedFormat = Math.max(0, accountXpubFormat.getSelectedItemPosition());
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(
                this, R.array.account_xpub_formats,
                android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        accountXpubFormat.setAdapter(adapter);
        accountXpubFormat.setSelection(Math.min(selectedFormat, 2));
        Wallet wallet = getWallet();
        if (wallet != null) {
            updateAccountXpubInputHint(AccountXpubStore.networkForWallet(wallet));
        } else {
            accountXpubInput.setHint(R.string.account_xpub_input_hint);
        }
        selectAccountXpubFormatForInput(accountXpubInput.getText());
    }

    private void updateAccountXpubInputHint(org.bitcoinj.base.BitcoinNetwork network) {
        if (accountXpubInput == null || network == null) return;
        accountXpubInput.setHint(network == org.bitcoinj.base.BitcoinNetwork.SIGNET
                ? R.string.account_xpub_input_hint_signet
                : R.string.account_xpub_input_hint_mainnet);
    }

    private void selectAccountXpubFormatForInput(CharSequence input) {
        if (input == null || accountXpubFormat == null || accountXpubFormat.getAdapter() == null) {
            return;
        }
        String key = input.toString().replaceAll("\\s+", "").toLowerCase(java.util.Locale.ROOT);
        // xpub/tpub are standard BIP32 prefixes and do not tell us whether the
        // account uses Legacy, Nested SegWit or Native SegWit. Preserve the user's
        // spinner choice for these ambiguous prefixes. SLIP-132 prefixes are explicit.
        int formatIndex = -1;
        if (key.startsWith("ypub") || key.startsWith("upub")) {
            formatIndex = 1;
        } else if (key.startsWith("zpub") || key.startsWith("vpub")) {
            formatIndex = 2;
        }
        if (formatIndex >= 0 && accountXpubFormat.getSelectedItemPosition() != formatIndex) {
            accountXpubFormat.setSelection(formatIndex);
        }
    }

    private void updateAccountXpubCount() {
        if (accountXpubCount != null) {
            Wallet wallet = getWallet();
            accountXpubCount.setText(getString(R.string.account_xpub_count,
                    AccountXpubStore.importedAccountCount(this, wallet)));
        }
    }

    private void refreshAccountXpubList() {
        if (accountXpubList == null) return;
        Wallet wallet = getWallet();
        List<AccountXpubStore.AccountInfo> accounts = AccountXpubStore.importedAccounts(this, wallet);
        accountXpubList.removeAllViews();
        boolean empty = accounts.isEmpty();
        if (accountXpubListEmpty != null) {
            accountXpubListEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
        for (AccountXpubStore.AccountInfo account : accounts) {
            View row = getLayoutInflater().inflate(
                    R.layout.item_account_xpub, accountXpubList, false);
            TextView label = row.findViewById(R.id.accountXpubItemLabel);
            TextView key = row.findViewById(R.id.accountXpubItemKey);
            TextView lookahead = row.findViewById(R.id.accountXpubItemLookahead);
            Button delete = row.findViewById(R.id.accountXpubDeleteButton);
            Button addressesButton = row.findViewById(R.id.accountXpubAddressesButton);
            LinearLayout addressesContainer = row.findViewById(
                    R.id.accountXpubAddressesContainer);
            label.setText(getString(R.string.account_xpub_item_title_format,
                    account.network.name() + " · " + account.type.toUpperCase(java.util.Locale.ROOT)));
            key.setText(account.preview);
            if (lookahead != null) {
                lookahead.setText(getResources().getQuantityString(R.plurals.account_xpub_item_lookahead,
                        account.addressCount, account.addressCount));
            }
            delete.setOnClickListener(v -> confirmDeleteAccountXpub(account));
            addressesButton.setOnClickListener(v -> toggleAccountXpubAddresses(
                    account, addressesButton, addressesContainer));
            accountXpubList.addView(row);
        }
    }

    private static final class AccountAddressExpansion {
        final List<AccountXpubStore.AccountAddressInfo> addresses;
        int visiblePerBranch = 30;

        AccountAddressExpansion(List<AccountXpubStore.AccountAddressInfo> addresses) {
            this.addresses = addresses;
        }
    }

    /** Expands one account without deriving keys or inflating hundreds of rows on the UI thread. */
    private void toggleAccountXpubAddresses(AccountXpubStore.AccountInfo account,
                                            Button toggle, LinearLayout container) {
        if (account == null || toggle == null || container == null) return;
        View row = (View) container.getParent();
        Button moreButton = row == null ? null : row.findViewById(R.id.accountXpubAddressesMoreButton);
        if (container.getVisibility() == View.VISIBLE) {
            container.setVisibility(View.GONE);
            if (moreButton != null) moreButton.setVisibility(View.GONE);
            toggle.setText(R.string.account_xpub_show_addresses);
            return;
        }

        Object cached = container.getTag();
        if (cached instanceof AccountAddressExpansion) {
            container.setVisibility(View.VISIBLE);
            toggle.setText(R.string.account_xpub_hide_addresses);
            renderAccountXpubAddressExpansion(container, moreButton,
                    (AccountAddressExpansion) cached);
            return;
        }

        Wallet wallet = getWallet();
        if (wallet == null) {
            show(R.string.wallet_not_ready);
            return;
        }
        toggle.setEnabled(false);
        container.removeAllViews();
        TextView loading = (TextView) getLayoutInflater().inflate(
                R.layout.item_empty_message, container, false);
        loading.setText(R.string.account_xpub_addresses_loading);
        container.addView(loading);
        container.setVisibility(View.VISIBLE);
        if (moreButton != null) moreButton.setVisibility(View.GONE);

        new Thread(() -> {
            List<AccountXpubStore.AccountAddressInfo> addresses = null;
            Exception failure = null;
            try {
                addresses = AccountXpubStore.importedAccountAddresses(this, wallet, account.key);
            } catch (Exception error) {
                failure = error;
            }
            final List<AccountXpubStore.AccountAddressInfo> loaded = addresses;
            final Exception loadError = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || getWallet() != wallet) return;
                toggle.setEnabled(true);
                if (loadError != null || loaded == null) {
                    container.removeAllViews();
                    TextView error = (TextView) getLayoutInflater().inflate(
                            R.layout.item_empty_message, container, false);
                    error.setText(R.string.account_xpub_addresses_failed);
                    container.addView(error);
                    return;
                }
                AccountAddressExpansion expansion = new AccountAddressExpansion(loaded);
                container.setTag(expansion);
                toggle.setText(R.string.account_xpub_hide_addresses);
                renderAccountXpubAddressExpansion(container, moreButton, expansion);
            });
        }, "account-xpub-address-load").start();
    }

    private void renderAccountXpubAddressExpansion(LinearLayout container, Button moreButton,
                                                    AccountAddressExpansion expansion) {
        container.removeAllViews();
        int remaining = 0;
        for (int branch = 0; branch <= 1; branch++) {
            final int branchNumber = branch;
            int count = 0;
            for (AccountXpubStore.AccountAddressInfo info : expansion.addresses) {
                if (info.branch == branchNumber) count++;
            }
            if (count == 0) continue;
            TextView heading = (TextView) getLayoutInflater().inflate(
                    R.layout.item_account_xpub_branch_header, container, false);
            heading.setText(getString(branch == 0
                    ? R.string.account_xpub_receive_branch
                    : R.string.account_xpub_change_branch, count));
            container.addView(heading);

            int shown = 0;
            for (AccountXpubStore.AccountAddressInfo info : expansion.addresses) {
                if (info.branch != branchNumber) continue;
                if (shown >= expansion.visiblePerBranch) break;
                TextView addressRow = (TextView) getLayoutInflater().inflate(
                        R.layout.item_account_xpub_address, container, false);
                addressRow.setText(getString(R.string.account_xpub_address_row,
                        info.derivationPath(), info.address));
                container.addView(addressRow);
                shown++;
            }
            remaining += Math.max(0, count - shown);
        }
        if (moreButton != null) {
            moreButton.setVisibility(remaining > 0 ? View.VISIBLE : View.GONE);
            if (remaining > 0) {
                moreButton.setText(getString(R.string.account_xpub_addresses_load_more, remaining));
                moreButton.setOnClickListener(v -> {
                    expansion.visiblePerBranch += 30;
                    renderAccountXpubAddressExpansion(container, moreButton, expansion);
                });
            }
        }
    }

    private void confirmDeleteAccountXpub(AccountXpubStore.AccountInfo account) {
        if (account == null) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.account_xpub_delete_title)
                .setMessage(getString(R.string.account_xpub_delete_message, account.label))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.account_xpub_delete, (dialog, which) ->
                        deleteAccountXpub(account))
                .show();
    }

    private void deleteAccountXpub(AccountXpubStore.AccountInfo account) {
        final Wallet wallet = getWallet();
        if (wallet == null) {
            show(R.string.wallet_not_ready);
            return;
        }
        new Thread(() -> {
            try {
                AccountXpubStore.removeAccountKey(this, wallet, account.key);
                MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
                if (presenter != null) presenter.saveWalletNow();
                runOnUiThread(() -> {
                    // Clear a selected watch address if the deleted key owned it.
                    WalletSelection.findSelectedScript(this, wallet);
                    updateAccountXpubCount();
                    refreshAccountXpubList();
                    refreshWatchedAddresses();
                    show(R.string.account_xpub_deleted);
                });
            } catch (Exception error) {
                runOnUiThread(() -> show(R.string.account_xpub_delete_failed));
            }
        }, "wallet-account-xpub-delete").start();
    }

    private void configureAccountXpubAddressCount() {
        if (accountXpubAddressCountSpinner == null) return;
        ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(this,
                R.array.account_xpub_address_count_options,
                android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        accountXpubAddressCountSpinner.setAdapter(adapter);
        // 100 addresses per branch remains the default for newly imported keys.
        accountXpubAddressCountSpinner.setSelection(2, false);
        accountXpubAddressCountSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view,
                                               int position, long id) {
                        boolean custom = position == parent.getCount() - 1;
                        accountXpubCustomAddressCountInput.setVisibility(
                                custom ? View.VISIBLE : View.GONE);
                        if (custom && accountXpubCustomAddressCountInput.length() == 0) {
                            accountXpubCustomAddressCountInput.setText(
                                    String.valueOf(AccountXpubStore.DEFAULT_ADDRESS_COUNT));
                            accountXpubCustomAddressCountInput.setSelection(
                                    accountXpubCustomAddressCountInput.length());
                        }
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) { }
                });
    }

    private int selectedAccountXpubAddressCount() {
        if (accountXpubAddressCountSpinner == null) {
            return AccountXpubStore.DEFAULT_ADDRESS_COUNT;
        }
        int position = accountXpubAddressCountSpinner.getSelectedItemPosition();
        String[] options = getResources().getStringArray(
                R.array.account_xpub_address_count_options);
        if (position < 0 || position >= options.length) {
            return AccountXpubStore.DEFAULT_ADDRESS_COUNT;
        }
        if (position == options.length - 1) {
            String entered = accountXpubCustomAddressCountInput.getText().toString().trim();
            try {
                return Integer.parseInt(entered);
            } catch (NumberFormatException invalid) {
                return -1;
            }
        }
        try {
            return Integer.parseInt(options[position]);
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    private void importAccountXpub() {
        String encoded = accountXpubInput.getText().toString().trim();
        if (TextUtils.isEmpty(encoded)) {
            show(R.string.account_xpub_invalid);
            return;
        }
        final Wallet wallet = getWallet();
        if (wallet == null || wallet.getParams() == null) {
            show(R.string.wallet_not_ready);
            return;
        }
        final Instant birthday;
        try {
            birthday = parseDate(watchDateInput.getText().toString().trim());
        } catch (Exception error) {
            show(R.string.invalid_wallet_birthday);
            return;
        }
        final AccountXpubStore.Format selectedFormat = AccountXpubStore.formatAt(
                accountXpubFormat.getSelectedItemPosition());
        final int selectedAddressCount = selectedAccountXpubAddressCount();
        if (!AccountXpubStore.isValidAddressCount(selectedAddressCount)) {
            show(R.string.account_xpub_address_count_invalid);
            return;
        }
        importAccountXpubButton.setEnabled(false);
        new Thread(() -> {
            try {
                int added = AccountXpubStore.importAccountKey(this, wallet, encoded,
                        birthday == null ? 1231006505L : birthday.getEpochSecond(),
                        selectedFormat, selectedAddressCount);
                MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
                if (presenter != null) presenter.saveWalletNow();
                runOnUiThread(() -> {
                    importAccountXpubButton.setEnabled(true);
                    accountXpubInput.setText("");
                    updateAccountXpubCount();
                    refreshAccountXpubList();
                    refreshWatchedAddresses();
                    show(added < 0 ? R.string.account_xpub_duplicate : R.string.account_xpub_imported);
                    if (added >= 0) {
                        long oldestBirthday = AccountXpubStore.oldestCreationTime(this, wallet);
                        pendingAccountXpubRescanFrom = Instant.ofEpochSecond(
                                oldestBirthday > 0 ? oldestBirthday : 1231006505L);
                        maybeStartPendingAccountXpubRescan();
                    }
                });
            } catch (AccountXpubStore.NetworkMismatchException mismatch) {
                runOnUiThread(() -> {
                    importAccountXpubButton.setEnabled(true);
                    show(getString(R.string.account_xpub_wrong_network,
                            NetworkConfig.displayName(this, mismatch.keyNetwork),
                            NetworkConfig.displayName(this, mismatch.walletNetwork)));
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    importAccountXpubButton.setEnabled(true);
                    String detail = LocalizedErrors.resolve(this, error);
                    if (TextUtils.isEmpty(detail)
                            || getString(R.string.error_unknown).equals(detail)) {
                        detail = getString(R.string.account_xpub_import_failed);
                    }
                    show(detail);
                });
            }
        }, "wallet-account-xpub-import").start();
    }

    private void requestAccountXpubExport() {
        final Wallet wallet = getWallet();
        if (wallet == null) {
            show(R.string.wallet_not_ready);
            return;
        }
        if (!WalletSecurity.isEncrypted(wallet) || WalletSecurity.isSessionValid(wallet)) {
            exportAccountXpub(wallet, null);
            return;
        }
        View passwordView = getLayoutInflater().inflate(R.layout.dialog_password, null);
        EditText password = passwordView.findViewById(R.id.dialogPasswordInput);
        new AlertDialog.Builder(this)
                .setTitle(R.string.backup_unlock_title)
                .setMessage(R.string.unlock_before_backup)
                .setView(passwordView)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.account_xpub_export, (dialog, which) ->
                        exportAccountXpub(wallet, password.getText().toString()))
                .show();
    }

    private void exportAccountXpub(Wallet wallet, String password) {
        final AccountXpubStore.Format format = AccountXpubStore.formatAt(
                accountXpubFormat.getSelectedItemPosition());
        exportAccountXpubButton.setEnabled(false);
        new Thread(() -> {
            try {
                AesKey authorizationKey = WalletSecurity.getSessionKey();
                if (WalletSecurity.isEncrypted(wallet) && !WalletSecurity.isSessionValid(wallet)) {
                    authorizationKey = WalletSecurity.verifyPassword(wallet, password == null ? "" : password);
                    if (authorizationKey == null) {
                        runOnUiThread(() -> {
                            exportAccountXpubButton.setEnabled(true);
                            show(R.string.wrong_password);
                        });
                        return;
                    }
                }
                String exported = AccountXpubStore.exportAccountKey(
                        wallet, authorizationKey, AccountXpubStore.networkForWallet(wallet), format);
                runOnUiThread(() -> {
                    exportAccountXpubButton.setEnabled(true);
                    showExportedAccountXpub(exported);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    exportAccountXpubButton.setEnabled(true);
                    show(R.string.account_xpub_export_failed);
                });
            }
        }, "wallet-account-xpub-export").start();
    }

    private void showExportedAccountXpub(String encoded) {
        View exportView = getLayoutInflater().inflate(R.layout.dialog_account_xpub_export, null);
        TextView value = exportView.findViewById(R.id.accountXpubExportValue);
        ImageView qrImage = exportView.findViewById(R.id.accountXpubExportQrImage);
        TextView qrError = exportView.findViewById(R.id.accountXpubExportQrError);
        value.setText(encoded);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.account_xpub_export_title)
                .setMessage(R.string.account_xpub_export_message)
                .setView(exportView)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.account_xpub_copy, (ignored, which) -> {
                    ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (clipboard != null) {
                        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.account_xpub_title), encoded));
                        show(R.string.account_xpub_copied);
                    }
                })
                .create();
        dialog.show();

        new Thread(() -> {
            try {
                final Bitmap qr = wallet.qr.QrCodeGenerator.generate(encoded, 720);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && dialog.isShowing()) {
                        qrImage.setImageBitmap(qr);
                        qrImage.setVisibility(View.VISIBLE);
                        qrError.setVisibility(View.GONE);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && dialog.isShowing()) {
                        qrImage.setVisibility(View.GONE);
                        qrError.setText(R.string.account_xpub_qr_generation_failed);
                        qrError.setVisibility(View.VISIBLE);
                    }
                });
            }
        }, "account-xpub-qr-generate").start();
    }

    private void addWatchAddress() {
        String encoded = watchAddressInput.getText().toString().trim();
        if (TextUtils.isEmpty(encoded)) {
            show(R.string.watch_address_required);
            return;
        }

        Wallet wallet = getWallet();
        if (wallet == null || wallet.getParams() == null) {
            show(R.string.wallet_not_ready);
            return;
        }
        NetworkParameters parameters = wallet.getParams();

        final Address address;
        try {
            address = Address.fromString(parameters, encoded);
        } catch (Exception error) {
            show(R.string.watch_address_invalid);
            return;
        }

        Instant creationTime;
        try {
            creationTime = parseDate(watchDateInput.getText().toString().trim());
        } catch (Exception error) {
            show(R.string.invalid_wallet_birthday);
            return;
        }

        addWatchAddressButton.setEnabled(false);
        new Thread(() -> {
            try {
                boolean added = creationTime == null
                        ? wallet.addWatchedAddress(address)
                        : wallet.addWatchedAddress(address, creationTime);
                MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
                if (presenter != null) {
                    presenter.saveWalletNow();
                }
                runOnUiThread(() -> {
                    addWatchAddressButton.setEnabled(true);
                    if (added) {
                        watchAddressInput.setText("");
                        String scanDate = watchDateInput.getText().toString().trim();
                        watchDateInput.setText("");
                        refreshWatchedAddresses();
                        Toast.makeText(this, R.string.watch_address_added, Toast.LENGTH_LONG).show();
                        // A rescan replaces WalletAppKit and the SPV chain. Do not start that
                        // replacement in the same UI turn as the wallet mutation: on a fresh
                        // install the wallet, presenter, and watchdog can still be settling.
                        // If normal sync is active, leave the explicit Rescan action to the user.
                        MainActivityPresenter activePresenter = MainActivityPresenter.getActivePresenter();
                        if (activePresenter != null && !activePresenter.isSyncing()) {
                            Instant scanFrom = null;
                            try {
                                scanFrom = TextUtils.isEmpty(scanDate)
                                        ? Instant.ofEpochSecond(1231006505L)
                                        : parseDate(scanDate);
                            } catch (Exception ignored) {
                                // The date was already validated above.
                            }
                            if (scanFrom != null) {
                                final Instant finalScanFrom = scanFrom;
                                new android.os.Handler(getMainLooper()).postDelayed(
                                        () -> rescanWatchedAddresses(finalScanFrom),
                                        1000L);
                            }
                        }
                    } else {
                        refreshWatchedAddresses();
                        Toast.makeText(this, R.string.watch_address_already_present, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    addWatchAddressButton.setEnabled(true);
                    Toast.makeText(this, getString(
                            R.string.watch_address_failed,
                            LocalizedErrors.resolve(this, error)),
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "wallet-watch-address").start();
    }
    private void maybeStartPendingAccountXpubRescan() {
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        Instant scanFrom = pendingAccountXpubRescanFrom;
        if (scanFrom == null || presenter == null || presenter.isSyncing()
                || accountXpubRescanScheduled || isFinishing() || isDestroyed()) return;
        accountXpubRescanScheduled = true;
        pendingAccountXpubRescanFrom = null;
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            accountXpubRescanScheduled = false;
            if (!isFinishing() && !isDestroyed()) rescanWatchedAddresses(scanFrom);
        }, 1000L);
    }

    private void rescanWatchedAddresses(final Instant scanFrom) {
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        if (presenter == null) {
            show(R.string.wallet_not_ready);
            return;
        }
        presenter.rescanWatchedAddresses(scanFrom, error -> runOnUiThread(() -> {
            refreshWatchedAddresses();
            if (error != null) {
                Toast.makeText(this, getString(
                        R.string.watch_rescan_failed,
                        LocalizedErrors.resolve(this, error)),
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, R.string.watch_rescan_started, Toast.LENGTH_LONG).show();
            }
        }));
    }
    private void deleteSelectedWatchedAddresses() {
        if (selectedWatchedScripts.isEmpty()) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.watch_delete_title)
                .setMessage(R.string.watch_delete_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.watch_delete_button, (dialog, which) -> {
                    Wallet wallet = getWallet();
                    if (wallet == null) {
                        show(R.string.wallet_not_ready);
                        return;
                    }
                    Set<Script> toDelete = new HashSet<>(selectedWatchedScripts);
                    new Thread(() -> {
                        try {
                            wallet.removeWatchedScripts(new ArrayList<>(toDelete));
                            MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
                            if (presenter != null) {
                                presenter.saveWalletNow();
                            }
                            runOnUiThread(() -> {
                                selectedWatchedScripts.clear();
                                refreshWatchedAddresses();
                                Toast.makeText(this, R.string.watch_deleted, Toast.LENGTH_LONG).show();
                            });
                        } catch (Exception error) {
                            runOnUiThread(() -> Toast.makeText(this, getString(
                                    R.string.watch_delete_failed,
                                    LocalizedErrors.resolve(this, error)),
                                    Toast.LENGTH_LONG).show());
                        }
                    }, "wallet-delete-watched").start();
                })
                .show();
    }
    private void attachWalletListener() {
        Wallet wallet = getWallet();
        if (wallet == watchedWallet) {
            return;
        }

        // A network switch replaces the Wallet object. Do not carry selected rows,
        // account headers, or balances from the previous network into the new one.
        detachWalletListener();
        selectedWatchedScripts.clear();
        maxVisibleWatchedAddresses = 60;
        maxVisibleAccountTransactions = 50;
        lastWatchSnapshot = null;
        watchedRows.clear();
        watchedGroupHeaders.clear();
        if (watchedAddressList != null) watchedAddressList.removeAllViews();
        updateDeleteButton();
        lastAccountXpubHistoryKey = null;
        if (wallet == null) {
            return;
        }

        watchedWallet = wallet;
        walletChangeListener = changedWallet -> scheduleWatchedRefresh();
        wallet.addChangeEventListener(walletChangeListener);
    }
    private void detachWalletListener() {
        if (watchedWallet != null && walletChangeListener != null) {
            watchedWallet.removeChangeEventListener(walletChangeListener);
        }
        watchedWallet = null;
        walletChangeListener = null;
    }
    private void scheduleWatchedRefresh() {
        if (isFinishing() || isDestroyed() || watchedAddressList == null) {
            return;
        }
        if (watchRefreshQueued) {
            return;
        }
        watchRefreshQueued = true;
        watchRefreshHandler.postDelayed(() -> {
            watchRefreshQueued = false;
            if (isFinishing() || isDestroyed()) {
                return;
            }
            refreshWatchedAddresses();
        }, WATCH_REFRESH_DEBOUNCE_MS);
    }

    private static final class WatchRefreshSnapshot {
        final Wallet wallet;
        final org.bitcoinj.base.BitcoinNetwork network;
        final String networkLabel;
        final List<Script> scripts;
        final Set<Script> accountXpubScripts;
        final Map<Script, WatchBalance> balances;
        final Map<String, List<Script>> groupedScripts;
        final Map<Script, String> sourceByScript;
        final long watchedTotal;
        final boolean hasAccounts;
        final long trackedBalance;

        WatchRefreshSnapshot(Wallet wallet, org.bitcoinj.base.BitcoinNetwork network,
                             String networkLabel, List<Script> scripts,
                             Set<Script> accountXpubScripts,
                             Map<Script, WatchBalance> balances,
                             Map<String, List<Script>> groupedScripts,
                             Map<Script, String> sourceByScript, long watchedTotal,
                             boolean hasAccounts, long trackedBalance) {
            this.wallet = wallet;
            this.network = network;
            this.networkLabel = networkLabel;
            this.scripts = scripts;
            this.accountXpubScripts = accountXpubScripts;
            this.balances = balances;
            this.groupedScripts = groupedScripts;
            this.sourceByScript = sourceByScript;
            this.watchedTotal = watchedTotal;
            this.hasAccounts = hasAccounts;
            this.trackedBalance = trackedBalance;
        }
    }

    private static final class AccountHistorySnapshot {
        final Wallet wallet;
        final long trackedBalance;
        final List<TransactionItem> items;
        final String historyKey;

        AccountHistorySnapshot(Wallet wallet, long trackedBalance,
                               List<TransactionItem> items, String historyKey) {
            this.wallet = wallet;
            this.trackedBalance = trackedBalance;
            this.items = items;
            this.historyKey = historyKey;
        }
    }

    private void refreshWatchedAddresses() {
        if (isFinishing() || isDestroyed() || watchedAddressList == null || getWallet() == null) return;
        watchRefreshVersion.incrementAndGet();
        if (!watchRefreshWorkerActive.compareAndSet(false, true)) return;
        try {
            watchRefreshExecutor.execute(this::runWatchRefreshWorker);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            watchRefreshWorkerActive.set(false);
        }
    }

    private void runWatchRefreshWorker() {
        while (!isFinishing() && !isDestroyed()) {
            final long version = watchRefreshVersion.get();
            final Wallet wallet = getWallet();
            if (wallet == null) {
                watchRefreshWorkerActive.set(false);
                return;
            }
            WatchRefreshSnapshot snapshot;
            try {
                snapshot = buildWatchRefreshSnapshot(wallet);
            } catch (Exception error) {
                snapshot = null;
            }
            final WatchRefreshSnapshot completed = snapshot;
            if (completed != null && watchRefreshVersion.get() == version) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()
                            && watchRefreshVersion.get() == version
                            && getWallet() == completed.wallet) {
                        renderWatchRefreshSnapshot(completed);
                    }
                });

                // Transaction mapping can be much slower than the address/balance snapshot.
                // Keep it in the worker after publishing the list, rather than withholding the
                // entire Watch-only screen until hundreds of transactions have been mapped.
                try {
                    AccountHistorySnapshot history = buildAccountHistorySnapshot(completed);
                    if (history != null && watchRefreshVersion.get() == version) {
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()
                                    && watchRefreshVersion.get() == version
                                    && getWallet() == history.wallet) {
                                renderAccountXpubTransactions(history);
                            }
                        });
                    }
                } catch (Exception ignored) {
                    // Keep the last displayed history if a transient mapping error occurs.
                }
            }

            if (watchRefreshVersion.get() == version) {
                watchRefreshWorkerActive.set(false);
                // Close the timing window where a wallet event arrived just as this worker finished.
                if (watchRefreshVersion.get() != version
                        && watchRefreshWorkerActive.compareAndSet(false, true)) {
                    continue;
                }
                return;
            }
        }
        watchRefreshWorkerActive.set(false);
    }

    /** Wallet scans, xpub metadata and address balances are prepared off the UI thread. */
    private WatchRefreshSnapshot buildWatchRefreshSnapshot(Wallet wallet) throws Exception {
        org.bitcoinj.base.BitcoinNetwork walletNetwork = AccountXpubStore.networkForWallet(wallet);
        String networkLabel = NetworkConfig.displayName(this, walletNetwork);
        Set<Script> requestNestedScripts = WalletSelection.getRequestNestedScripts(this, wallet);
        List<Script> scripts = new ArrayList<>();
        for (Script script : wallet.getWatchedScripts()) {
            if (!requestNestedScripts.contains(script)) scripts.add(script);
        }

        Map<Script, String> accountSources;
        try {
            accountSources = AccountXpubStore.accountLabelsByScript(this, wallet);
        } catch (Exception ignored) {
            accountSources = java.util.Collections.emptyMap();
        }
        Set<Script> accountXpubScripts = new HashSet<>(accountSources.keySet());

        Map<Script, WatchBalance> balances = new HashMap<>();
        for (Script script : scripts) balances.put(script, new WatchBalance());
        long trackedBalance = 0L;
        for (TransactionOutput output : wallet.getWatchedOutputs(false)) {
            if (!output.isAvailableForSpending()) continue;
            Script outputScript = output.getScriptPubKey();
            WatchBalance balance = balances.get(outputScript);
            if (balance != null) {
                long value = output.getValue().value;
                if (output.getParentTransactionDepthInBlocks() > 0) balance.confirmed += value;
                else balance.pending += value;
            }
            if (accountXpubScripts.contains(outputScript)) {
                trackedBalance += output.getValue().value;
            }
        }

        Map<String, List<Script>> groupedScripts = new java.util.LinkedHashMap<>();
        Map<Script, String> sourceByScript = new HashMap<>();
        for (Script script : scripts) {
            String ownership = accountSources.get(script);
            String group;
            String source;
            if (ownership == null || ownership.trim().isEmpty()) {
                group = getString(R.string.watch_address_unlinked_group, networkLabel);
                source = getString(R.string.watch_address_source_unlinked, networkLabel);
            } else {
                int pathStart = ownership.lastIndexOf(" · m/");
                group = pathStart > 0 ? ownership.substring(0, pathStart) : ownership;
                source = pathStart > 0
                        ? getString(R.string.watch_address_derivation_path,
                                ownership.substring(pathStart + 3))
                        : ownership;
            }
            groupedScripts.computeIfAbsent(group, ignored -> new ArrayList<>()).add(script);
            sourceByScript.put(script, source);
        }

        long watchedTotal = 0L;
        for (WatchBalance balance : balances.values()) watchedTotal += balance.total();

        boolean hasAccounts = AccountXpubStore.importedAccountCount(this, wallet) > 0;
        return new WatchRefreshSnapshot(wallet, walletNetwork, networkLabel, scripts,
                accountXpubScripts, balances, groupedScripts, sourceByScript,
                watchedTotal, hasAccounts, trackedBalance);
    }

    private AccountHistorySnapshot buildAccountHistorySnapshot(WatchRefreshSnapshot snapshot) {
        if (snapshot == null || !snapshot.hasAccounts) return null;
        List<TransactionItem> items = TransactionMapper.mapForAccountXpubs(
                this, snapshot.wallet, snapshot.accountXpubScripts);
        StringBuilder key = new StringBuilder(snapshot.network.name()).append('|');
        for (TransactionItem item : items) {
            key.append(item.txid).append(':')
                    .append(item.rawAmount == null ? item.amount : item.rawAmount.value)
                    .append(':').append(item.state).append(';');
        }
        return new AccountHistorySnapshot(snapshot.wallet, snapshot.trackedBalance,
                new ArrayList<>(items), key.toString());
    }

    private void renderAccountXpubBalance(WatchRefreshSnapshot snapshot) {
        if (accountXpubTransactionsPanel == null || accountXpubTransactionList == null) return;
        accountXpubTransactionsPanel.setVisibility(snapshot.hasAccounts ? View.VISIBLE : View.GONE);
        if (!snapshot.hasAccounts) {
            lastAccountHistoryWallet = null;
            lastAccountHistorySnapshot = null;
            lastAccountXpubHistoryKey = null;
            accountXpubTransactionList.removeAllViews();
            accountXpubTransactionsEmpty.setText(R.string.account_xpub_transactions_empty);
            accountXpubTransactionsEmpty.setVisibility(View.VISIBLE);
            if (accountXpubTransactionsMoreButton != null) {
                accountXpubTransactionsMoreButton.setVisibility(View.GONE);
            }
            return;
        }
        TextView accountBalance = findViewById(R.id.accountXpubBalance);
        accountBalance.setText(getString(R.string.account_xpub_balance,
                MoneyFormatter.format(this, org.bitcoinj.base.Coin.valueOf(snapshot.trackedBalance))));
        if (lastAccountHistoryWallet != snapshot.wallet) {
            lastAccountHistoryWallet = snapshot.wallet;
            lastAccountHistorySnapshot = null;
            lastAccountXpubHistoryKey = null;
            accountXpubTransactionList.removeAllViews();
            accountXpubTransactionsEmpty.setText(R.string.account_xpub_transactions_loading);
            accountXpubTransactionsEmpty.setVisibility(View.VISIBLE);
            if (accountXpubTransactionsMoreButton != null) {
                accountXpubTransactionsMoreButton.setVisibility(View.GONE);
            }
        }
    }

    private void renderWatchRefreshSnapshot(WatchRefreshSnapshot snapshot) {
        if (snapshot == null || getWallet() != snapshot.wallet || watchedAddressList == null) return;
        lastWatchSnapshot = snapshot;
        selectedWatchedScripts.retainAll(snapshot.scripts);
        selectedWatchedScripts.removeAll(snapshot.accountXpubScripts);
        renderAccountXpubBalance(snapshot);

        if (snapshot.scripts.isEmpty()) {
            watchedRows.clear();
            watchedGroupHeaders.clear();
            watchedAddressList.removeAllViews();
            if (watchedAddressEmpty != null) watchedAddressEmpty.setVisibility(View.VISIBLE);
            TextViewUtils.setTextIfChanged(watchedBalanceSummary, getWatchSummary(
                    MoneyFormatter.format(this, org.bitcoinj.base.Coin.ZERO)));
            TextView empty = (TextView) getLayoutInflater().inflate(
                    R.layout.item_empty_message, watchedAddressList, false);
            empty.setText(R.string.watch_address_empty);
            watchedAddressList.addView(empty);
            if (watchAddressLoadMoreButton != null) watchAddressLoadMoreButton.setVisibility(View.GONE);
            updateDeleteButton();
            return;
        }

        if (watchedAddressEmpty != null) watchedAddressEmpty.setVisibility(View.GONE);
        watchedAddressList.removeAllViews();
        Set<String> currentKeys = new HashSet<>();
        Set<String> currentGroups = new HashSet<>(snapshot.groupedScripts.keySet());
        int renderedAddresses = 0;
        int totalAddresses = snapshot.scripts.size();
        boolean hasMore = false;

        for (Map.Entry<String, List<Script>> group : snapshot.groupedScripts.entrySet()) {
            String groupKey = group.getKey();
            boolean headerAdded = false;
            for (Script script : group.getValue()) {
                if (renderedAddresses >= maxVisibleWatchedAddresses) {
                    hasMore = true;
                    break;
                }
                if (!headerAdded) {
                    TextView header = watchedGroupHeaders.get(groupKey);
                    if (header == null) {
                        header = (TextView) getLayoutInflater().inflate(
                                R.layout.item_watch_address_group_header, watchedAddressList, false);
                        watchedGroupHeaders.put(groupKey, header);
                    }
                    TextViewUtils.setTextIfChanged(header, groupKey);
                    watchedAddressList.addView(header);
                    headerAdded = true;
                }
                WatchBalance balance = snapshot.balances.get(script);
                String key = script.toString();
                currentKeys.add(key);
                boolean accountXpubScript = snapshot.accountXpubScripts.contains(script);
                View row = watchedRows.get(key);
                if (row == null) {
                    row = LayoutInflater.from(this)
                            .inflate(R.layout.item_watch_address, watchedAddressList, false);
                    bindWatchedRow(row, script, accountXpubScript);
                    watchedRows.put(key, row);
                } else {
                    bindWatchedRow(row, script, accountXpubScript);
                }
                updateWatchedRow(row, script, snapshot.wallet.getParams(),
                        balance == null ? new WatchBalance() : balance,
                        snapshot.sourceByScript.get(script), snapshot.network);
                row.findViewById(R.id.watchAddressCheckBox).setEnabled(!accountXpubScript);
                watchedAddressList.addView(row);
                renderedAddresses++;
            }
            if (hasMore) break;
        }

        for (String staleKey : new ArrayList<>(watchedRows.keySet())) {
            if (!currentKeys.contains(staleKey)) watchedRows.remove(staleKey);
        }
        for (String staleGroup : new ArrayList<>(watchedGroupHeaders.keySet())) {
            if (!currentGroups.contains(staleGroup)) watchedGroupHeaders.remove(staleGroup);
        }

        TextViewUtils.setTextIfChanged(watchedBalanceSummary, getWatchSummary(
                MoneyFormatter.format(this, org.bitcoinj.base.Coin.valueOf(snapshot.watchedTotal))));
        if (watchAddressLoadMoreButton != null) {
            watchAddressLoadMoreButton.setVisibility(hasMore ? View.VISIBLE : View.GONE);
            if (hasMore) watchAddressLoadMoreButton.setText(getString(
                    R.string.watch_address_load_more,
                    Math.max(0, totalAddresses - renderedAddresses)));
        }
        updateDeleteButton();
    }

    private void renderAccountXpubTransactions(AccountHistorySnapshot snapshot) {
        if (snapshot == null || getWallet() != snapshot.wallet
                || accountXpubTransactionsPanel == null || accountXpubTransactionList == null) return;
        List<TransactionItem> items = snapshot.items;
        lastAccountHistoryWallet = snapshot.wallet;
        lastAccountHistorySnapshot = snapshot;
        accountXpubTransactionsPanel.setVisibility(View.VISIBLE);
        TextView accountBalance = findViewById(R.id.accountXpubBalance);
        accountBalance.setText(getString(R.string.account_xpub_balance,
                MoneyFormatter.format(this, org.bitcoinj.base.Coin.valueOf(snapshot.trackedBalance))));
        int visibleCount = Math.min(maxVisibleAccountTransactions, items.size());
        if (snapshot.historyKey.equals(lastAccountXpubHistoryKey)
                && accountXpubTransactionList.getChildCount() == visibleCount) {
            return;
        }
        lastAccountXpubHistoryKey = snapshot.historyKey;
        accountXpubTransactionList.removeAllViews();
        accountXpubTransactionsEmpty.setText(R.string.account_xpub_transactions_empty);
        accountXpubTransactionsEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < visibleCount; i++) {
            TransactionItem item = items.get(i);
            View row = getLayoutInflater().inflate(
                    R.layout.item_transaction, accountXpubTransactionList, false);
            ((TextView) row.findViewById(R.id.tvTxType)).setText(item.type);
            String formattedAmount = item.rawAmount == null ? item.amount
                    : (item.rawAmount.isPositive() ? "+" : "")
                    + MoneyFormatter.format(this, item.rawAmount);
            ((TextView) row.findViewById(R.id.tvTxAmount)).setText(formattedAmount);
            ((TextView) row.findViewById(R.id.tvTxTime)).setText(item.time);
            ((TextView) row.findViewById(R.id.tvTxConf)).setText(item.confirmations);
            ((TextView) row.findViewById(R.id.tvTxId)).setText(item.txid);
            TextView counterparty = row.findViewById(R.id.tvTxCounterparty);
            counterparty.setText(item.counterparty == null ? "" : item.counterparty);
            counterparty.setVisibility(TextUtils.isEmpty(item.counterparty) ? View.GONE : View.VISIBLE);
            ((TextView) row.findViewById(R.id.tvTxPeers)).setText(item.peers);
            ((TextView) row.findViewById(R.id.tvTxState)).setText(item.state);
            row.setOnClickListener(v -> {
                Intent intent = new Intent(this, TransactionDetailActivity.class);
                intent.putExtra(TransactionDetailActivity.EXTRA_TXID, item.txid);
                // This history is aggregated from every imported account-xpub script.
                // Do not let the global Main/Send wallet selector override its scope.
                intent.putExtra(TransactionDetailActivity.EXTRA_ACCOUNT_XPUB_SCOPE, true);
                startActivity(intent);
            });
            accountXpubTransactionList.addView(row);
        }
        if (accountXpubTransactionsMoreButton != null) {
            boolean more = items.size() > visibleCount;
            accountXpubTransactionsMoreButton.setVisibility(more ? View.VISIBLE : View.GONE);
            if (more) accountXpubTransactionsMoreButton.setText(getString(
                    R.string.account_xpub_transactions_load_more, items.size() - visibleCount));
        }
    }

    private void bindWatchedRow(View row, Script script, boolean accountXpubScript) {
        row.setTag(script.toString());
        CheckBox checkBox = row.findViewById(R.id.watchAddressCheckBox);
        checkBox.setOnCheckedChangeListener(null);
        checkBox.setEnabled(!accountXpubScript);
        boolean selected = !accountXpubScript && selectedWatchedScripts.contains(script);
        checkBox.setChecked(selected);
        if (accountXpubScript) selectedWatchedScripts.remove(script);
        checkBox.setOnCheckedChangeListener((button, checked) -> {
            if (checked && !accountXpubScript) {
                selectedWatchedScripts.add(script);
            } else {
                selectedWatchedScripts.remove(script);
            }
            updateDeleteButton();
        });

        TextView addressView = row.findViewById(R.id.watchAddressValue);
        TextViewUtils.configureSelectableMiddleEllipsis(addressView);
    }

    private void updateWatchedRow(View row, Script script, NetworkParameters parameters,
                                  WatchBalance balance, String sourceLabel,
                                  org.bitcoinj.base.BitcoinNetwork walletNetwork) {
        CheckBox checkBox = row.findViewById(R.id.watchAddressCheckBox);
        TextView typeView = row.findViewById(R.id.watchAddressType);
        TextView addressView = row.findViewById(R.id.watchAddressValue);
        TextView confirmedView = row.findViewById(R.id.watchAddressConfirmed);
        TextView pendingView = row.findViewById(R.id.watchAddressPending);
        TextView totalView = row.findViewById(R.id.watchAddressTotal);
        TextView sourceView = row.findViewById(R.id.watchAddressSource);

        String type = script.getScriptType() == null
                ? getString(R.string.watch_script_type_unknown)
                : script.getScriptType().name();
        String address;
        try {
            address = script.getToAddress(parameters).toString();
        } catch (Exception error) {
            address = script.toString();
        }

        TextViewUtils.setTextIfChanged(typeView, getString(R.string.watch_address_type_network,
                NetworkConfig.displayName(this, walletNetwork), type));
        TextViewUtils.setTextIfChanged(sourceView, sourceLabel);
        sourceView.setVisibility(View.VISIBLE);
        TextViewUtils.setTextIfChanged(addressView, address);
        TextViewUtils.setTextIfChanged(confirmedView, getString(
                R.string.watch_confirmed_value,
                MoneyFormatter.format(this, org.bitcoinj.base.Coin.valueOf(balance.confirmed))));
        TextViewUtils.setTextIfChanged(pendingView, getString(
                R.string.watch_pending_value,
                MoneyFormatter.format(this, org.bitcoinj.base.Coin.valueOf(balance.pending))));
        TextViewUtils.setTextIfChanged(totalView,
                MoneyFormatter.format(this, org.bitcoinj.base.Coin.valueOf(balance.total())));

        boolean selected = selectedWatchedScripts.contains(script);
        if (checkBox.isChecked() != selected) {
            checkBox.setOnCheckedChangeListener(null);
            checkBox.setChecked(selected);
            checkBox.setOnCheckedChangeListener((button, checked) -> {
                if (checked) {
                    selectedWatchedScripts.add(script);
                } else {
                    selectedWatchedScripts.remove(script);
                }
                updateDeleteButton();
            });
        }
    }
    private String getWatchSummary(String total) {
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        int lastScanned = presenter == null ? 0 : presenter.getWalletLastSeenHeight();
        return getString(R.string.watch_balance_total_with_scan, total, lastScanned);
    }
    private void updateDeleteButton() {
        if (deleteWatchedButton != null) {
            deleteWatchedButton.setEnabled(!selectedWatchedScripts.isEmpty());
        }
    }
    private Instant parseDate(String value) {
        if (TextUtils.isEmpty(value)) {
            return null;
        }
        return LocalDate.parse(value)
                .atStartOfDay()
                .toInstant(ZoneOffset.UTC);
    }
    private static final class WatchBalance {
        private long confirmed;
        private long pending;

        private long total() {
            return confirmed + pending;
        }
    }
}
