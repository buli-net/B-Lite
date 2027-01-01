package wallet.transaction;

import wallet.send.TransactionPolicy;
import wallet.ui.LocalizedErrors;

import wallet.util.MoneyFormatter;
import wallet.ui.BaseActivity;

import androidx.appcompat.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.appcompat.widget.Toolbar;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.bitcoinj.base.Address;
import org.bitcoinj.base.Coin;
import org.bitcoinj.base.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.BlockChain;
import org.bitcoinj.core.TransactionConfidence;
import org.bitcoinj.core.TransactionInput;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.core.listeners.TransactionConfidenceEventListener;
import org.bitcoinj.core.listeners.NewBestBlockListener;
import org.bitcoinj.core.listeners.ReorganizeListener;
import org.bitcoinj.script.Script;
import org.bitcoinj.wallet.SendRequest;
import org.bitcoinj.wallet.Wallet;
import org.bitcoinj.wallet.listeners.WalletChangeEventListener;

import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import wallet.storage.ImportedWalletStore;
import wallet.main.MainActivityPresenter;
import wallet.main.R;
import wallet.core.WalletAddressType;
import wallet.core.WalletSelection;
import wallet.security.WalletSecurity;
import wallet.watchonly.AccountXpubStore;
import wallet.ui.TextViewUtils;

/** Simple wallet-style transaction detail. Heavy work stays off the UI thread. */
public final class TransactionDetailActivity extends BaseActivity {

    public static final String EXTRA_TXID = "txid";
    /** Marks transaction details opened from the aggregate account-xpub history. */
    public static final String EXTRA_ACCOUNT_XPUB_SCOPE = "account_xpub_scope";

    private String txid;
    private TextView transactionType;
    private TextView transactionAmount;
    private TextView transactionFrom;
    private TextView transactionTo;
    private LinearLayout transactionDetailsRows;
    private LinearLayout sentDetailsCard;
    private LinearLayout sentDetailsRows;
    private LinearLayout receivedDetailsCard;
    private LinearLayout receivedDetailsRows;
    private LinearLayout fundsUsedDetailsCard;
    private LinearLayout fundsUsedDetailsRows;
    private TextView transactionIdValue;
    private TextView sentDetailsTitle;
    private TextView receivedDetailsTitle;
    private Button boostFeeButton;
    private android.widget.ScrollView transactionDetailScroll;
    private TextView currentTimeValueView;
    private TextView transactionAgeValueView;
    private TextView confirmationsValueView;
    private Transaction liveTransaction;
    private long liveTransactionTimeMillis = -1L;
    private int liveAppearedHeight;
    private int liveBestChainHeight;

    private final Handler detailHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService detailExecutor = Executors.newSingleThreadExecutor(runnable ->
            new Thread(runnable, "transaction-detail-refresh"));
    private final AtomicLong detailLoadGeneration = new AtomicLong();
    private volatile Wallet observedWallet;
    private WalletChangeEventListener walletChangeListener;
    private TransactionConfidenceEventListener confidenceEventListener;
    private BlockChain observedBlockChain;
    private NewBestBlockListener newBestBlockListener;
    private ReorganizeListener reorganizeListener;
    private volatile boolean activityResumed;
    private final AtomicInteger pendingBestChainHeight = new AtomicInteger(-1);
    private final AtomicBoolean chainHeightUpdateScheduled = new AtomicBoolean();
    private final AtomicBoolean reorganizeRefreshPending = new AtomicBoolean();

    private final Runnable detailRefreshTask = () -> {
        if (activityResumed && !isFinishing() && !isDestroyed()) {
            loadTransaction();
        }
    };

    private final Runnable liveMetadataRefreshTask = new Runnable() {
        @Override
        public void run() {
            if (!activityResumed || isFinishing() || isDestroyed()) {
                return;
            }
            updateLiveMetadataRows();
            detailHandler.postDelayed(this, 1_000L);
        }
    };

    private final Runnable chainHeightUpdateTask = new Runnable() {
        @Override
        public void run() {
            chainHeightUpdateScheduled.set(false);
            if (!activityResumed || isFinishing() || isDestroyed()) {
                pendingBestChainHeight.set(-1);
                reorganizeRefreshPending.set(false);
                return;
            }

            int eventHeight = pendingBestChainHeight.getAndSet(-1);
            if (eventHeight > 0) {
                liveBestChainHeight = eventHeight;
            }
            updateLiveMetadataRows();

            if (reorganizeRefreshPending.getAndSet(false)) {
                scheduleDetailRefresh(100L);
            }

            // Coalesce a burst of block events during initial sync without polling the chain.
            if ((pendingBestChainHeight.get() > 0 || reorganizeRefreshPending.get())
                    && chainHeightUpdateScheduled.compareAndSet(false, true)) {
                detailHandler.postDelayed(this, 50L);
            }
        }
    };

    private final Runnable periodicDetailRefreshTask = new Runnable() {
        @Override
        public void run() {
            if (!activityResumed || isFinishing() || isDestroyed()) {
                return;
            }
            attachWalletListeners();
            scheduleDetailRefresh(10_000L);
            detailHandler.postDelayed(this, 10_000L);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_transaction_detail);

        Toolbar toolbar = findViewById(R.id.toolbar_transaction_detail);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.transaction_detail_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        transactionDetailScroll = findViewById(R.id.transactionDetailScroll);
        transactionType = findViewById(R.id.transactionType);
        transactionAmount = findViewById(R.id.transactionAmount);
        transactionFrom = findViewById(R.id.transactionFrom);
        transactionFrom.setTextIsSelectable(true);
        transactionTo = findViewById(R.id.transactionTo);
        transactionTo.setTextIsSelectable(true);
        transactionDetailsRows = findViewById(R.id.transactionDetailsRows);
        sentDetailsCard = findViewById(R.id.sentDetailsCard);
        sentDetailsRows = findViewById(R.id.sentDetailsRows);
        sentDetailsTitle = findViewById(R.id.sentDetailsTitle);
        receivedDetailsCard = findViewById(R.id.receivedDetailsCard);
        receivedDetailsRows = findViewById(R.id.receivedDetailsRows);
        fundsUsedDetailsCard = findViewById(R.id.fundsUsedDetailsCard);
        fundsUsedDetailsRows = findViewById(R.id.fundsUsedDetailsRows);
        receivedDetailsTitle = findViewById(R.id.receivedDetailsTitle);
        transactionIdValue = findViewById(R.id.transactionIdValue);
        TextViewUtils.configureSelectableMiddleEllipsis(transactionIdValue);

        Button copy = findViewById(R.id.copyTransactionIdButton);
        copy.setOnClickListener(v -> copyTxid());

        boostFeeButton = findViewById(R.id.boostFeeButton);
        boostFeeButton.setOnClickListener(v -> showBoostFeeDialog());

        txid = getIntent().getStringExtra(EXTRA_TXID);
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        attachWalletListeners();
        scheduleDetailRefresh(0L);
        detailHandler.removeCallbacks(periodicDetailRefreshTask);
        detailHandler.postDelayed(periodicDetailRefreshTask, 10_000L);
        detailHandler.removeCallbacks(liveMetadataRefreshTask);
        detailHandler.post(liveMetadataRefreshTask);
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        detailHandler.removeCallbacks(detailRefreshTask);
        detailHandler.removeCallbacks(periodicDetailRefreshTask);
        detailHandler.removeCallbacks(liveMetadataRefreshTask);
        detailHandler.removeCallbacks(chainHeightUpdateTask);
        chainHeightUpdateScheduled.set(false);
        pendingBestChainHeight.set(-1);
        reorganizeRefreshPending.set(false);
        detachWalletListeners();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        activityResumed = false;
        detailLoadGeneration.incrementAndGet();
        detailHandler.removeCallbacksAndMessages(null);
        chainHeightUpdateScheduled.set(false);
        pendingBestChainHeight.set(-1);
        reorganizeRefreshPending.set(false);
        detachWalletListeners();
        detailExecutor.shutdownNow();
        super.onDestroy();
    }

    private void attachWalletListeners() {
        Wallet wallet = MainActivityPresenter.getActiveWallet();
        BlockChain blockChain = MainActivityPresenter.getActiveBlockChain(wallet);
        if (wallet == observedWallet && blockChain == observedBlockChain) {
            return;
        }

        detachWalletListeners();

        if (wallet != null) {
            observedWallet = wallet;
            walletChangeListener = changedWallet -> {
                if (changedWallet == observedWallet) {
                    scheduleDetailRefresh(350L);
                }
            };
            confidenceEventListener = (changedWallet, changedTransaction) -> {
                if (changedWallet != observedWallet || changedTransaction == null
                        || TextUtils.isEmpty(txid)
                        || !txid.equals(changedTransaction.getTxId().toString())) {
                    return;
                }
                scheduleDetailRefresh(150L);
            };

            wallet.addChangeEventListener(walletChangeListener);
            wallet.addTransactionConfidenceEventListener(confidenceEventListener);
        }

        if (blockChain != null) {
            observedBlockChain = blockChain;
            newBestBlockListener = block -> {
                if (block != null) {
                    onBestChainChanged(block.getHeight(), false);
                }
            };
            reorganizeListener = (splitPoint, oldBlocks, newBlocks) -> {
                int eventHeight = !newBlocks.isEmpty()
                        ? newBlocks.get(0).getHeight()
                        : splitPoint == null ? -1 : splitPoint.getHeight();
                onBestChainChanged(eventHeight, true);
            };

            blockChain.addNewBestBlockListener(newBestBlockListener);
            blockChain.addReorganizeListener(reorganizeListener);

            // Register first, then take a snapshot so a block arriving during attachment
            // cannot be missed between the snapshot and listener registration.
            int currentHeight = blockChain.getBestChainHeight();
            if (currentHeight > 0) {
                liveBestChainHeight = currentHeight;
            }
        }
    }

    private void detachWalletListeners() {
        Wallet wallet = observedWallet;
        if (wallet != null) {
            if (walletChangeListener != null) {
                wallet.removeChangeEventListener(walletChangeListener);
            }
            if (confidenceEventListener != null) {
                wallet.removeTransactionConfidenceEventListener(confidenceEventListener);
            }
        }

        BlockChain blockChain = observedBlockChain;
        if (blockChain != null) {
            if (newBestBlockListener != null) {
                blockChain.removeNewBestBlockListener(newBestBlockListener);
            }
            if (reorganizeListener != null) {
                blockChain.removeReorganizeListener(reorganizeListener);
            }
        }

        observedWallet = null;
        walletChangeListener = null;
        confidenceEventListener = null;
        observedBlockChain = null;
        newBestBlockListener = null;
        reorganizeListener = null;
    }

    private void onBestChainChanged(int eventHeight, boolean reorganized) {
        if (!activityResumed) {
            return;
        }

        if (eventHeight > 0) {
            pendingBestChainHeight.set(eventHeight);
        }
        if (reorganized) {
            reorganizeRefreshPending.set(true);
        }
        if (chainHeightUpdateScheduled.compareAndSet(false, true)) {
            detailHandler.postDelayed(chainHeightUpdateTask, 50L);
        }
    }

    private void scheduleDetailRefresh(long delayMillis) {
        if (!activityResumed || isFinishing() || isDestroyed()) {
            return;
        }
        detailHandler.removeCallbacks(detailRefreshTask);
        detailHandler.postDelayed(detailRefreshTask, Math.max(0L, delayMillis));
    }

    /** Reload the selected transaction off the UI thread after wallet/confidence changes. */
    private void loadTransaction() {
        if (TextUtils.isEmpty(txid)) {
            showUnavailable(R.string.transaction_detail_unavailable);
            return;
        }

        final long generation = detailLoadGeneration.incrementAndGet();
        final boolean accountXpubScope = getIntent().getBooleanExtra(
                EXTRA_ACCOUNT_XPUB_SCOPE, false);
        try {
            detailExecutor.execute(() -> {
                try {
                    Wallet wallet = MainActivityPresenter.getActiveWallet();
                    if (wallet == null) {
                        throw new LocalizedErrors.IllegalStateException(R.string.wallet_not_ready);
                    }
                    Transaction transaction = findTransaction(wallet, Sha256Hash.wrap(txid));
                    DetailData data = transaction == null ? null
                            : prepareDetail(transaction, wallet, accountXpubScope);
                    runOnUiThread(() -> {
                        if (generation != detailLoadGeneration.get()
                                || isFinishing() || isDestroyed()) {
                            return;
                        }
                        int scrollY = transactionDetailScroll == null
                                ? 0 : transactionDetailScroll.getScrollY();
                        render(data);
                        if (transactionDetailScroll != null) {
                            transactionDetailScroll.post(() ->
                                    transactionDetailScroll.scrollTo(0, scrollY));
                        }
                    });
                } catch (Exception error) {
                    String message = LocalizedErrors.resolve(this, error);
                    runOnUiThread(() -> {
                        if (generation != detailLoadGeneration.get()
                                || isFinishing() || isDestroyed()) {
                            return;
                        }
                        showUnavailable(getString(
                                R.string.transaction_detail_failed,
                                message));
                    });
                }
            });
        } catch (RejectedExecutionException ignored) {
            // The activity is already being destroyed.
        }
    }

    private Transaction findTransaction(Wallet wallet, Sha256Hash wanted) {
        for (Transaction transaction : wallet.getTransactions(true)) {
            if (wanted.equals(transaction.getTxId())) {
                return transaction;
            }
        }
        return null;
    }

    private DetailData prepareDetail(
            Transaction transaction, Wallet wallet, boolean accountXpubScope) throws Exception {
        // Account-xpub history is aggregated across all receive/change scripts for the
        // imported xpubs. Its detail view must use that same scope, not whichever address
        // happens to be selected in the Main or Send screen.
        Set<Script> selectedScopeScripts = accountXpubScope
                ? AccountXpubStore.importedAccountScripts(this, wallet) : null;
        Script selectedWatchScript = accountXpubScope
                ? null : WalletSelection.findSelectedScript(this, wallet);
        Script selectedImportedScript = !accountXpubScope && selectedWatchScript == null
                ? WalletSelection.findSelectedImportedScript(this, wallet) : null;
        Script selectedScopeScript = selectedWatchScript != null
                ? selectedWatchScript : selectedImportedScript;
        // bitcoinj may leave prevouts disconnected on restored or Request transactions.
        // Build one index so the display can resolve every input by outpoint.
        java.util.Map<Sha256Hash, Transaction> walletTransactions = indexWalletTransactions(wallet);

        Coin received;
        Coin sent;
        if (selectedScopeScripts != null) {
            received = TransactionMapper.valueReceivedForScripts(
                    transaction, selectedScopeScripts);
            sent = TransactionMapper.valueSentFromScripts(
                    walletTransactions, transaction, selectedScopeScripts);
        } else if (selectedScopeScript != null) {
            received = TransactionMapper.valueReceivedForScript(
                    transaction, selectedScopeScript);
            sent = TransactionMapper.valueSentFromScript(
                    walletTransactions, transaction, selectedScopeScript);
        } else {
            // Main-wallet scope: bitcoinj's Wallet contains the imported and
            // watched scopes too, so use the same separated-scope calculation
            // as the transaction list instead of getValueSent*() directly.
            received = TransactionMapper.valueSentToMainWallet(this, wallet, transaction);
            sent = TransactionMapper.valueSentFromMainWallet(this, wallet, transaction);
        }

        Coin net = received.subtract(sent);
        boolean isReceived = net.isPositive();

        List<TxEntry> sentEntries;
        List<TxEntry> receivedEntries;
        List<TxEntry> fundsUsedEntries = new ArrayList<>();

        if (isReceived) {
            // Incoming: show where the value came from, then the outputs
            // that actually belong to this wallet scope.
            sentEntries = collectAllInputEntries(transaction, walletTransactions);
            receivedEntries = collectWalletOutputs(
                    transaction, wallet, selectedScopeScript, selectedScopeScripts);
        } else if (net.isNegative()) {
            // Outgoing: show the actual wallet inputs used, external recipients,
            // and wallet change as separate, auditable groups.
            fundsUsedEntries = collectOwnInputs(
                    transaction, wallet, selectedScopeScript, selectedScopeScripts, walletTransactions);
            sentEntries = collectExternalOutputs(
                    transaction, wallet, selectedScopeScript, selectedScopeScripts);
            receivedEntries = collectWalletOutputs(
                    transaction, wallet, selectedScopeScript, selectedScopeScripts);
        } else {
            sentEntries = collectAllInputEntries(transaction, walletTransactions);
            receivedEntries = collectAllOutputEntries(transaction);
        }

        // The sender/receiver card is a transaction-level summary, not a
        // first-address shortcut. Preserve address order, deduplicate repeated
        // addresses, and report the actual number of inputs/outputs. Detailed
        // amounts and script types remain in the existing entry cards below.
        String from;
        String to;
        if (isReceived) {
            from = summarizeCounterparties(
                    sentEntries, true, transaction.getInputs().size());
            to = summarizeCounterparties(
                    receivedEntries, false, receivedEntries.size());
        } else if (net.isNegative()) {
            from = summarizeCounterparties(
                    fundsUsedEntries, true, transaction.getInputs().size());
            to = summarizeCounterparties(
                    sentEntries, false, sentEntries.size());
        } else {
            from = summarizeCounterparties(
                    sentEntries, true, transaction.getInputs().size());
            to = summarizeCounterparties(
                    receivedEntries, false, transaction.getOutputs().size());
        }

        MainActivityPresenter activePresenter = MainActivityPresenter.getActivePresenter();
        int bestChainHeight = activePresenter == null
                ? 0 : activePresenter.getBestChainHeight();

        return new DetailData(
                isReceived,
                net,
                from,
                to,
                sentEntries,
                receivedEntries,
                fundsUsedEntries,
                buildTransactionRows(transaction, walletTransactions),
                canBoostFee(transaction, wallet, selectedWatchScript, accountXpubScope),
                transaction.getTxId().toString(),
                transaction,
                transaction.updateTime().isPresent()
                        ? transaction.updateTime().get().toEpochMilli() : -1L,
                getAppearedHeight(transaction),
                bestChainHeight);
    }

    private void render(DetailData data) {
        if (data == null) {
            showUnavailable(R.string.transaction_detail_unavailable);
            return;
        }

        liveTransaction = data.transaction;
        liveTransactionTimeMillis = data.transactionTimeMillis;
        liveAppearedHeight = data.appearedHeight;
        int activeBestHeight = MainActivityPresenter.getActiveBestChainHeight();
        liveBestChainHeight = activeBestHeight > 0
                ? activeBestHeight : data.bestChainHeight;

        boolean isSent = data.net.isNegative();
        transactionType.setText(isSent
                ? R.string.transaction_sent
                : data.isReceived ? R.string.transaction_received : R.string.transaction_generic);
        transactionAmount.setText(formatSigned(data.net));

        setLabeledAddress(transactionFrom, R.string.transaction_from_label, data.from);
        setLabeledAddress(transactionTo, R.string.transaction_to_label, data.to);

        renderTransactionRows(data.detailRows);

        if (isSent) {
            sentDetailsTitle.setText(R.string.sent_details_title);
            receivedDetailsTitle.setText(R.string.change_details_title);
            renderEntries(sentDetailsRows, data.sentEntries, R.string.sent_recipients_total);
            renderEntries(fundsUsedDetailsRows, data.fundsUsedEntries, R.string.transaction_funds_used_total);
            renderEntries(receivedDetailsRows, data.receivedEntries, R.string.change_returned_total);
        } else if (data.isReceived) {
            fundsUsedDetailsCard.setVisibility(View.GONE);
            sentDetailsTitle.setText(R.string.received_from_title);
            receivedDetailsTitle.setText(R.string.received_by_wallet_title);
            renderEntries(sentDetailsRows, data.sentEntries, R.string.received_from_total);
            renderEntries(receivedDetailsRows, data.receivedEntries, R.string.received_by_wallet_total);
        } else {
            fundsUsedDetailsCard.setVisibility(View.GONE);
            sentDetailsTitle.setText(R.string.transaction_inputs_title);
            receivedDetailsTitle.setText(R.string.transaction_outputs_title);
            renderEntries(sentDetailsRows, data.sentEntries, R.string.transaction_total_from);
            renderEntries(receivedDetailsRows, data.receivedEntries, R.string.transaction_total_to);
        }

        // Apply one consistent rule to every optional detail card: show it when
        // at least one entry contains a real address, script/type, or amount.
        // Placeholder-only lists are hidden; mixed lists remain complete and
        // render unavailable fields explicitly for each unresolved entry.
        boolean hasSentDetails = hasUsefulEntries(data.sentEntries);
        boolean hasReceivedDetails = hasUsefulEntries(data.receivedEntries);
        boolean hasFundsUsedDetails = hasUsefulEntries(data.fundsUsedEntries);
        sentDetailsCard.setVisibility(hasSentDetails ? View.VISIBLE : View.GONE);
        receivedDetailsCard.setVisibility(hasReceivedDetails ? View.VISIBLE : View.GONE);
        fundsUsedDetailsCard.setVisibility(
                isSent && hasFundsUsedDetails ? View.VISIBLE : View.GONE);
        if (!hasSentDetails) sentDetailsRows.removeAllViews();
        if (!hasReceivedDetails) receivedDetailsRows.removeAllViews();
        if (!hasFundsUsedDetails) fundsUsedDetailsRows.removeAllViews();
        TextViewUtils.setTextIfChanged(transactionIdValue, data.txid);
        boostFeeButton.setVisibility(data.canBoost ? View.VISIBLE : View.GONE);
        boostFeeButton.setEnabled(true);
        updateLiveMetadataRows();
    }

    private boolean canBoostFee(
            Transaction transaction, Wallet wallet, Script selectedWatchScript,
            boolean accountXpubScope) {
        if (transaction == null || wallet == null || accountXpubScope
                || selectedWatchScript != null || wallet.isWatching() || !transaction.isPending()) {
            return false;
        }
        Script selectedImportedScript = WalletSelection.findSelectedImportedScript(this, wallet);
        if (selectedImportedScript != null) {
            String address = WalletSelection.getSelectedImportedAddress(this);
            if (address == null
                    || !WalletAddressType.isNativelySpendable(
                    ImportedWalletStore.getAddressType(this, address))) {
                return false;
            }
        }
        return findSpendableOutput(
                wallet, transaction, Coin.ZERO, selectedImportedScript) != null;
    }

    private void showBoostFeeDialog() {
        if (TextUtils.isEmpty(txid)) return;
        if (MainActivityPresenter.getActiveWallet() == null) {
            Toast.makeText(this, R.string.wallet_not_ready, Toast.LENGTH_SHORT).show();
            return;
        }

        View box = getLayoutInflater().inflate(R.layout.dialog_fee_boost, null);
        EditText input = box.findViewById(R.id.feeBoostInput);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.fee_boost_title)
                .setMessage(R.string.fee_boost_description)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.fee_boost_action, null)
                .create();

        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String text = input.getText().toString().trim();
                    double parsed;
                    try {
                        parsed = Double.parseDouble(text);
                        if (!Double.isFinite(parsed) || parsed <= 0 || parsed > 100000) {
                            throw new NumberFormatException();
                        }
                    } catch (NumberFormatException error) {
                        input.setError(getString(R.string.fee_boost_invalid_fee));
                        return;
                    }
                    int feeRate = (int) Math.ceil(parsed);
                    dialog.dismiss();
                    boostFee(feeRate);
                }));
        dialog.show();
    }

    private void boostFee(int targetFeeRateSatVb) {
        boostFeeButton.setEnabled(false);
        new Thread(() -> {
            try {
                Wallet wallet = MainActivityPresenter.getActiveWallet();
                if (wallet == null) {
                    throw new LocalizedErrors.IllegalStateException(R.string.wallet_not_ready);
                }
                org.bitcoinj.core.TransactionBroadcast broadcast;
                synchronized (wallet) {
                    Script selectedWatchScript = WalletSelection.findSelectedScript(this, wallet);
                    if (selectedWatchScript != null || wallet.isWatching()) {
                        throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_watch_only);
                    }
                    Script selectedImportedScript =
                            WalletSelection.findSelectedImportedScript(this, wallet);
                    String selectedImportedAddress =
                            WalletSelection.getSelectedImportedAddress(this);
                    if (selectedImportedScript != null) {
                        if (selectedImportedAddress == null
                                || !WalletAddressType.isNativelySpendable(
                                ImportedWalletStore.getAddressType(
                                        this, selectedImportedAddress))) {
                            throw new IllegalStateException(
                                    getString(R.string.fee_boost_watch_only));
                        }
                    }
                    if (wallet.isEncrypted() && !WalletSecurity.isSessionValid(wallet)) {
                        throw new LocalizedErrors.IllegalStateException(R.string.wallet_locked);
                    }

                    Transaction parent = wallet.getTransaction(Sha256Hash.wrap(txid));
                    if (parent == null || !parent.isPending()) {
                        throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_unavailable);
                    }

                    Coin parentFee = safeFee(parent);
                    if (parentFee == null || parentFee.isNegative()) {
                        throw new LocalizedErrors.IllegalStateException(R.string.transaction_fee_unavailable);
                    }

                    long parentVbytes = Math.max(1L, parent.getVsize());
                    long currentRate = (parentFee.value + parentVbytes - 1L) / parentVbytes;
                    if (targetFeeRateSatVb <= currentRate) {
                        throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_fee_not_higher);
                    }

                    Transaction child = null;
                    java.util.Set<Script> importedScripts = selectedImportedScript == null
                            ? WalletSelection.getImportedScripts(this, wallet)
                            : java.util.Collections.emptySet();
                    for (TransactionOutput candidate : parent.getOutputs()) {
                        if (!isFeeBoostCandidate(
                                wallet, candidate, selectedImportedScript, importedScripts)) {
                            continue;
                        }

                        Transaction probe = createFeeBoostTransaction(
                                wallet, candidate, candidate.getValue().subtract(Coin.valueOf(1)),
                                wallet.getNetworkParameters(), selectedImportedAddress);
                        Coin minimumOutput = Coin.valueOf(TransactionPolicy.minimumNonDustValue(
                                probe.getOutput(0).getScriptPubKey()));
                        if (probe.getOutput(0).getValue().compareTo(minimumOutput) < 0) {
                            continue;
                        }

                        Coin childFee = Coin.valueOf(1);
                        for (int pass = 0; pass < 5; pass++) {
                            Coin childValue = candidate.getValue().subtract(childFee);
                            if (childValue.compareTo(minimumOutput) < 0) {
                                probe = null;
                                break;
                            }

                            probe = createFeeBoostTransaction(
                                    wallet, candidate, childValue, wallet.getNetworkParameters(),
                                    selectedImportedAddress);
                            SendRequest request = SendRequest.forTx(probe);
                            request.aesKey = WalletSecurity.getSessionKey();
                            request.signInputs = true;
                            wallet.signTransaction(request);

                            Coin actualChildFee = safeFee(probe);
                            if (actualChildFee == null || actualChildFee.isNegative()) {
                                probe = null;
                                break;
                            }

                            long childVbytes = Math.max(1L, probe.getVsize());
                            Coin required = requiredChildFee(
                                    parentFee, parentVbytes, targetFeeRateSatVb, childVbytes);
                            if (actualChildFee.compareTo(required) >= 0
                                    && isPackageFeeAtTarget(parentFee, parentVbytes,
                                    actualChildFee, childVbytes, targetFeeRateSatVb)) {
                                child = probe;
                                break;
                            }

                            childFee = required;
                        }

                        if (child != null) {
                            break;
                        }
                    }

                    if (child == null) {
                        throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_insufficient_funds);
                    }

                    Coin childFee = safeFee(child);
                    if (childFee == null || childFee.isNegative()) {
                        throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_invalid_child_fee);
                    }

                    long parentVbytesFinal = Math.max(1L, parent.getVsize());
                    long childVbytesFinal = Math.max(1L, child.getVsize());
                    if (!isPackageFeeAtTarget(parentFee, parentVbytesFinal,
                            childFee, childVbytesFinal, targetFeeRateSatVb)) {
                        throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_fee_too_low);
                    }

                    child.setPurpose(Transaction.Purpose.RAISE_FEE);
                    ensureNoRbf(child);
                    Transaction.verify(wallet.getNetworkParameters().network(), child);

                    broadcast = MainActivityPresenter.commitAndBroadcastTransaction(child);
                }

                // Do not hold the wallet monitor while waiting for relay confirmation.
                try {
                    broadcast.awaitRelayed().get(15, TimeUnit.SECONDS);
                } catch (TimeoutException ignored) {
                    // Relay confirmation is advisory; the transaction was already broadcast.
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }

                runOnUiThread(() -> {
                    Toast.makeText(this, R.string.fee_boost_success, Toast.LENGTH_LONG).show();
                    loadTransaction();
                });
            } catch (Exception error) {
                String message = LocalizedErrors.resolve(this, error);
                runOnUiThread(() -> {
                    boostFeeButton.setEnabled(true);
                    Toast.makeText(this,
                            getString(R.string.fee_boost_failed,
                                    message),
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "fee-boost").start();
    }

    private void ensureNoRbf(Transaction transaction) {
        for (TransactionInput input : transaction.getInputs()) {
            if (input.isOptInFullRBF()) {
                throw new LocalizedErrors.IllegalStateException(R.string.fee_boost_rbf_not_allowed);
            }
        }
    }

    private Transaction createFeeBoostTransaction(
            Wallet wallet, TransactionOutput parentOutput, Coin childValue,
            org.bitcoinj.core.NetworkParameters parameters, String selectedImportedAddress) {
        Transaction child = new Transaction(parameters);
        child.addInput(parentOutput);
        Address changeAddress = selectedImportedAddress == null
                ? wallet.freshAddress(org.bitcoinj.wallet.KeyChain.KeyPurpose.CHANGE)
                : Address.fromString(parameters, selectedImportedAddress);
        child.addOutput(childValue, changeAddress);
        child.setPurpose(Transaction.Purpose.RAISE_FEE);
        return child;
    }

    private Coin requiredChildFee(
            Coin parentFee, long parentVbytes, long targetRateSatVb, long childVbytes) {
        long packageVbytes = Math.addExact(parentVbytes, Math.max(1L, childVbytes));
        long requiredPackageFee = Math.multiplyExact(packageVbytes, targetRateSatVb);
        long requiredChildFee = requiredPackageFee - parentFee.value;
        return Coin.valueOf(Math.max(1L, requiredChildFee));
    }

    private boolean isPackageFeeAtTarget(
            Coin parentFee, long parentVbytes, Coin childFee, long childVbytes,
            long targetRateSatVb) {
        long packageVbytes = Math.addExact(parentVbytes, Math.max(1L, childVbytes));
        long actualPackageFee = Math.addExact(parentFee.value, childFee.value);
        long requiredPackageFee = Math.multiplyExact(packageVbytes, targetRateSatVb);
        return actualPackageFee >= requiredPackageFee;
    }

    private TransactionOutput findSpendableOutput(
            Wallet wallet, Transaction transaction, Coin minimumOutputValue,
            Script selectedImportedScript) {
        java.util.Set<Script> importedScripts = selectedImportedScript == null
                ? WalletSelection.getImportedScripts(this, wallet)
                : java.util.Collections.emptySet();
        for (TransactionOutput output : transaction.getOutputs()) {
            if (!isFeeBoostCandidate(wallet, output, selectedImportedScript, importedScripts)) {
                continue;
            }
            // A CPFP child must leave a non-dust output after paying at least 1 sat
            // of child fee. Do not use DEFAULT_TX_FEE here: a small imported-wallet
            // change output can still be valid for CPFP even when it is below that
            // default fee amount. The actual target fee is checked when building the
            // child and will reject the boost if the selected target cannot fit.
            Coin minimumChildValue = Coin.valueOf(TransactionPolicy.minimumNonDustValue(
                    output.getScriptPubKey()));
            Coin requiredValue = minimumChildValue.add(Coin.SATOSHI);
            if (output.getValue().isGreaterThan(minimumOutputValue)
                    && output.getValue().isGreaterThan(requiredValue)) {
                return output;
            }
        }
        return null;
    }

    private boolean isFeeBoostCandidate(
            Wallet wallet, TransactionOutput output, Script selectedImportedScript,
            java.util.Set<Script> importedScripts) {
        if (output == null || !output.isAvailableForSpending()
                || !output.getValue().isPositive()) {
            return false;
        }

        Script outputScript = output.getScriptPubKey();
        if (selectedImportedScript != null) {
            // Imported wallets are backed by keys held in the same bitcoinj wallet,
            // but bitcoinj does not always classify imported P2WPKH/P2SH-P2WPKH
            // outputs as wallet-owned through output.isMine(wallet). Ownership for
            // the selected imported wallet is therefore the exact registered script.
            return selectedImportedScript.equals(outputScript);
        }

        return output.isMine(wallet)
                && !WalletSelection.isWatchedOutput(wallet, output)
                && !importedScripts.contains(outputScript);
    }

    private List<RowData> buildTransactionRows(
            Transaction transaction, java.util.Map<Sha256Hash, Transaction> walletTransactions) {
        List<RowData> rows = new ArrayList<>();
        TransactionConfidence confidence = transaction.getConfidence();
        int depth = confidence == null ? 0 : confidence.getDepthInBlocks();

        rows.add(new RowData(getString(R.string.transaction_status_label), status(transaction)));

        Coin fee = safeFee(transaction, walletTransactions);
        rows.add(new RowData(
                getString(R.string.transaction_fee_label),
                fee == null ? getString(R.string.value_unavailable_placeholder) : MoneyFormatter.format(this, fee)));

        int size = transaction.bitcoinSerialize().length;
        long weight = getWeightUnits(transaction, size);
        long vbytes = (weight + 3L) / 4L;
        long feeRate = fee == null || vbytes <= 0L ? 0L : Math.max(0L, fee.value / vbytes);
        rows.add(new RowData(
                getString(R.string.transaction_size_weight_label),
                getString(R.string.transaction_size_weight,
                        getResources().getQuantityString(R.plurals.transaction_size_value, size, size), weight, feeRate)));

        int appearedHeight = getAppearedHeight(transaction);
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        int bestHeight = presenter == null ? 0 : presenter.getBestChainHeight();
        String confirmations = depth > 0 && appearedHeight > 0 && bestHeight > 0
                ? getString(R.string.transaction_height_pair,
                        getResources().getQuantityString(R.plurals.ui_quantity_confirmations, depth, depth),
                        appearedHeight, bestHeight)
                : String.valueOf(depth);
        rows.add(new RowData(getString(R.string.transaction_confirmations_label), confirmations));
        rows.add(new RowData(getString(R.string.transaction_time_label), formatTime(transaction)));
        rows.add(new RowData(getString(R.string.transaction_current_time_label), formatNow()));
        rows.add(new RowData(getString(R.string.transaction_age_label), formatAge(transaction)));
        rows.add(new RowData(getString(R.string.transaction_version_label), String.valueOf(transaction.getVersion())));
        return rows;
    }

    /**
     * Summarizes every known source/recipient address for the sender/receiver
     * card. Each transaction input or output is counted, but repeated addresses
     * are listed only once. Unresolved addresses are shown explicitly and are
     * never replaced with a guessed first address.
     */
    private String summarizeCounterparties(
            List<TxEntry> entries, boolean inputs, int actualItemCount) {
        int itemCount = Math.max(0, actualItemCount);
        if (entries == null) entries = java.util.Collections.emptyList();
        if (itemCount == 0 && entries.isEmpty()) {
            return getString(R.string.transaction_unknown_address);
        }

        Set<String> uniqueAddresses = new LinkedHashSet<>();
        boolean hasUnknownAddress = itemCount > entries.size();
        for (TxEntry entry : entries) {
            if (entry == null || TextUtils.isEmpty(entry.address)) {
                hasUnknownAddress = true;
                continue;
            }
            String address = entry.address.trim();
            if (address.isEmpty()
                    || address.equals(getString(R.string.transaction_unknown_address))) {
                hasUnknownAddress = true;
                continue;
            }
            uniqueAddresses.add(address);
        }

        String summary;
        String itemCountLabel = getResources().getQuantityString(
                inputs ? R.plurals.ui_quantity_inputs : R.plurals.ui_quantity_outputs,
                itemCount, itemCount);
        if (inputs) {
            if (uniqueAddresses.isEmpty()) {
                summary = getString(R.string.transaction_from_unknown_summary, itemCountLabel);
            } else {
                String addressCount = getResources().getQuantityString(
                        hasUnknownAddress ? R.plurals.ui_quantity_known_addresses
                                : R.plurals.ui_quantity_addresses,
                        uniqueAddresses.size(), uniqueAddresses.size());
                summary = getString(hasUnknownAddress
                                ? R.string.transaction_from_partial_summary
                                : R.string.transaction_from_summary,
                        addressCount, itemCountLabel);
            }
        } else {
            if (uniqueAddresses.isEmpty()) {
                summary = getString(R.string.transaction_to_unknown_summary, itemCountLabel);
            } else {
                String addressCount = getResources().getQuantityString(
                        hasUnknownAddress ? R.plurals.ui_quantity_known_recipient_addresses
                                : R.plurals.ui_quantity_recipient_addresses,
                        uniqueAddresses.size(), uniqueAddresses.size());
                summary = getString(hasUnknownAddress
                                ? R.string.transaction_to_partial_summary
                                : R.string.transaction_to_summary,
                        addressCount, itemCountLabel);
            }
        }

        StringBuilder value = new StringBuilder(summary);
        for (String address : uniqueAddresses) {
            value.append('\n').append(address);
        }
        if (hasUnknownAddress) {
            value.append('\n').append(getString(R.string.transaction_unknown_address));
        }
        return value.toString();
    }

    /**
     * Keeps the label visually secondary while the actual address remains the
     * primary content of the row. Both colors come from the active Android
     * theme so light/dark mode stays consistent with the rest of the screen.
     */
    private void setLabeledAddress(TextView view, int labelResId, String value) {
        String label = getString(labelResId) + ": ";
        String text = label + (value == null ? "" : value);
        SpannableString styled = new SpannableString(text);
        styled.setSpan(
                new ForegroundColorSpan(resolveThemeColor(android.R.attr.textColorSecondary)),
                0,
                label.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        view.setText(styled);
    }

    private int resolveThemeColor(int attr) {
        TypedArray attributes = obtainStyledAttributes(new int[] {attr});
        try {
            ColorStateList colors = attributes.getColorStateList(0);
            if (colors != null) {
                return colors.getColorForState(
                        transactionFrom == null
                                ? getWindow().getDecorView().getDrawableState()
                                : transactionFrom.getDrawableState(),
                        colors.getDefaultColor());
            }
            return attributes.getColor(0, android.graphics.Color.TRANSPARENT);
        } finally {
            attributes.recycle();
        }
    }

    private void renderTransactionRows(List<RowData> rows) {
        transactionDetailsRows.removeAllViews();
        currentTimeValueView = null;
        transactionAgeValueView = null;
        confirmationsValueView = null;
        for (RowData row : rows) {
            TextView valueView = addRow(row.label, row.value);
            if (TextUtils.equals(row.label, getString(R.string.transaction_current_time_label))) {
                currentTimeValueView = valueView;
            } else if (TextUtils.equals(row.label, getString(R.string.transaction_age_label))) {
                transactionAgeValueView = valueView;
            } else if (TextUtils.equals(row.label, getString(R.string.transaction_confirmations_label))) {
                confirmationsValueView = valueView;
            }
        }
    }

    /** Updates clock/age every second; block-height changes arrive through bitcoinj chain listeners. */
    private void updateLiveMetadataRows() {
        long now = System.currentTimeMillis();
        if (currentTimeValueView != null) {
            TextViewUtils.setTextIfChanged(currentTimeValueView, formatNow(now));
        }
        if (transactionAgeValueView != null) {
            TextViewUtils.setTextIfChanged(
                    transactionAgeValueView,
                    formatAge(liveTransactionTimeMillis, now));
        }

        if (liveTransaction == null || confirmationsValueView == null) {
            return;
        }

        TransactionConfidence confidence = liveTransaction.getConfidence();
        int depth = confidence == null ? 0 : Math.max(0, confidence.getDepthInBlocks());
        if (depth > 0 && liveAppearedHeight <= 0) {
            liveAppearedHeight = getAppearedHeight(liveTransaction);
        }

        String value = depth > 0 && liveAppearedHeight > 0 && liveBestChainHeight > 0
                ? getString(R.string.transaction_height_pair,
                        getResources().getQuantityString(R.plurals.ui_quantity_confirmations, depth, depth),
                        liveAppearedHeight, liveBestChainHeight)
                : String.valueOf(depth);
        TextViewUtils.setTextIfChanged(confirmationsValueView, value);
    }

    private void renderEntries(LinearLayout container, List<TxEntry> entries, int totalString) {
        container.removeAllViews();
        Coin total = sum(entries);
        int knownAmounts = 0;
        for (TxEntry entry : entries) if (entry.amountKnown) knownAmounts++;

        TextView summary = (TextView) getLayoutInflater().inflate(
                R.layout.item_transaction_summary, container, false);
        if (totalString == R.string.received_from_total && knownAmounts < entries.size()) {
            summary.setText(getString(R.string.received_from_partial_total,
                    MoneyFormatter.format(this, total), knownAmounts,
                    getResources().getQuantityString(R.plurals.ui_quantity_inputs,
                            entries.size(), entries.size())));
        } else if (totalString == R.string.transaction_funds_used_total) {
            summary.setText(getString(R.string.transaction_funds_used_total,
                    MoneyFormatter.format(this, total),
                    getResources().getQuantityString(R.plurals.ui_quantity_inputs,
                            entries.size(), entries.size())));
        } else {
            summary.setText(getString(totalString, MoneyFormatter.format(this, total), entries.size()));
        }
        container.addView(summary);

        for (TxEntry entry : entries) {
            View row = getLayoutInflater().inflate(
                    R.layout.item_transaction_entry, container, false);
            TextView address = row.findViewById(R.id.transactionEntryAddress);
            TextViewUtils.configureSelectableMiddleEllipsis(address);
            TextView amount = row.findViewById(R.id.transactionEntryAmount);
            TextViewUtils.setTextIfChanged(address, entry.address + " (" + entry.type + ")");
            amount.setText(entry.amountKnown
                    ? MoneyFormatter.format(this, entry.amount)
                    : getString(R.string.transaction_value_unknown));
            container.addView(row);
        }
    }

    /**
     * An incoming transaction may contain placeholder rows when bitcoinj has
     * not connected the input prevout and the parent transaction is unavailable.
     * Such rows are useful only if at least an address or an amount is known.
     */
    private boolean hasUsefulEntries(List<TxEntry> entries) {
        if (entries == null || entries.isEmpty()) return false;
        String unknownAddress = getString(R.string.transaction_unknown_address);
        String unknownType = getString(R.string.transaction_type_unknown);
        for (TxEntry entry : entries) {
            if (entry == null) continue;
            boolean knownAddress = !TextUtils.isEmpty(entry.address)
                    && !unknownAddress.equals(entry.address.trim());
            boolean knownType = !TextUtils.isEmpty(entry.type)
                    && !unknownType.equals(entry.type.trim());
            if (knownAddress || knownType || entry.amountKnown) return true;
        }
        return false;
    }

    private List<TxEntry> collectOwnInputs(
            Transaction transaction, Wallet wallet, Script selectedWatchScript,
            Set<Script> selectedScopeScripts,
            java.util.Map<Sha256Hash, Transaction> walletTransactions) {
        List<TxEntry> result = new ArrayList<>();
        for (TransactionInput input : transaction.getInputs()) {
            TransactionOutput output = connectedOutput(input, walletTransactions);
            if (output == null || !belongsToSelectedWallet(
                    output, wallet, selectedWatchScript, selectedScopeScripts)) {
                continue;
            }
            result.add(new TxEntry(addressOf(output), scriptType(output), output.getValue()));
        }
        return result;
    }

    private List<TxEntry> collectAllInputEntries(
            Transaction transaction, java.util.Map<Sha256Hash, Transaction> walletTransactions) {
        List<TxEntry> result = new ArrayList<>();
        for (TransactionInput input : transaction.getInputs()) {
            TransactionOutput output = connectedOutput(input, walletTransactions);
            if (output != null) {
                result.add(new TxEntry(addressOf(output), scriptType(output), output.getValue(), true));
                continue;
            }

            Coin value = input.getValue();
            boolean amountKnown = value != null && !value.isZero();
            String senderAddress = senderAddressFromInput(input);
            if (TextUtils.isEmpty(senderAddress)) {
                senderAddress = getString(R.string.transaction_unknown_address);
            }
            String type = amountKnown
                    ? getString(R.string.transaction_type_input)
                    : getString(R.string.transaction_type_unknown);
            result.add(new TxEntry(
                    senderAddress, type, amountKnown ? value : Coin.ZERO, amountKnown));
        }
        return result;
    }

    private String senderAddressFromInput(TransactionInput input) {
        try {
            Method method = input.getClass().getMethod("getFromAddress");
            Object value = method.invoke(input);
            return value == null ? null : value.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private List<TxEntry> collectAllOutputEntries(Transaction transaction) {
        List<TxEntry> result = new ArrayList<>();
        for (TransactionOutput output : transaction.getOutputs()) {
            result.add(new TxEntry(addressOf(output), scriptType(output), output.getValue()));
        }
        return result;
    }

    private List<TxEntry> collectExternalOutputs(
            Transaction transaction, Wallet wallet, Script selectedWatchScript,
            Set<Script> selectedScopeScripts) {
        List<TxEntry> result = new ArrayList<>();
        for (TransactionOutput output : transaction.getOutputs()) {
            if (!belongsToSelectedWallet(
                    output, wallet, selectedWatchScript, selectedScopeScripts)) {
                result.add(new TxEntry(addressOf(output), scriptType(output), output.getValue()));
            }
        }
        return result;
    }

    private List<TxEntry> collectWalletOutputs(
            Transaction transaction, Wallet wallet, Script selectedWatchScript,
            Set<Script> selectedScopeScripts) {
        List<TxEntry> result = new ArrayList<>();
        for (TransactionOutput output : transaction.getOutputs()) {
            if (belongsToSelectedWallet(
                    output, wallet, selectedWatchScript, selectedScopeScripts)) {
                result.add(new TxEntry(addressOf(output), scriptType(output), output.getValue()));
            }
        }
        return result;
    }

    private boolean belongsToSelectedWallet(
            TransactionOutput output, Wallet wallet, Script selectedScopeScript,
            Set<Script> selectedScopeScripts) {
        if (output == null) return false;
        if (selectedScopeScripts != null) {
            return selectedScopeScripts.contains(output.getScriptPubKey());
        }
        return TransactionMapper.belongsToSelectedWalletScope(
                this, wallet, output, selectedScopeScript);
    }

    private java.util.Map<Sha256Hash, Transaction> indexWalletTransactions(Wallet wallet) {
        java.util.Map<Sha256Hash, Transaction> result = new java.util.HashMap<>();
        for (Transaction value : wallet.getTransactions(true)) {
            result.put(value.getTxId(), value);
        }
        return result;
    }

    private TransactionOutput connectedOutput(TransactionInput input) {
        if (input == null) return null;
        try {
            return input.getConnectedOutput();
        } catch (Exception ignored) {
            return null;
        }
    }

    private TransactionOutput connectedOutput(
            TransactionInput input, java.util.Map<Sha256Hash, Transaction> walletTransactions) {
        TransactionOutput connected = connectedOutput(input);
        if (connected != null || input == null || walletTransactions == null) return connected;

        try {
            org.bitcoinj.core.TransactionOutPoint outpoint = input.getOutpoint();
            if (outpoint == null || outpoint.hash() == null) return null;
            Transaction parent = walletTransactions.get(outpoint.hash());
            if (parent == null) return null;
            long index = outpoint.index();
            if (index < 0 || index >= parent.getOutputs().size()) return null;
            return parent.getOutput((int) index);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String addressOf(TransactionOutput output) {
        try {
            return output.getScriptPubKey()
                    .getToAddress(MainActivityPresenter.getActiveParameters())
                    .toString();
        } catch (Exception ignored) {
            return getString(R.string.transaction_unknown_address);
        }
    }

    private String scriptType(TransactionOutput output) {
        Object type = output.getScriptPubKey().getScriptType();
        return type == null ? getString(R.string.transaction_type_unknown) : type.toString();
    }

    private Coin sum(List<TxEntry> entries) {
        Coin total = Coin.ZERO;
        for (TxEntry entry : entries) {
            total = total.add(entry.amount);
        }
        return total;
    }

    private String formatSigned(Coin net) {
        if (net.isPositive()) return "+" + MoneyFormatter.format(this, net);
        return MoneyFormatter.format(this, net);
    }

    private Coin safeFee(Transaction transaction) {
        try {
            return transaction.getFee();
        } catch (Exception ignored) {
            return null;
        }
    }

    private Coin safeFee(
            Transaction transaction, java.util.Map<Sha256Hash, Transaction> walletTransactions) {
        // Derive the fee from the actual prevouts when bitcoinj has not connected
        // every input yet. Only report a derived fee when every input value is known.
        if (transaction != null && !transaction.getInputs().isEmpty()) {
            Coin inputTotal = Coin.ZERO;
            int knownInputs = 0;
            for (TransactionInput input : transaction.getInputs()) {
                TransactionOutput previous = connectedOutput(input, walletTransactions);
                Coin value = previous != null ? previous.getValue() : input.getValue();
                if (value != null && !value.isZero()) {
                    inputTotal = inputTotal.add(value);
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
        }
        return safeFee(transaction);
    }

    private long getWeightUnits(Transaction transaction, int size) {
        try {
            Method method = transaction.getClass().getMethod("getWeight");
            Object value = method.invoke(transaction);
            if (value instanceof Number) return ((Number) value).longValue();
        } catch (Exception ignored) {
        }
        return size * 4L;
    }

    private int getAppearedHeight(Transaction transaction) {
        try {
            TransactionConfidence confidence = transaction.getConfidence();
            if (confidence == null) return 0;
            Method method = confidence.getClass().getMethod("getAppearedAtChainHeight");
            Object value = method.invoke(confidence);
            return value instanceof Number ? ((Number) value).intValue() : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private String status(Transaction transaction) {
        TransactionConfidence confidence = transaction.getConfidence();
        if (confidence != null && confidence.getDepthInBlocks() > 0) {
            return getString(R.string.transaction_state_confirmed);
        }
        if (confidence != null
                && confidence.getConfidenceType() == TransactionConfidence.ConfidenceType.DEAD) {
            return getString(R.string.transaction_state_dead);
        }
        return getString(R.string.transaction_state_pending);
    }

    private String formatTime(Transaction transaction) {
        if (!transaction.updateTime().isPresent()) return getString(R.string.unknown_time);
        return new SimpleDateFormat(getString(R.string.date_time_pattern), Locale.getDefault())
                .format(Date.from(transaction.updateTime().get()));
    }

    private String formatNow() {
        return formatNow(System.currentTimeMillis());
    }

    private String formatNow(long timestampMillis) {
        return new SimpleDateFormat(getString(R.string.date_time_pattern), Locale.getDefault())
                .format(new Date(timestampMillis));
    }

    private String formatAge(Transaction transaction) {
        if (!transaction.updateTime().isPresent()) {
            return getString(R.string.value_unavailable_placeholder);
        }
        return formatAge(transaction.updateTime().get().toEpochMilli(), System.currentTimeMillis());
    }

    private String formatAge(long transactionTimeMillis, long nowMillis) {
        if (transactionTimeMillis < 0L) {
            return getString(R.string.value_unavailable_placeholder);
        }
        long age = Math.max(0L, nowMillis - transactionTimeMillis);
        long seconds = age / 1000L;
        if (seconds < 60L) {
            return getString(R.string.transaction_age_ago,
                    getResources().getQuantityString(R.plurals.transaction_age_seconds, (int) seconds, seconds));
        }
        String secondsPart = getResources().getQuantityString(R.plurals.transaction_age_seconds,
                (int) (seconds % 60L), seconds % 60L);
        if (seconds < 3600L) {
            long minutes = seconds / 60L;
            return getString(R.string.transaction_age_ago,
                    getResources().getQuantityString(R.plurals.transaction_age_minutes,
                            (int) minutes, minutes, secondsPart));
        }
        String minutesPart = getResources().getQuantityString(R.plurals.transaction_age_minutes,
                (int) ((seconds % 3600L) / 60L), (seconds % 3600L) / 60L, secondsPart);
        if (seconds < 86400L) {
            long hours = seconds / 3600L;
            return getString(R.string.transaction_age_ago,
                    getResources().getQuantityString(R.plurals.transaction_age_hours,
                            (int) hours, hours, minutesPart));
        }
        long days = seconds / 86400L;
        String hoursPart = getResources().getQuantityString(R.plurals.transaction_age_hours,
                (int) ((seconds % 86400L) / 3600L), (seconds % 86400L) / 3600L,
                minutesPart);
        return getString(R.string.transaction_age_ago,
                getResources().getQuantityString(R.plurals.transaction_age_days, (int) days, days, hoursPart));
    }

    private TextView addRow(String label, String value) {
        View row = getLayoutInflater().inflate(
                R.layout.item_transaction_detail_row, transactionDetailsRows, false);
        ((TextView) row.findViewById(R.id.transactionRowLabel)).setText(label);
        TextView rowValue = row.findViewById(R.id.transactionRowValue);
        TextViewUtils.configureSelectableMiddleEllipsis(rowValue);
        TextViewUtils.setTextIfChanged(rowValue, value);
        transactionDetailsRows.addView(row);
        return rowValue;
    }

    private void showUnavailable(String text) {
        liveTransaction = null;
        liveTransactionTimeMillis = -1L;
        liveAppearedHeight = 0;
        liveBestChainHeight = 0;
        currentTimeValueView = null;
        transactionAgeValueView = null;
        confirmationsValueView = null;
        transactionType.setText(R.string.transaction_detail_title);
        transactionAmount.setText(text);
        TextViewUtils.setTextIfChanged(transactionFrom, "");
        TextViewUtils.setTextIfChanged(transactionTo, "");
        transactionDetailsRows.removeAllViews();
        sentDetailsCard.setVisibility(View.GONE);
        receivedDetailsCard.setVisibility(View.GONE);
        TextViewUtils.setTextIfChanged(transactionIdValue, txid == null ? getString(R.string.value_unavailable_placeholder) : txid);
    }

    private void showUnavailable(int resource) {
        showUnavailable(getString(resource));
    }

    private void copyTxid() {
        if (TextUtils.isEmpty(txid)) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.transaction_id_clip_label), txid));
        Toast.makeText(this, R.string.transaction_id_copied, Toast.LENGTH_SHORT).show();
    }

    private static final class RowData {
        final String label;
        final String value;
        RowData(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    private static final class DetailData {
        final boolean isReceived;
        final Coin net;
        final String from;
        final String to;
        final List<TxEntry> sentEntries;
        final List<TxEntry> receivedEntries;
        final List<TxEntry> fundsUsedEntries;
        final List<RowData> detailRows;
        final boolean canBoost;
        final String txid;
        final Transaction transaction;
        final long transactionTimeMillis;
        final int appearedHeight;
        final int bestChainHeight;

        DetailData(boolean isReceived, Coin net, String from, String to,
                   List<TxEntry> sentEntries, List<TxEntry> receivedEntries,
                   List<TxEntry> fundsUsedEntries, List<RowData> detailRows,
                   boolean canBoost, String txid, Transaction transaction,
                   long transactionTimeMillis, int appearedHeight, int bestChainHeight) {
            this.isReceived = isReceived;
            this.net = net;
            this.from = from;
            this.to = to;
            this.sentEntries = sentEntries;
            this.receivedEntries = receivedEntries;
            this.fundsUsedEntries = fundsUsedEntries;
            this.detailRows = detailRows;
            this.canBoost = canBoost;
            this.txid = txid;
            this.transaction = transaction;
            this.transactionTimeMillis = transactionTimeMillis;
            this.appearedHeight = appearedHeight;
            this.bestChainHeight = bestChainHeight;
        }
    }

    private static final class TxEntry {
        final String address;
        final String type;
        final Coin amount;
        final boolean amountKnown;

        TxEntry(String address, String type, Coin amount) {
            this(address, type, amount, true);
        }

        TxEntry(String address, String type, Coin amount, boolean amountKnown) {
            this.address = address;
            this.type = type;
            this.amount = amount == null ? Coin.ZERO : amount;
            this.amountKnown = amountKnown;
        }
    }

}
