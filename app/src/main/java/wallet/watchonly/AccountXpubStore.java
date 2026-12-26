package wallet.watchonly;

import android.content.Context;
import android.content.SharedPreferences;

import org.bitcoinj.base.Base58;
import org.bitcoinj.base.BitcoinNetwork;
import org.bitcoinj.base.ScriptType;
import org.bitcoinj.base.Sha256Hash;
import org.bitcoinj.core.Transaction;
import org.bitcoinj.core.TransactionOutput;
import org.bitcoinj.crypto.AesKey;
import org.bitcoinj.crypto.ChildNumber;
import org.bitcoinj.crypto.DeterministicKey;
import org.bitcoinj.crypto.HDKeyDerivation;
import org.bitcoinj.script.Script;
import org.bitcoinj.wallet.DeterministicKeyChain;
import org.bitcoinj.wallet.DeterministicSeed;
import org.bitcoinj.wallet.Wallet;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import wallet.core.WalletAddressType;
import wallet.main.R;
import wallet.network.NetworkConfig;
import wallet.ui.LocalizedErrors;

/** Persists account-level public keys and registers their receive/change scripts as watched. */
public final class AccountXpubStore {
    private static final String PREFS = "account_xpub_watch";
    // The legacy repair must run once only. Reclassifying both namespaces on every
    // read/import/delete can move records while the user switches active networks.
    private static final String PREF_NETWORK_MIGRATION_V1 = "account_keys_network_migration_v1_done";
    public static final int MIN_ADDRESS_COUNT = 20;
    public static final int DEFAULT_ADDRESS_COUNT = 100;
    public static final int MAX_ADDRESS_COUNT = 1_000;
    // Legacy fallback for old records and helper paths without per-key metadata.
    private static final int GAP_LIMIT = DEFAULT_ADDRESS_COUNT;
    private static final int MAX_LOOKAHEAD = 10_000;

    // Account derivation is CPU-intensive. Cache the derived address metadata per live wallet,
    // invalidating it only when the stored account records or watched-script set changes.
    private static final Map<Wallet, DerivedAccountCache> DERIVED_ACCOUNT_CACHE = new WeakHashMap<>();

    private static final class DerivedAccountCache {
        final String storedRecords;
        final Set<Script> watchedScripts;
        final List<AccountAddressInfo> addresses;
        final Set<Script> scripts;
        final Map<Script, String> labels;

        DerivedAccountCache(String records, Set<Script> watched,
                            List<AccountAddressInfo> addressInfos) {
            storedRecords = records;
            watchedScripts = new HashSet<>(watched);
            addresses = Collections.unmodifiableList(new ArrayList<>(addressInfos));
            Set<Script> derivedScripts = new HashSet<>();
            Map<Script, String> derivedLabels = new LinkedHashMap<>();
            for (AccountAddressInfo address : addressInfos) {
                derivedScripts.add(address.script);
                String owner = address.accountLabel + " · " + address.derivationPath();
                String previous = derivedLabels.get(address.script);
                if (previous == null) derivedLabels.put(address.script, owner);
                else if (!previous.contains(owner)) derivedLabels.put(address.script, previous + " / " + owner);
            }
            scripts = Collections.unmodifiableSet(derivedScripts);
            labels = Collections.unmodifiableMap(derivedLabels);
        }
    }

    public static final class Format {
        public final String walletType;
        public final int purpose;
        public final int mainnetVersion;
        public final int testnetVersion;

        private Format(String walletType, int purpose,
                       int mainnetVersion, int testnetVersion) {
            this.walletType = walletType;
            this.purpose = purpose;
            this.mainnetVersion = mainnetVersion;
            this.testnetVersion = testnetVersion;
        }
    }

    /** Raised when an extended-key version belongs to a different wallet network. */
    public static final class NetworkMismatchException extends IllegalArgumentException {
        public final BitcoinNetwork keyNetwork;
        public final BitcoinNetwork walletNetwork;

        private NetworkMismatchException(BitcoinNetwork keyNetwork, BitcoinNetwork walletNetwork) {
            // The Activity renders this condition with a localized resource.
            super((String) null);
            this.keyNetwork = keyNetwork;
            this.walletNetwork = walletNetwork;
        }
    }

    /** Public metadata for an imported account key; the full key is kept for actions only. */
    public static final class AccountInfo {
        public final String key;
        public final String type;
        public final String label;
        public final String preview;
        public final long birthday;
        public final BitcoinNetwork network;
        /** Initial lookahead/gap size per branch (receive and change), persisted per key. */
        public final int addressCount;

        private AccountInfo(String key, String type, long birthday, BitcoinNetwork network,
                            int addressCount) {
            this.key = key;
            this.type = type;
            this.birthday = birthday;
            this.network = network;
            this.addressCount = normalizeAddressCount(addressCount);
            this.preview = abbreviatedKey(key);
            this.label = network.name() + " · "
                    + type.toUpperCase(java.util.Locale.ROOT) + " · " + preview;
        }
    }

    /** One derived address, with the account key and BIP44 branch/index that own it. */
    public static final class AccountAddressInfo {
        public final String key;
        public final String accountLabel;
        public final String address;
        public final String walletType;
        public final int branch;
        public final int index;
        public final Script script;
        public final int addressCount;

        private AccountAddressInfo(String key, String accountLabel, String address,
                                   String walletType, int branch, int index, Script script,
                                   int addressCount) {
            this.key = key;
            this.accountLabel = accountLabel;
            this.address = address;
            this.walletType = walletType;
            this.branch = branch;
            this.index = index;
            this.script = script;
            this.addressCount = normalizeAddressCount(addressCount);
        }

        public String derivationPath() {
            return "m/" + branch + "/" + index;
        }
    }

    private static final Format[] FORMATS = new Format[]{
            new Format(WalletAddressType.P2PKH, 44, 0x0488B21E, 0x043587CF),
            new Format(WalletAddressType.P2SH_P2WPKH, 49, 0x049D7CB2, 0x044A5262),
            new Format(WalletAddressType.P2WPKH, 84, 0x04B24746, 0x045F1CF6)
    };

    private AccountXpubStore() { }

    public static Format[] formats() {
        return FORMATS.clone();
    }

    public static Format formatAt(int index) {
        if (index < 0 || index >= FORMATS.length) return FORMATS[2];
        return FORMATS[index];
    }

    public static String exportAccountKey(Wallet wallet, AesKey authorizedKey,
                                          BitcoinNetwork network, Format format) {
        if (wallet == null || network == null || format == null) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_export_failed);
        }
        BitcoinNetwork walletNetwork = networkForWallet(wallet);
        if (network != walletNetwork) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_error_network_mismatch);
        }
        network = walletNetwork;
        if (wallet.getKeyCrypter() != null
                && (authorizedKey == null || !wallet.checkAESKey(authorizedKey))) {
            throw new LocalizedErrors.IllegalStateException(R.string.password_required);
        }

        List<DeterministicKeyChain> chains = wallet.getActiveKeyChains();
        for (int i = chains.size() - 1; i >= 0; i--) {
            DeterministicKeyChain sourceChain = chains.get(i);
            DeterministicSeed sourceSeed = sourceChain.getSeed();

            if (sourceSeed != null) {
                DeterministicSeed exportSeed = sourceSeed;
                // Decrypt a temporary keychain copy. Never mutate the live wallet.
                if (sourceSeed.isEncrypted()) {
                    if (authorizedKey == null) {
                        throw new LocalizedErrors.IllegalStateException(R.string.password_required);
                    }
                    exportSeed = sourceChain.toDecrypted(authorizedKey).getSeed();
                }
                if (exportSeed == null || exportSeed.isEncrypted() || exportSeed.getSeedBytes() == null) {
                    throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_export_failed);
                }

                // Derive the requested BIP purpose from the seed itself. getRootKey()
                // can be null for a restored/encrypted keychain even though its seed
                // is available; getWatchingKey() only returns the currently active
                // purpose and therefore cannot export all three SLIP-132 formats.
                DeterministicKey master = HDKeyDerivation.createMasterPrivateKey(exportSeed.getSeedBytes());
                int coinType = network == BitcoinNetwork.MAINNET ? 0 : 1;
                DeterministicKey account = HDKeyDerivation.deriveChildKey(
                        master, new ChildNumber(format.purpose, true));
                account = HDKeyDerivation.deriveChildKey(
                        account, new ChildNumber(coinType, true));
                account = HDKeyDerivation.deriveChildKey(
                        account, new ChildNumber(0, true));
                return encodeAccountKey(account, network, format);
            }

            // A watching HD wallet has no seed. Export only the account node it
            // actually watches and do not relabel it as another derivation purpose.
            DeterministicKey watchingKey = sourceChain.getWatchingKey();
            if (watchingKey != null && watchingKey.getDepth() == 3
                    && matchesOutputFormat(sourceChain.getOutputScriptType(), format)) {
                return encodeAccountKey(watchingKey, network, format);
            }
        }
        throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_export_failed);
    }

    private static boolean matchesOutputFormat(ScriptType scriptType, Format format) {
        if (scriptType == null || format == null) return false;
        if (format.purpose == 44) return scriptType == ScriptType.P2PKH;
        if (format.purpose == 84) return scriptType == ScriptType.P2WPKH;
        return false;
    }

    private static String encodeAccountKey(DeterministicKey accountKey,
                                           BitcoinNetwork network, Format format) {
        if (accountKey == null || accountKey.getDepth() != 3) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }
        // Serialize only the public node; never include private key bytes.
        DeterministicKey publicAccount = accountKey.dropPrivateBytes().dropParent();
        String standard = publicAccount.serializePubB58(extendedKeySerializationNetwork(network));
        byte[] payload = Base58.decodeChecked(standard);
        if (payload == null || payload.length != 78) {
            throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_invalid);
        }
        byte[] publicPayload = Arrays.copyOfRange(payload, 4, payload.length);
        int version = network == BitcoinNetwork.MAINNET
                ? format.mainnetVersion : format.testnetVersion;
        return encodeExtendedKey(version, publicPayload);
    }

    /** Imports a SLIP-132 account key only into the matching active wallet network. */
    public static int importAccountKey(Context context, Wallet wallet, String encoded,
                                       long creationTimeSeconds) throws Exception {
        return importAccountKey(context, wallet, encoded, creationTimeSeconds, null,
                DEFAULT_ADDRESS_COUNT);
    }

    /**
     * Imports an account key. SLIP-132 prefixes (ypub/zpub/upub/vpub) identify the
     * script type themselves. Standard xpub/tpub prefixes do not: use the type
     * selected in the UI for those ambiguous prefixes.
     */
    public static synchronized int importAccountKey(Context context, Wallet wallet, String encoded,
                                                    long creationTimeSeconds, Format selectedFormat)
            throws Exception {
        return importAccountKey(context, wallet, encoded, creationTimeSeconds,
                selectedFormat, DEFAULT_ADDRESS_COUNT);
    }

    /** Imports one account key with its own initial receive/change lookahead size. */
    public static synchronized int importAccountKey(Context context, Wallet wallet, String encoded,
                                                    long creationTimeSeconds, Format selectedFormat,
                                                    int addressCount) throws Exception {
        if (!isValidAddressCount(addressCount)) {
            throw new LocalizedErrors.IllegalArgumentException(
                    R.string.account_xpub_address_count_invalid);
        }
        if (context == null || wallet == null || encoded == null || encoded.trim().isEmpty()) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }
        BitcoinNetwork network = networkForWallet(wallet);
        String canonical = encoded.replaceAll("[\\s\\p{Z}\\uFEFF\\u200B]+", "");
        validateKeyNetwork(canonical, network);
        Format detectedFormat = detectFormat(canonical);
        Format format = hasAmbiguousStandardPrefix(canonical) && selectedFormat != null
                ? selectedFormat : detectedFormat;
        DeterministicKey accountKey = deserializeAccountKey(canonical, network, format);
        migrateMisfiledAccountRecords(context);
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = preferencesKey(network);
        String stored = preferences.getString(key, "[]");
        org.json.JSONArray records = new org.json.JSONArray(stored);
        for (int i = 0; i < records.length(); i++) {
            org.json.JSONObject record = records.optJSONObject(i);
            if (record != null && canonical.equals(record.optString("key"))) return -1;
        }
        org.json.JSONObject record = new org.json.JSONObject();
        record.put("key", canonical);
        record.put("network", network.name());
        record.put("type", format.walletType);
        record.put("birthday", Math.max(0L, creationTimeSeconds));
        record.put("address_count", addressCount);
        records.put(record);
        if (!preferences.edit().putString(key, records.toString()).commit()) {
            throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_import_failed);
        }
        try {
            return ensureLookahead(context, wallet);
        } catch (Exception error) {
            // This is a transactional rollback: finish it before returning the import failure.
            if (!preferences.edit().putString(key, stored).commit()) {
                error.addSuppressed(new IllegalStateException(
                        "account_key_import_rollback_persist_failed"));
            }
            throw error;
        }
    }

    /** Re-registers imported account scripts after the wallet is opened and extends its gap window. */
    public static int ensureLookahead(Context context, Wallet wallet) throws Exception {
        return ensureLookahead(context, wallet, null);
    }

    /**
     * Event-aware lookahead extension. A received/sent transaction only forces fresh derivation
     * when it uses an account address in the last gap window. Routine transactions elsewhere no
     * longer invalidate and re-derive every imported xpub on the bitcoinj event thread.
     */
    public static int ensureLookahead(Context context, Wallet wallet, Transaction changedTransaction)
            throws Exception {
        if (context == null || wallet == null) return 0;
        if (changedTransaction == null) {
            // Startup/recovery must reconcile the full saved account set against this wallet.
            invalidateDerivedCache(wallet);
        } else {
            DerivedAccountCache current = derivedAccountCache(context, wallet);
            Set<Script> watchedNow = new HashSet<>(wallet.getWatchedScripts());
            boolean missingAccountScripts = current != null
                    && !watchedNow.containsAll(current.scripts);
            if (current == null || missingAccountScripts
                    || touchesLookaheadBoundary(current, changedTransaction)) {
                invalidateDerivedCache(wallet);
            } else {
                return 0;
            }
        }
        Set<Script> existing = new HashSet<>(wallet.getWatchedScripts());
        Set<Script> additions = importedAccountScripts(context, wallet);
        additions.removeAll(existing);
        if (additions.isEmpty()) return 0;
        int added = wallet.addWatchedScripts(new ArrayList<>(additions));
        if (added > 0) updateDerivedCacheWatchedScripts(wallet);
        return added;
    }

    /** Keeps the just-derived xpub metadata hot after registering those exact scripts. */
    private static void updateDerivedCacheWatchedScripts(Wallet wallet) {
        if (wallet == null) return;
        Set<Script> currentScripts = new HashSet<>(wallet.getWatchedScripts());
        synchronized (DERIVED_ACCOUNT_CACHE) {
            DerivedAccountCache cached = DERIVED_ACCOUNT_CACHE.get(wallet);
            if (cached != null) {
                DERIVED_ACCOUNT_CACHE.put(wallet, new DerivedAccountCache(
                        cached.storedRecords, currentScripts, cached.addresses));
            }
        }
    }

    private static boolean touchesLookaheadBoundary(DerivedAccountCache cache,
                                                     Transaction transaction) {
        if (cache == null || transaction == null || cache.addresses.isEmpty()) return false;
        Map<String, Integer> highestByAccountBranch = new HashMap<>();
        for (AccountAddressInfo address : cache.addresses) {
            String scope = address.key + '#' + address.branch;
            Integer previous = highestByAccountBranch.get(scope);
            if (previous == null || address.index > previous) {
                highestByAccountBranch.put(scope, address.index);
            }
        }
        Set<Script> transactionOutputs = new HashSet<>();
        for (TransactionOutput output : transaction.getOutputs()) {
            transactionOutputs.add(output.getScriptPubKey());
        }
        if (transactionOutputs.isEmpty()) return false;
        for (AccountAddressInfo address : cache.addresses) {
            if (!transactionOutputs.contains(address.script)) continue;
            int highest = highestByAccountBranch.getOrDefault(
                    address.key + '#' + address.branch, address.index);
            int firstIndexInGapWindow = Math.max(0, highest - address.addressCount + 1);
            if (address.index >= firstIndexInGapWindow) return true;
        }
        return false;
    }

    /** Invalidates account derivation after a wallet event advances the used-address frontier. */
    public static void invalidateDerivedCache(Wallet wallet) {
        if (wallet == null) return;
        synchronized (DERIVED_ACCOUNT_CACHE) {
            DERIVED_ACCOUNT_CACHE.remove(wallet);
        }
    }

    /** Returns the scripts derived from all imported account keys, including receive and change. */
    public static Set<Script> importedAccountScripts(Context context, Wallet wallet) throws Exception {
        DerivedAccountCache cache = derivedAccountCache(context, wallet);
        return cache == null ? new HashSet<>() : new HashSet<>(cache.scripts);
    }

    /**
     * Returns every currently watched lookahead address grouped by its imported account key.
     * The same derivation routine is used for Mainnet and Signet; only the active wallet's
     * address parameters and the stored network namespace differ.
     */
    public static List<AccountAddressInfo> importedAccountAddresses(Context context, Wallet wallet)
            throws Exception {
        DerivedAccountCache cache = derivedAccountCache(context, wallet);
        return cache == null ? new ArrayList<>() : new ArrayList<>(cache.addresses);
    }

    private static DerivedAccountCache derivedAccountCache(Context context, Wallet wallet)
            throws Exception {
        if (context == null || wallet == null) return null;
        Context appContext = context.getApplicationContext();
        BitcoinNetwork network = networkForWallet(wallet);
        migrateMisfiledAccountRecords(appContext);
        SharedPreferences preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String storedRecords = preferences.getString(preferencesKey(network), "[]");
        Set<Script> watchedScripts = new HashSet<>(wallet.getWatchedScripts());
        synchronized (DERIVED_ACCOUNT_CACHE) {
            DerivedAccountCache cached = DERIVED_ACCOUNT_CACHE.get(wallet);
            if (cached != null && cached.storedRecords.equals(storedRecords)
                    && cached.watchedScripts.equals(watchedScripts)) {
                return cached;
            }
        }

        List<AccountAddressInfo> result = new ArrayList<>();
        org.json.JSONArray records = new org.json.JSONArray(storedRecords);
        // Collect wallet-used output scripts once for all imported xpubs. The old implementation
        // rescanned every transaction twice per account (receive + change), making first-time
        // selector loading scale as account-count multiplied by wallet-history size.
        Set<Script> usedWalletScripts = records.length() == 0
                ? Collections.emptySet() : walletUsedOutputScripts(wallet);
        for (int i = 0; i < records.length(); i++) {
            org.json.JSONObject record = records.optJSONObject(i);
            if (record == null) continue;
            String encoded = record.optString("key", "");
            String walletType = WalletAddressType.normalize(
                    record.optString("type", WalletAddressType.P2WPKH));
            Format format = formatForWalletType(walletType);
            if (encoded.isEmpty() || format == null) continue;
            try {
                DeterministicKey account = deserializeAccountKey(encoded, network, format);
                AccountInfo owner = new AccountInfo(encoded, format.walletType,
                        record.optLong("birthday", 0L), network,
                        record.optInt("address_count", DEFAULT_ADDRESS_COUNT));
                result.addAll(deriveAccountAddressInfos(
                        wallet, account, walletType, owner, usedWalletScripts));
            } catch (IllegalArgumentException invalidKey) {
                // One damaged record must not hide the other imported account keys.
            }
        }
        DerivedAccountCache computed = new DerivedAccountCache(storedRecords, watchedScripts, result);
        synchronized (DERIVED_ACCOUNT_CACHE) {
            // Do not publish a result if the wallet's watched set changed during derivation.
            if (new HashSet<>(wallet.getWatchedScripts()).equals(watchedScripts)
                    && storedRecords.equals(preferences.getString(preferencesKey(network), "[]"))) {
                DERIVED_ACCOUNT_CACHE.put(wallet, computed);
            }
        }
        return computed;
    }

    /** Returns the derived addresses for one key, used by its expandable management group. */
    public static List<AccountAddressInfo> importedAccountAddresses(
            Context context, Wallet wallet, String encodedKey) throws Exception {
        List<AccountAddressInfo> result = new ArrayList<>();
        if (context == null || wallet == null || encodedKey == null || encodedKey.isEmpty()) {
            return result;
        }
        DerivedAccountCache cache = derivedAccountCache(context, wallet);
        if (cache == null) return result;
        for (AccountAddressInfo address : cache.addresses) {
            if (encodedKey.equals(address.key)) result.add(address);
        }
        return result;
    }

    /**
     * Returns imported account keys for the active wallet network.
     *
     * During a network switch WalletAppKit is stopped before the replacement wallet is
     * ready, so UI callers can temporarily have no Wallet instance. Returning an empty
     * list in that interval made the saved account list look deleted. NetworkConfig is
     * updated before the replacement kit starts; use it only while wallet is null, and
     * prefer the Wallet's own network whenever one is available.
     */
    public static List<AccountInfo> importedAccounts(Context context, Wallet wallet) {
        if (context == null) return Collections.emptyList();
        BitcoinNetwork network = wallet != null
                ? networkForWallet(wallet)
                : NetworkConfig.get(context.getApplicationContext());
        if (network != BitcoinNetwork.MAINNET && network != BitcoinNetwork.SIGNET) {
            return Collections.emptyList();
        }
        return importedAccountsForNetwork(context, network);
    }

    /** Backward-compatible accessor for callers that do not yet hold a wallet instance. */
    public static List<AccountInfo> importedAccounts(Context context) {
        return context == null ? Collections.emptyList()
                : importedAccountsForNetwork(context, NetworkConfig.get(context));
    }

    private static List<AccountInfo> importedAccountsForNetwork(
            Context context, BitcoinNetwork network) {
        try {
            migrateMisfiledAccountRecords(context);
            org.json.JSONArray records = new org.json.JSONArray(context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(preferencesKey(network), "[]"));
            List<AccountInfo> result = new ArrayList<>();
            for (int i = 0; i < records.length(); i++) {
                org.json.JSONObject record = records.optJSONObject(i);
                if (record == null) continue;
                String key = record.optString("key", "");
                String type = WalletAddressType.normalize(
                        record.optString("type", WalletAddressType.P2WPKH));
                Format format = formatForWalletType(type);
                if (key.isEmpty() || format == null) continue;
                result.add(new AccountInfo(key, format.walletType,
                        record.optLong("birthday", 0L), network,
                        record.optInt("address_count", DEFAULT_ADDRESS_COUNT)));
            }
            return result;
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    /**
     * Maps every currently derived account script to the key that generated it.
     * This is used by wallet selectors so lookahead addresses are not anonymous.
     */
    public static Map<Script, String> accountLabelsByScript(Context context, Wallet wallet)
            throws Exception {
        DerivedAccountCache cache = derivedAccountCache(context, wallet);
        return cache == null ? new LinkedHashMap<>() : new LinkedHashMap<>(cache.labels);
    }

    /** Removes one imported account key and only its scripts not shared by another xpub. */
    public static synchronized int removeAccountKey(Context context, Wallet wallet, String encodedKey)
            throws Exception {
        if (context == null || wallet == null || encodedKey == null || encodedKey.trim().isEmpty()) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }
        Context appContext = context.getApplicationContext();
        BitcoinNetwork network = networkForWallet(wallet);
        migrateMisfiledAccountRecords(context);
        SharedPreferences preferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String prefKey = preferencesKey(network);
        String stored = preferences.getString(prefKey, "[]");
        org.json.JSONArray records = new org.json.JSONArray(stored);
        org.json.JSONArray kept = new org.json.JSONArray();
        Set<Script> removedAccountScripts = new HashSet<>();
        boolean found = false;

        for (int i = 0; i < records.length(); i++) {
            org.json.JSONObject record = records.optJSONObject(i);
            if (record == null) continue;
            String key = record.optString("key", "");
            if (encodedKey.equals(key)) {
                found = true;
                String walletType = WalletAddressType.normalize(
                        record.optString("type", WalletAddressType.P2WPKH));
                Format format = formatForWalletType(walletType);
                if (format != null) {
                    DeterministicKey account = deserializeAccountKey(key, network, format);
                    // Lookahead can grow after activity near the gap-limit edge. The old
                    // implementation derived only the current window, so scripts added by
                    // an earlier, larger window could survive deletion. Enumerate the full
                    // supported range when removing a key, then intersect with actual watches.
                    removedAccountScripts.addAll(deriveAccountScriptsForRemoval(
                            wallet, account, walletType));
                }
            } else {
                kept.put(record);
            }
        }
        if (!found) return 0;
        if (!preferences.edit().putString(prefKey, kept.toString()).commit()) {
            throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_delete_failed);
        }

        try {
            // Preserve every address still derivable from another imported xpub,
            // including scripts from that key's older expanded lookahead window.
            Set<Script> retainedScripts = new HashSet<>();
            for (int i = 0; i < kept.length(); i++) {
                org.json.JSONObject record = kept.optJSONObject(i);
                if (record == null) continue;
                String retainedKey = record.optString("key", "");
                String retainedType = WalletAddressType.normalize(
                        record.optString("type", WalletAddressType.P2WPKH));
                Format retainedFormat = formatForWalletType(retainedType);
                if (retainedKey.isEmpty() || retainedFormat == null) continue;
                try {
                    DeterministicKey retainedAccount = deserializeAccountKey(
                            retainedKey, network, retainedFormat);
                    retainedScripts.addAll(deriveAccountScriptsForRemoval(
                            wallet, retainedAccount, retainedType));
                } catch (IllegalArgumentException invalidRetainedKey) {
                    // Skip damaged records but keep all other valid account scopes.
                }
            }
            removedAccountScripts.removeAll(retainedScripts);
            removedAccountScripts.retainAll(new HashSet<>(wallet.getWatchedScripts()));
            if (!removedAccountScripts.isEmpty()) {
                List<Script> removalList = new ArrayList<>(removedAccountScripts);
                wallet.removeWatchedScripts(removalList);
                Set<Script> remaining = new HashSet<>(wallet.getWatchedScripts());
                remaining.retainAll(removedAccountScripts);
                if (!remaining.isEmpty()) {
                    throw new IllegalStateException(
                            "account_key_removal_left_owned_addresses");
                }
            }
            return removedAccountScripts.size();
        } catch (Exception error) {
            // Keep the stored key set consistent before propagating a failed removal.
            if (!preferences.edit().putString(prefKey, stored).commit()) {
                error.addSuppressed(new IllegalStateException(
                        "account_key_removal_rollback_persist_failed"));
            }
            throw error;
        }
    }

    /** Derives the complete bounded range through the same branch routine used by import/display. */
    private static Set<Script> deriveAccountScriptsForRemoval(
            Wallet wallet, DeterministicKey account, String walletType) {
        Set<Script> result = new HashSet<>();
        if (wallet == null || account == null) return result;
        for (int branch = 0; branch <= 1; branch++) {
            DeterministicKey branchKey = HDKeyDerivation.deriveChildKey(
                    account, new ChildNumber(branch, false));
            result.addAll(deriveAccountBranchScripts(
                    wallet, branchKey, walletType, true, Collections.emptySet()));
        }
        return result;
    }

    private static List<AccountAddressInfo> deriveAccountAddressInfos(
            Wallet wallet, DeterministicKey account, String walletType, AccountInfo owner,
            Set<Script> usedWalletScripts) {
        List<AccountAddressInfo> result = new ArrayList<>();
        if (wallet == null || account == null || owner == null) return result;
        for (int branch = 0; branch <= 1; branch++) {
            DeterministicKey branchKey = HDKeyDerivation.deriveChildKey(
                    account, new ChildNumber(branch, false));
            List<Script> scripts = deriveAccountBranchScripts(
                    wallet, branchKey, walletType, false, owner.addressCount, usedWalletScripts);
            for (int index = 0; index < scripts.size(); index++) {
                Script script = scripts.get(index);
                try {
                    String address = script.getToAddress(wallet.getParams()).toString();
                    result.add(new AccountAddressInfo(owner.key, owner.label, address,
                            walletType, branch, index, script, owner.addressCount));
                } catch (Exception ignored) {
                    // Skip an address that cannot be rendered, without hiding other children.
                }
            }
        }
        return result;
    }

    /**
     * Shared branch derivation for all networks and operations. Normal import/display
     * extends the BIP44 gap window from wallet history; deletion requests the full
     * bounded range to catch scripts left by earlier, larger lookahead windows.
     */
    private static List<Script> deriveAccountBranchScripts(
            Wallet wallet, DeterministicKey branchKey, String walletType,
            Set<Script> usedWalletScripts) {
        return deriveAccountBranchScripts(wallet, branchKey, walletType, false,
                DEFAULT_ADDRESS_COUNT, usedWalletScripts);
    }

    private static List<Script> deriveAccountBranchScripts(
            Wallet wallet, DeterministicKey branchKey, String walletType, boolean fullRange,
            Set<Script> usedWalletScripts) {
        return deriveAccountBranchScripts(wallet, branchKey, walletType, fullRange,
                DEFAULT_ADDRESS_COUNT, usedWalletScripts);
    }

    private static List<Script> deriveAccountBranchScripts(
            Wallet wallet, DeterministicKey branchKey, String walletType, boolean fullRange,
            int addressCount, Set<Script> usedWalletScripts) {
        List<Script> branchScripts = new ArrayList<>();
        if (wallet == null || branchKey == null) return branchScripts;
        int gapLimit = normalizeAddressCount(addressCount);
        int limit = fullRange ? MAX_LOOKAHEAD : gapLimit;
        while (limit <= MAX_LOOKAHEAD) {
            branchScripts.clear();
            for (int index = 0; index < limit; index++) {
                DeterministicKey child = HDKeyDerivation.deriveChildKey(
                        branchKey, new ChildNumber(index, false));
                branchScripts.add(WalletAddressType.scriptForKey(
                        wallet.getParams(), child, walletType));
            }
            if (fullRange) break;
            int highestUsed = highestUsedIndex(branchScripts, usedWalletScripts);
            if (highestUsed < limit - gapLimit || limit >= MAX_LOOKAHEAD) break;
            limit = Math.min(MAX_LOOKAHEAD, limit + gapLimit);
        }
        return new ArrayList<>(branchScripts);
    }

    private static Set<Script> walletUsedOutputScripts(Wallet wallet) {
        Set<Script> used = new HashSet<>();
        if (wallet == null) return used;
        for (Transaction transaction : wallet.getTransactions(true)) {
            for (TransactionOutput output : transaction.getOutputs()) {
                used.add(output.getScriptPubKey());
            }
        }
        return used;
    }

    private static int highestUsedIndex(List<Script> branchScripts, Set<Script> usedWalletScripts) {
        if (branchScripts == null || usedWalletScripts == null || usedWalletScripts.isEmpty()) {
            return -1;
        }
        int highest = -1;
        for (int index = 0; index < branchScripts.size(); index++) {
            if (usedWalletScripts.contains(branchScripts.get(index))) highest = index;
        }
        return highest;
    }

    private static String abbreviatedKey(String key) {
        if (key == null || key.length() <= 20) return key == null ? "" : key;
        return key.substring(0, 8) + "…" + key.substring(key.length() - 8);
    }

    public static int importedAccountCount(Context context, Wallet wallet) {
        if (context == null || wallet == null) return 0;
        return importedAccountCountForNetwork(context, networkForWallet(wallet));
    }

    public static int importedAccountCount(Context context) {
        return context == null ? 0
                : importedAccountCountForNetwork(context, NetworkConfig.get(context));
    }

    private static int importedAccountCountForNetwork(Context context, BitcoinNetwork network) {
        try {
            migrateMisfiledAccountRecords(context);
            org.json.JSONArray records = new org.json.JSONArray(context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(preferencesKey(network), "[]"));
            return records.length();
        } catch (Exception ignored) {
            return 0;
        }
    }

    public static long oldestCreationTime(Context context, Wallet wallet) {
        if (context == null || wallet == null) return 0L;
        return oldestCreationTimeForNetwork(context, networkForWallet(wallet));
    }

    public static long oldestCreationTime(Context context) {
        return context == null ? 0L
                : oldestCreationTimeForNetwork(context, NetworkConfig.get(context));
    }

    private static long oldestCreationTimeForNetwork(Context context, BitcoinNetwork network) {
        long oldest = 0L;
        try {
            migrateMisfiledAccountRecords(context);
            org.json.JSONArray records = new org.json.JSONArray(context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(preferencesKey(network), "[]"));
            for (int i = 0; i < records.length(); i++) {
                org.json.JSONObject record = records.optJSONObject(i);
                if (record == null) continue;
                long birthday = record.optLong("birthday", 0L);
                if (oldest == 0L || (birthday > 0L && birthday < oldest)) oldest = birthday;
            }
        } catch (Exception ignored) { }
        return oldest;
    }

    /**
     * Decodes an account-level public key.
     *
     * Standard BIP32 account keys have depth 3. Some exporters deliberately clear
     * the depth byte to hide the derivation path while retaining the account node's
     * parent fingerprint and hardened child number. Accept that detached form too,
     * but do not mistake an ordinary master xpub (zero depth and zero parent
     * fingerprint) for an account key.
     */
    private static DeterministicKey deserializeAccountKey(String encoded,
                                                           BitcoinNetwork network,
                                                           Format expectedFormat) {
        byte[] payload = Base58.decodeChecked(encoded);
        if (payload == null || payload.length != 78) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }

        Format actualFormat = detectFormat(encoded);
        // Standard xpub/tpub prefixes are deliberately script-type agnostic. The
        // selected wallet type is authoritative for those keys; SLIP-132 prefixes
        // must still match their encoded script type.
        if (expectedFormat != null && !hasAmbiguousStandardPrefix(encoded)
                && !expectedFormat.walletType.equals(actualFormat.walletType)) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }

        int depth = payload[4] & 0xff;
        int parentFingerprint = ((payload[5] & 0xff) << 24)
                | ((payload[6] & 0xff) << 16)
                | ((payload[7] & 0xff) << 8)
                | (payload[8] & 0xff);
        int childNumber = ((payload[9] & 0xff) << 24)
                | ((payload[10] & 0xff) << 16)
                | ((payload[11] & 0xff) << 8)
                | (payload[12] & 0xff);

        boolean standardAccountDepth = depth == 3;
        boolean detachedAccountDepth = depth == 0
                && parentFingerprint != 0
                && (childNumber & 0x80000000) != 0;
        if (!standardAccountDepth && !detachedAccountDepth) {
            throw new LocalizedErrors.IllegalArgumentException(
                    R.string.account_xpub_account_key_depth_invalid);
        }

        // All supported xpub/ypub/zpub/tpub/upub/vpub version bytes identify
        // public extended keys. Also verify the key-data marker before decoding.
        int publicKeyMarker = payload[45] & 0xff;
        if (publicKeyMarker != 0x02 && publicKeyMarker != 0x03) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_public_key_required);
        }

        String normalized = normalizeToStandardXpub(encoded, network);
        DeterministicKey account = DeterministicKey.deserializeB58(
                normalized, extendedKeySerializationNetwork(network));
        if (!account.isWatching()) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_public_key_required);
        }
        return account;
    }

    /** Standard xpub/tpub version bytes do not identify the derivation script type. */
    private static boolean hasAmbiguousStandardPrefix(String encoded) {
        byte[] payload = Base58.decodeChecked(encoded);
        if (payload == null || payload.length != 78) return false;
        int version = ((payload[0] & 0xff) << 24) | ((payload[1] & 0xff) << 16)
                | ((payload[2] & 0xff) << 8) | (payload[3] & 0xff);
        return version == 0x0488B21E || version == 0x043587CF;
    }

    /** Resolve the network from the Wallet itself so asynchronous UI/network switches cannot misfile keys. */
    public static BitcoinNetwork networkForWallet(Wallet wallet) {
        if (wallet == null) throw new LocalizedErrors.IllegalArgumentException(R.string.error_wallet_reference_missing);
        if (BitcoinNetwork.MAINNET.equals(wallet.network())) return BitcoinNetwork.MAINNET;
        if (BitcoinNetwork.SIGNET.equals(wallet.network())) return BitcoinNetwork.SIGNET;
        throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_error_network_unsupported);
    }

    /** Mainnet uses xpub/ypub/zpub; Signet uses the shared test-network tpub/upub/vpub family. */
    private static void validateKeyNetwork(String encoded, BitcoinNetwork walletNetwork) {
        BitcoinNetwork keyNetwork = keyNetworkFromVersion(encoded);
        if (keyNetwork == null) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }
        if (keyNetwork != walletNetwork) {
            throw new NetworkMismatchException(keyNetwork, walletNetwork);
        }
    }

    private static Format detectFormat(String encoded) {
        byte[] payload = Base58.decodeChecked(encoded);
        if (payload == null || payload.length != 78) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }
        int version = ((payload[0] & 0xff) << 24) | ((payload[1] & 0xff) << 16)
                | ((payload[2] & 0xff) << 8) | (payload[3] & 0xff);
        // The Mainnet or Signet-family version was already checked by
        // validateKeyNetwork(); this method now only identifies script format.
        for (Format format : FORMATS) {
            if (version == format.mainnetVersion || version == format.testnetVersion) {
                return format;
            }
        }
        throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
    }

    private static String normalizeToStandardXpub(String encoded, BitcoinNetwork network) {
        byte[] payload = Base58.decodeChecked(encoded);
        if (payload == null || payload.length != 78) {
            throw new LocalizedErrors.IllegalArgumentException(R.string.account_xpub_invalid);
        }
        byte[] body = Arrays.copyOfRange(payload, 4, payload.length);
        int standardVersion = network == BitcoinNetwork.MAINNET ? 0x0488B21E : 0x043587CF;
        return encodeExtendedKey(standardVersion, body);
    }

    /** Encodes a BIP32 extended-key payload with its four-byte version prefix. */
    private static String encodeExtendedKey(int version, byte[] keyPayload) {
        byte[] payload = new byte[4 + keyPayload.length];
        payload[0] = (byte) (version >>> 24);
        payload[1] = (byte) (version >>> 16);
        payload[2] = (byte) (version >>> 8);
        payload[3] = (byte) version;
        System.arraycopy(keyPayload, 0, payload, 4, keyPayload.length);

        byte[] checksum = Sha256Hash.hashTwice(payload);
        byte[] checked = Arrays.copyOf(payload, payload.length + 4);
        System.arraycopy(checksum, 0, checked, payload.length, 4);
        return Base58.encode(checked);
    }

    /**
     * Selects bitcoinj's BIP32 extended-key serialization parameters only.
     * Signet shares the test-network extended-key version family, so bitcoinj
     * uses TESTNET here to encode/decode xpub payloads. This does not select
     * the wallet's chain, address network, or synchronization network.
     */
    private static BitcoinNetwork extendedKeySerializationNetwork(BitcoinNetwork network) {
        return network == BitcoinNetwork.MAINNET
                ? BitcoinNetwork.MAINNET : BitcoinNetwork.TESTNET;
    }

    private static Format formatForWalletType(String walletType) {
        for (Format format : FORMATS) {
            if (format.walletType.equals(walletType)) return format;
        }
        return null;
    }

    /**
     * One-time repair for records written by older builds under the wrong preference
     * namespace. Never reclassify the two live lists during normal reads or imports:
     * after this migration, each network namespace is authoritative and independent.
     * The key version family is used only for this initial repair.
     */
    private static synchronized void migrateMisfiledAccountRecords(Context context) {
        if (context == null) return;
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (preferences.getBoolean(PREF_NETWORK_MIGRATION_V1, false)) return;

        String mainKey = preferencesKey(BitcoinNetwork.MAINNET);
        String signetKey = preferencesKey(BitcoinNetwork.SIGNET);
        String mainStored = preferences.getString(mainKey, "[]");
        String signetStored = preferences.getString(signetKey, "[]");
        try {
            org.json.JSONArray mainRecords = new org.json.JSONArray(mainStored);
            org.json.JSONArray signetRecords = new org.json.JSONArray(signetStored);
            org.json.JSONArray mainFixed = new org.json.JSONArray();
            org.json.JSONArray signetFixed = new org.json.JSONArray();

            appendMigratedRecords(mainRecords, BitcoinNetwork.MAINNET, mainFixed, signetFixed);
            appendMigratedRecords(signetRecords, BitcoinNetwork.SIGNET, mainFixed, signetFixed);

            // Commit both repaired namespaces and the completion marker atomically.
            // Once marked, subsequent operations never rewrite the other network's list.
            boolean committed = preferences.edit()
                    .putString(mainKey, mainFixed.toString())
                    .putString(signetKey, signetFixed.toString())
                    .putBoolean(PREF_NETWORK_MIGRATION_V1, true)
                    .commit();
            if (!committed) {
                throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_error_store_repair_failed);
            }
        } catch (org.json.JSONException invalidStore) {
            // Do not set the marker: a later launch can retry after the stored data is repaired.
            throw new LocalizedErrors.IllegalStateException(R.string.account_xpub_error_store_invalid, invalidStore);
        }
    }

    private static void appendMigratedRecords(org.json.JSONArray source,
                                              BitcoinNetwork sourceNetwork,
                                              org.json.JSONArray mainTarget,
                                              org.json.JSONArray signetTarget)
            throws org.json.JSONException {
        for (int i = 0; i < source.length(); i++) {
            org.json.JSONObject record = source.optJSONObject(i);
            if (record == null) continue;
            String encoded = record.optString("key", "");
            BitcoinNetwork keyNetwork = keyNetworkFromVersion(encoded);
            BitcoinNetwork destination = keyNetwork == null ? sourceNetwork : keyNetwork;
            org.json.JSONArray target = destination == BitcoinNetwork.MAINNET
                    ? mainTarget : signetTarget;
            boolean duplicate = false;
            for (int j = 0; j < target.length(); j++) {
                org.json.JSONObject existing = target.optJSONObject(j);
                if (existing != null && encoded.equals(existing.optString("key", ""))) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) target.put(record);
        }
    }

    private static BitcoinNetwork keyNetworkFromVersion(String encoded) {
        if (encoded == null || encoded.isEmpty()) return null;
        try {
            byte[] payload = Base58.decodeChecked(encoded);
            if (payload == null || payload.length != 78) return null;
            int version = ((payload[0] & 0xff) << 24) | ((payload[1] & 0xff) << 16)
                    | ((payload[2] & 0xff) << 8) | (payload[3] & 0xff);
            if (version == 0x0488B21E || version == 0x049D7CB2 || version == 0x04B24746) {
                return BitcoinNetwork.MAINNET;
            }
            if (version == 0x043587CF || version == 0x044A5262 || version == 0x045F1CF6) {
                return BitcoinNetwork.SIGNET;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /**
     * Creates the backup representation for one network. Only public account-level
     * extended keys and their derivation metadata are exported; private keys are never
     * read from or written to this store.
     */
    public static synchronized JSONObject createBackupSnapshot(Context context, String storageNetwork)
            throws JSONException {
        if (context == null) throw new JSONException("backup_context_missing");
        BitcoinNetwork network = networkFromStorageName(storageNetwork);
        try {
            migrateMisfiledAccountRecords(context);
            SharedPreferences preferences = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray stored = new JSONArray(preferences.getString(preferencesKey(network), "[]"));
            JSONArray records = new JSONArray();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < stored.length(); i++) {
                JSONObject source = stored.optJSONObject(i);
                if (source == null) throw new JSONException("saved_account_key_record_invalid");
                String encoded = source.optString("key", "");
                // Match the existing runtime compatibility defaults for older records.
                String type = WalletAddressType.normalize(
                        source.optString("type", WalletAddressType.P2WPKH));
                long birthday = source.optLong("birthday", 0L);
                int addressCount = source.optInt("address_count", source.has("address_count") ? -1 : DEFAULT_ADDRESS_COUNT);
                // The key's encoded version is authoritative for network placement.
                // Older one-time migrations may have left stale per-record network text.
                validateBackupRecord(encoded, type, birthday, addressCount, network.name(), network);
                if (!seen.add(encoded)) throw new JSONException("saved_account_key_duplicate");
                records.put(new JSONObject()
                        .put("key", encoded)
                        .put("network", network.name())
                        .put("type", type)
                        .put("birthday", birthday)
                        .put("address_count", addressCount));
            }
            return new JSONObject()
                    .put("network", storageNetwork)
                    .put("records", records);
        } catch (JSONException error) {
            throw error;
        } catch (Exception error) {
            JSONException failure = new JSONException("account_key_snapshot_failed");
            failure.initCause(error);
            throw failure;
        }
    }

    /** Captures both network namespaces so a single backup preserves Mainnet and Signet xpubs. */
    public static synchronized JSONObject createBackupSnapshots(Context context) throws JSONException {
        return new JSONObject()
                .put("mainnet", createBackupSnapshot(context, "mainnet"))
                .put("signet", createBackupSnapshot(context, "signet"));
    }

    /** Validates the two independent network lists carried by a current backup. */
    public static void validateBackupSnapshots(JSONObject snapshot) throws JSONException {
        if (snapshot == null || !(snapshot.opt("mainnet") instanceof JSONObject)
                || !(snapshot.opt("signet") instanceof JSONObject)) {
            throw new JSONException("account_key_network_lists_missing");
        }
        validateBackupSnapshot("mainnet", snapshot.getJSONObject("mainnet"));
        validateBackupSnapshot("signet", snapshot.getJSONObject("signet"));
    }

    /** Restores both network lists atomically without merging or overwriting the other wallet data. */
    public static synchronized void restoreBackupSnapshots(Context context, JSONObject snapshot)
            throws JSONException {
        if (context == null) throw new JSONException("restore_context_missing");
        validateBackupSnapshots(snapshot);
        JSONArray mainnetRecords = recordsForRestore(snapshot.getJSONObject("mainnet"));
        JSONArray signetRecords = recordsForRestore(snapshot.getJSONObject("signet"));
        try {
            migrateMisfiledAccountRecords(context);
            SharedPreferences preferences = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            boolean committed = preferences.edit()
                    .putString(preferencesKey(BitcoinNetwork.MAINNET), mainnetRecords.toString())
                    .putString(preferencesKey(BitcoinNetwork.SIGNET), signetRecords.toString())
                    .commit();
            if (!committed) throw new JSONException("watch_only_account_keys_restore_failed");
        } catch (JSONException error) {
            throw error;
        } catch (Exception error) {
            JSONException failure = new JSONException("watch_only_account_keys_restore_failed");
            failure.initCause(error);
            throw failure;
        }
    }

    private static JSONArray recordsForRestore(JSONObject snapshot) throws JSONException {
        BitcoinNetwork network = networkFromStorageName(snapshot.getString("network"));
        JSONArray source = snapshot.getJSONArray("records");
        JSONArray records = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject record = source.getJSONObject(i);
            records.put(new JSONObject()
                    .put("key", record.getString("key"))
                    .put("network", network.name())
                    .put("type", record.getString("type"))
                    .put("birthday", record.getLong("birthday"))
                    .put("address_count", record.optInt("address_count", DEFAULT_ADDRESS_COUNT)));
        }
        return records;
    }

    /** Validates network, account depth, public-key encoding, format, and record metadata. */
    public static void validateBackupSnapshot(String storageNetwork, JSONObject snapshot)
            throws JSONException {
        if (snapshot == null) throw new JSONException("watch_only_account_snapshot_missing");
        BitcoinNetwork network = networkFromStorageName(storageNetwork);
        if (!storageNetwork.equals(snapshot.optString("network", ""))) {
            throw new JSONException("watch_only_account_snapshot_network_mismatch");
        }
        JSONArray records = snapshot.optJSONArray("records");
        if (records == null || records.length() > 1000) {
            throw new JSONException("watch_only_account_list_invalid");
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.optJSONObject(i);
            if (record == null) throw new JSONException("watch_only_account_record_invalid");
            String encoded = record.optString("key", "");
            String type = record.optString("type", "");
            long birthday = record.optLong("birthday", -1L);
            int addressCount = record.optInt("address_count", record.has("address_count") ? -1 : DEFAULT_ADDRESS_COUNT);
            String recordNetwork = record.optString("network", "");
            validateBackupRecord(encoded, type, birthday, addressCount, recordNetwork, network);
            if (!seen.add(encoded)) throw new JSONException("watch_only_account_key_duplicate");
        }
    }

    private static void validateBackupRecord(String encoded, String type, long birthday,
                                             int addressCount, String recordNetwork,
                                             BitcoinNetwork expectedNetwork)
            throws JSONException {
        Format format = formatForWalletType(type);
        if (encoded == null || encoded.isEmpty() || encoded.length() > 256
                || birthday < 0L || !isValidAddressCount(addressCount)
                || format == null || !isSupportedAccountXpubType(type)
                || !expectedNetwork.name().equals(recordNetwork)) {
            throw new JSONException("watch_only_account_metadata_invalid");
        }
        try {
            validateKeyNetwork(encoded, expectedNetwork);
            // This rejects private extended keys, master keys, malformed checksums,
            // invalid account depth, and SLIP-132 keys paired with the wrong script type.
            deserializeAccountKey(encoded, expectedNetwork, format);
        } catch (RuntimeException invalidKey) {
            throw new JSONException("watch_only_account_public_key_invalid");
        }
    }

    private static boolean isSupportedAccountXpubType(String type) {
        return WalletAddressType.P2PKH.equals(type)
                || WalletAddressType.P2SH_P2WPKH.equals(type)
                || WalletAddressType.P2WPKH.equals(type);
    }

    /** Returns the number of stored watch-only accounts for one network without exposing keys. */
    public static int getAccountCount(Context context, BitcoinNetwork network) {
        if (context == null || network == null) {
            return 0;
        }
        try {
            String stored = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(preferencesKey(network), "[]");
            return new JSONArray(stored).length();
        } catch (JSONException | RuntimeException ignored) {
            return 0;
        }
    }

    /** Returns the configured receive/change lookahead address count without deriving scripts. */
    public static int getConfiguredAddressCount(Context context, BitcoinNetwork network) {
        if (context == null || network == null) {
            return 0;
        }
        try {
            String stored = context.getApplicationContext()
                    .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(preferencesKey(network), "[]");
            JSONArray records = new JSONArray(stored);
            long total = 0L;
            for (int i = 0; i < records.length(); i++) {
                org.json.JSONObject record = records.optJSONObject(i);
                if (record != null) {
                    total += 2L * normalizeAddressCount(
                            record.optInt("address_count", DEFAULT_ADDRESS_COUNT));
                }
            }
            return (int) Math.min(Integer.MAX_VALUE, total);
        } catch (JSONException | RuntimeException ignored) {
            return 0;
        }
    }

    public static boolean isValidAddressCount(int addressCount) {
        return addressCount >= MIN_ADDRESS_COUNT && addressCount <= MAX_ADDRESS_COUNT;
    }

    private static int normalizeAddressCount(int addressCount) {
        return isValidAddressCount(addressCount) ? addressCount : DEFAULT_ADDRESS_COUNT;
    }

    private static BitcoinNetwork networkFromStorageName(String storageNetwork) throws JSONException {
        if ("mainnet".equals(storageNetwork)) return BitcoinNetwork.MAINNET;
        if ("signet".equals(storageNetwork)) return BitcoinNetwork.SIGNET;
        throw new JSONException("watch_only_account_network_unsupported");
    }

    /** Network-scoped data prevents Mainnet and Signet imports from mixing. */
    private static String preferencesKey(BitcoinNetwork network) {
        return "account_keys_" + network.name().toLowerCase(java.util.Locale.ROOT);
    }
}
