package wallet.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.RadioButton;
import android.widget.TextView;

import org.bitcoinj.script.Script;
import org.bitcoinj.wallet.Wallet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import wallet.core.WalletAddressType;
import wallet.core.WalletSelection;
import wallet.main.R;
import wallet.network.NetworkConfig;
import wallet.storage.ImportedWalletStore;
import wallet.watchonly.AccountXpubStore;

/** Recycled wallet-selector rows and a per-wallet cache of the selector's immutable data. */
public final class WalletSelectorAdapter extends BaseAdapter {
    public static final int KIND_MAIN = 0;
    public static final int KIND_IMPORTED = 1;
    public static final int KIND_WATCH = 2;
    public static final int KIND_GROUP = 3;

    public static final class Entry {
        public final int kind;
        public final String address;
        public final String sourceLabel;

        public Entry(int kind, String address, String sourceLabel) {
            this.kind = kind;
            this.address = address;
            this.sourceLabel = sourceLabel;
        }
    }

    private static final class CacheEntry {
        final Set<Script> watchedScripts;
        final List<String> importedAddresses;
        final Map<Script, String> accountLabels;
        final Set<Script> requestNestedScripts;
        final String localeTag;
        final List<Entry> entries;

        CacheEntry(Set<Script> watchedScripts, List<String> importedAddresses,
                   Map<Script, String> accountLabels, Set<Script> requestNestedScripts,
                   String localeTag, List<Entry> entries) {
            this.watchedScripts = new HashSet<>(watchedScripts);
            this.importedAddresses = new ArrayList<>(importedAddresses);
            this.accountLabels = new HashMap<>(accountLabels);
            this.requestNestedScripts = new HashSet<>(requestNestedScripts);
            this.localeTag = localeTag;
            this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
        }

        boolean matches(Set<Script> watched, List<String> imported,
                        Map<Script, String> labels, Set<Script> requestNested, String locale) {
            return watchedScripts.equals(watched)
                    && importedAddresses.equals(imported)
                    && accountLabels.equals(labels)
                    && requestNestedScripts.equals(requestNested)
                    && localeTag.equals(locale);
        }
    }

    private static final Map<Wallet, CacheEntry> ENTRY_CACHE = new WeakHashMap<>();

    private final Context context;
    private final List<Entry> entries;
    private final String networkLabel;
    private final String mainAddress;
    private final int checkedPosition;
    private final LayoutInflater inflater;

    public WalletSelectorAdapter(Context context, Wallet wallet, List<Entry> entries,
                                 String mainAddress, int checkedPosition) {
        this.context = context;
        this.entries = entries == null ? Collections.emptyList() : entries;
        this.networkLabel = NetworkConfig.displayName(context,
                AccountXpubStore.networkForWallet(wallet));
        this.mainAddress = mainAddress == null ? "" : mainAddress;
        this.checkedPosition = checkedPosition;
        this.inflater = LayoutInflater.from(context);
    }

    /** Builds selector metadata off the UI thread and reuses it until wallet scope changes. */
    public static List<Entry> loadEntries(Context context, Wallet wallet) throws Exception {
        if (context == null || wallet == null) return Collections.emptyList();
        // Resolve stale selections before the selector is shown; this can scan many
        // watched scripts, so keep it off the Android main thread with the rest of loading.
        WalletSelection.findSelectedScript(context, wallet);
        List<String> importedAddresses = WalletSelection.getImportedAddresses(context, wallet);
        List<Script> orderedWatchedScripts = new ArrayList<>(wallet.getWatchedScripts());
        Set<Script> watchedScripts = new HashSet<>(orderedWatchedScripts);
        Set<Script> requestNestedScripts = WalletSelection.getRequestNestedScripts(context, wallet);
        String localeTag = context.getResources().getConfiguration().getLocales().toLanguageTags();
        Map<Script, String> accountLabels;
        try {
            accountLabels = AccountXpubStore.accountLabelsByScript(context, wallet);
        } catch (Exception damagedMetadata) {
            accountLabels = Collections.emptyMap();
        }
        synchronized (ENTRY_CACHE) {
            CacheEntry cached = ENTRY_CACHE.get(wallet);
            if (cached != null && cached.matches(watchedScripts, importedAddresses,
                    accountLabels, requestNestedScripts, localeTag)) {
                return new ArrayList<>(cached.entries);
            }
        }

        List<Entry> result = new ArrayList<>();
        result.add(new Entry(KIND_MAIN, null, null));
        for (String address : importedAddresses) {
            result.add(new Entry(KIND_IMPORTED, address, null));
        }

        Map<String, List<Entry>> accountGroups = new LinkedHashMap<>();
        List<Entry> unlinkedEntries = new ArrayList<>();
        for (Script script : orderedWatchedScripts) {
            if (requestNestedScripts.contains(script)) continue;
            try {
                String address = script.getToAddress(wallet.getParams()).toString();
                String ownership = accountLabels.get(script);
                if (ownership == null || ownership.trim().isEmpty()) {
                    unlinkedEntries.add(new Entry(KIND_WATCH, address, null));
                } else {
                    int pathStart = ownership.lastIndexOf(" · m/");
                    String owner = pathStart > 0 ? ownership.substring(0, pathStart) : ownership;
                    String path = pathStart > 0 ? ownership.substring(pathStart + 3) : ownership;
                    accountGroups.computeIfAbsent(owner, ignored -> new ArrayList<>())
                            .add(new Entry(KIND_WATCH, address, path));
                }
            } catch (Exception ignored) {
                // One unsupported watched script must not hide the other selector entries.
            }
        }
        for (Map.Entry<String, List<Entry>> group : accountGroups.entrySet()) {
            result.add(new Entry(KIND_GROUP, null,
                    context.getString(R.string.wallet_selector_xpub_group, group.getKey())));
            result.addAll(group.getValue());
        }
        if (!unlinkedEntries.isEmpty()) {
            result.add(new Entry(KIND_GROUP, null, context.getString(
                    R.string.wallet_selector_unlinked_group,
                    NetworkConfig.displayName(context, AccountXpubStore.networkForWallet(wallet)))));
            result.addAll(unlinkedEntries);
        }

        synchronized (ENTRY_CACHE) {
            ENTRY_CACHE.put(wallet, new CacheEntry(watchedScripts, importedAddresses,
                    accountLabels, requestNestedScripts, localeTag, result));
        }
        return result;
    }

    public static void invalidate(Wallet wallet) {
        if (wallet == null) return;
        synchronized (ENTRY_CACHE) {
            ENTRY_CACHE.remove(wallet);
        }
    }

    @Override public int getCount() { return entries.size(); }
    @Override public Entry getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return position; }

    // Section headers are visual separators, not selectable wallet entries.
    @Override public boolean areAllItemsEnabled() { return false; }

    @Override
    public boolean isEnabled(int position) {
        return position >= 0 && position < entries.size()
                && entries.get(position).kind != KIND_GROUP;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View row = convertView;
        if (row == null) {
            row = inflater.inflate(R.layout.item_wallet_selector, parent, false);
        }
        Entry entry = getItem(position);
        RadioButton radio = row.findViewById(R.id.walletSelectorRadio);
        TextView type = row.findViewById(R.id.walletSelectorType);
        TextView source = row.findViewById(R.id.walletSelectorSource);
        TextView address = row.findViewById(R.id.walletSelectorAddress);
        // Keep touch handling on the ListView row. Selectable TextViews become
        // focusable/clickable on Android and can consume taps before the row's
        // OnItemClickListener is invoked. Addresses are still middle-ellipsized
        // by the layout; copying remains available from the wallet address screen.
        radio.setClickable(false);
        radio.setFocusable(false);
        radio.setFocusableInTouchMode(false);
        type.setTextIsSelectable(false);
        type.setFocusable(false);
        source.setTextIsSelectable(false);
        source.setFocusable(false);
        address.setTextIsSelectable(false);
        address.setFocusable(false);
        address.setClickable(false);
        source.setVisibility(View.GONE);
        radio.setVisibility(entry.kind == KIND_GROUP ? View.GONE : View.VISIBLE);
        radio.setChecked(position == checkedPosition);
        address.setVisibility(entry.kind == KIND_GROUP ? View.GONE : View.VISIBLE);
        type.setTypeface(type.getTypeface(), entry.kind == KIND_GROUP
                ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);

        if (entry.kind == KIND_GROUP) {
            type.setText(entry.sourceLabel);
            row.setEnabled(false);
        } else if (entry.kind == KIND_MAIN) {
            type.setText(context.getString(R.string.wallet_selector_main_network, networkLabel));
            TextViewUtils.setTextIfChanged(address, mainAddress);
            row.setEnabled(true);
        } else if (entry.kind == KIND_IMPORTED) {
            String addressType = ImportedWalletStore.getAddressType(context, entry.address);
            type.setText(context.getString(R.string.wallet_selector_imported_network,
                    networkLabel, context.getString(R.string.wallet_type_label_format,
                            context.getString(R.string.wallet_type_imported),
                            WalletAddressType.label(context, addressType))));
            TextViewUtils.setTextIfChanged(address, entry.address);
            row.setEnabled(true);
        } else {
            type.setText(context.getString(R.string.watch_address_type_network,
                    networkLabel, context.getString(R.string.wallet_type_watch)));
            if (entry.sourceLabel != null) {
                source.setVisibility(View.VISIBLE);
                TextViewUtils.setTextIfChanged(source, context.getString(
                        R.string.wallet_type_watch_source_format, entry.sourceLabel));
            }
            TextViewUtils.setTextIfChanged(address, entry.address);
            row.setEnabled(true);
        }
        return row;
    }
}
