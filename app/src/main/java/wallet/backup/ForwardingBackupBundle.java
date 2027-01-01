package wallet.backup;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import wallet.network.NetworkConfig;
import wallet.main.R;
import wallet.ui.LocalizedErrors;
import wallet.contacts.AddressBookStore;
import wallet.games.ArcadeGameDataStore;
import wallet.notepad.NotepadBackupStore;
import wallet.offline.BluetoothSupport;
import wallet.settings.AppUpdateChecker;
import wallet.tools.ExpenseDatabase;
import wallet.watchonly.AccountXpubStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Packages the wallet and user-selectable, restorable application data. */
public final class ForwardingBackupBundle {
    private static final String WALLET_ENTRY = "wallet.wallet";
    private static final String LEGACY_FORWARDING_ENTRY = "forwarding.json";
    private static final String APP_DATA_ENTRY = "appdata.json";
    private static final String CONTACT_AVATAR_ENTRY_PREFIX = "contact-avatars/";
    private static final int LEGACY_FORMAT_VERSION = 1;
    private static final int OLDEST_SUPPORTED_APP_DATA_FORMAT_VERSION = 2;
    private static final int OLDER_SUPPORTED_APP_DATA_FORMAT_VERSION = 3;
    private static final int PREVIOUS_APP_DATA_FORMAT_VERSION = 4;
    private static final int FORMAT_VERSION = 5;
    // Expense snapshots written before schemaVersion was introduced used this layout.
    private static final int LEGACY_EXPENSE_SCHEMA_VERSION = 1;
    private static final long MAX_WALLET_BYTES = 64L * 1024L * 1024L;
    private static final long MAX_PACKAGE_UNCOMPRESSED_BYTES = 96L * 1024L * 1024L;
    private static final int MAX_APP_DATA_JSON_BYTES = 24 * 1024 * 1024;
    private static final int MAX_SINGLE_AVATAR_BYTES = 2 * 1024 * 1024;
    private static final long MAX_TOTAL_AVATAR_BYTES = 24L * 1024L * 1024L;
    private static final String[] IMPORTED_PREFIXES = {"name.", "type.", "bip38."};
    private static final String[] REQUEST_PREFIXES = {"request_nested_pubkey_"};

    private ForwardingBackupBundle() { }

    /** Selection for the optional restorable application-data categories. */
    public static final class Options {
        public boolean forwarding = true;
        public boolean contacts = true;
        public boolean importedWalletMetadata = true;
        public boolean requestMetadata = true;
        public boolean appSettings = true;
        public boolean expenseManager = true;
        public boolean calculator = true;
        public boolean browser = true;
        public boolean games = true;
        public boolean notepad = true;
        public boolean qrTools = true;
        public boolean watchOnlyAccounts = true;

        public boolean hasOptionalData() {
            return forwarding || contacts || importedWalletMetadata || requestMetadata || appSettings
                    || expenseManager || calculator || browser || games || notepad || qrTools
                    || watchOnlyAccounts;
        }
    }

    /** Result of reading a backup, including any staged contact-photo files. */
    public static final class RestorePayload {
        public final JSONObject appDataSnapshot;
        private final File extractedAvatarDirectory;

        private RestorePayload(JSONObject appDataSnapshot, File extractedAvatarDirectory) {
            this.appDataSnapshot = appDataSnapshot;
            this.extractedAvatarDirectory = extractedAvatarDirectory;
        }

        /** Removes staged avatar files after restore completes or fails. */
        public void cleanup() {
            deleteRecursively(extractedAvatarDirectory);
        }
    }

    public static void createArchive(Context context, File walletFile, File archiveFile, Options options)
            throws IOException, JSONException {
        if (context == null || walletFile == null || !walletFile.isFile() || walletFile.length() <= 0L) {
            throw new LocalizedErrors.IOException(R.string.wallet_file_missing);
        }
        if (options == null) options = new Options();
        File parent = archiveFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new LocalizedErrors.IOException(R.string.backup_storage_directory_failed);
        }

        String network = NetworkConfig.storageName(NetworkConfig.get(context));
        JSONObject snapshot;
        try {
            snapshot = options.hasOptionalData() ? createAppDataSnapshot(context, network, options) : null;
        } catch (IOException | JSONException error) {
            if (archiveFile.exists()) archiveFile.delete();
            throw error;
        }
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(archiveFile))) {
            zip.putNextEntry(new ZipEntry(WALLET_ENTRY));
            copy(walletFile, zip, MAX_WALLET_BYTES);
            zip.closeEntry();

            if (snapshot != null) {
                byte[] bytes = snapshot.toString().getBytes(StandardCharsets.UTF_8);
                if (bytes.length > MAX_APP_DATA_JSON_BYTES) {
                    throw new LocalizedErrors.IOException(R.string.backup_archive_too_large);
                }
                zip.putNextEntry(new ZipEntry(APP_DATA_ENTRY));
                zip.write(bytes);
                zip.closeEntry();
                writeContactAvatarEntries(context, snapshot, zip, walletFile.length() + bytes.length);
            }
            zip.finish();
        } catch (IOException error) {
            if (archiveFile.exists()) archiveFile.delete();
            throw error;
        }
    }

    /**
     * Extracts wallet.wallet, optional app data, and staged contact avatars. Legacy raw .wallet files
     * and old ZIPs containing forwarding.json remain supported.
     */
    public static RestorePayload extractWalletFile(File inputFile, File walletOutput) throws IOException {
        if (inputFile == null || !inputFile.isFile() || inputFile.length() <= 0L) {
            throw new LocalizedErrors.IOException(R.string.restore_empty);
        }
        boolean zipFile;
        try (InputStream input = new FileInputStream(inputFile)) {
            int first = input.read(), second = input.read(), third = input.read(), fourth = input.read();
            zipFile = first == 'P' && second == 'K'
                    && ((third == 3 && fourth == 4) || (third == 5 && fourth == 6)
                    || (third == 7 && fourth == 8));
        }
        if (!zipFile) {
            copy(inputFile, walletOutput, MAX_WALLET_BYTES);
            return new RestorePayload(null, null);
        }

        boolean walletFound = false;
        JSONObject appData = null;
        JSONObject legacyForwarding = null;
        File avatarDirectory = new File(walletOutput.getAbsoluteFile().getParentFile(), walletOutput.getName() + ".avatars");
        Set<String> extractedAvatarNames = new HashSet<>();
        long totalBytes = 0L;
        long totalAvatarBytes = 0L;
        byte[] buffer = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(inputFile))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                if (WALLET_ENTRY.equals(name)) {
                    if (walletFound) throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                    walletFound = true;
                    try (OutputStream output = new FileOutputStream(walletOutput)) {
                        int count;
                        while ((count = zip.read(buffer)) != -1) {
                            totalBytes += count;
                            if (totalBytes > MAX_PACKAGE_UNCOMPRESSED_BYTES) {
                                throw new LocalizedErrors.IOException(R.string.restore_too_large);
                            }
                            output.write(buffer, 0, count);
                        }
                    }
                } else if (name.startsWith(CONTACT_AVATAR_ENTRY_PREFIX)) {
                    String avatarName = name.substring(CONTACT_AVATAR_ENTRY_PREFIX.length());
                    if (!isSafeAvatarFileName(avatarName) || !extractedAvatarNames.add(avatarName)) {
                        throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_invalid_or_duplicate);
                    }
                    if (!avatarDirectory.isDirectory() && !avatarDirectory.mkdirs()) {
                        throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_restore_prepare_failed);
                    }
                    File avatarFile = new File(avatarDirectory, avatarName);
                    long thisAvatarBytes = 0L;
                    try (OutputStream output = new FileOutputStream(avatarFile)) {
                        int count;
                        while ((count = zip.read(buffer)) != -1) {
                            thisAvatarBytes += count;
                            totalAvatarBytes += count;
                            totalBytes += count;
                            if (thisAvatarBytes > MAX_SINGLE_AVATAR_BYTES
                                    || totalAvatarBytes > MAX_TOTAL_AVATAR_BYTES
                                    || totalBytes > MAX_PACKAGE_UNCOMPRESSED_BYTES) {
                                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_archive_size_limit);
                            }
                            output.write(buffer, 0, count);
                        }
                    } catch (IOException error) {
                        if (avatarFile.exists()) avatarFile.delete();
                        throw error;
                    }
                    if (thisAvatarBytes == 0L || !isJpegFile(avatarFile)) {
                        throw new LocalizedErrors.IOException(R.string.backup_contact_jpeg_invalid);
                    }
                } else if (APP_DATA_ENTRY.equals(name) || LEGACY_FORWARDING_ENTRY.equals(name)) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    int count;
                    while ((count = zip.read(buffer)) != -1) {
                        totalBytes += count;
                        if (bytes.size() + count > MAX_APP_DATA_JSON_BYTES
                                || totalBytes > MAX_PACKAGE_UNCOMPRESSED_BYTES) {
                            throw new LocalizedErrors.IOException(R.string.backup_archive_too_large);
                        }
                        bytes.write(buffer, 0, count);
                    }
                    try {
                        JSONObject parsed = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                        if (APP_DATA_ENTRY.equals(name)) {
                            if (appData != null) throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                            validateAppDataSnapshot(parsed);
                            appData = parsed;
                        } else {
                            if (legacyForwarding != null) throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                            validateLegacySnapshot(parsed);
                            legacyForwarding = parsed;
                        }
                    } catch (JSONException invalidSnapshot) {
                        throw new LocalizedErrors.IOException(R.string.backup_archive_invalid, invalidSnapshot);
                    }
                } else {
                    // Never extract arbitrary ZIP paths. Unknown entries are safely skipped.
                    int count;
                    while ((count = zip.read(buffer)) != -1) {
                        totalBytes += count;
                        if (totalBytes > MAX_PACKAGE_UNCOMPRESSED_BYTES) {
                            throw new LocalizedErrors.IOException(R.string.restore_too_large);
                        }
                    }
                }
                zip.closeEntry();
            }
        } catch (IOException error) {
            if (walletOutput.exists()) walletOutput.delete();
            deleteRecursively(avatarDirectory);
            throw error;
        }
        if (!walletFound || !walletOutput.isFile() || walletOutput.length() <= 0L) {
            if (walletOutput.exists()) walletOutput.delete();
            deleteRecursively(avatarDirectory);
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
        // Prefer appdata.json when present; otherwise migrate the legacy forwarding snapshot in memory.
        JSONObject snapshot = appData != null ? appData : legacyForwarding;
        try {
            if (appData != null) validateExtractedAvatarSet(appData, extractedAvatarNames);
            else if (!extractedAvatarNames.isEmpty()) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_metadata_missing);
            }
        } catch (IOException | JSONException error) {
            deleteRecursively(avatarDirectory);
            if (walletOutput.exists()) walletOutput.delete();
            throw error instanceof IOException ? (IOException) error
                    : new LocalizedErrors.IOException(R.string.backup_archive_invalid, error);
        }
        return new RestorePayload(snapshot, extractedAvatarNames.isEmpty() ? null : avatarDirectory);
    }

    /** Restores the optional data categories included in a current or legacy backup. */
    public static void restoreAppDataSnapshot(Context context, RestorePayload payload) throws IOException {
        restoreAppDataSnapshot(context, payload, new Options());
    }

    public static void restoreAppDataSnapshot(Context context, RestorePayload payload, Options selected) throws IOException {
        if (context == null || payload == null || payload.appDataSnapshot == null) return;
        if (selected == null) selected = new Options();
        JSONObject snapshot = payload.appDataSnapshot;
        try {
            if (snapshot.optInt("formatVersion", -1) == LEGACY_FORMAT_VERSION) {
                if (selected.forwarding) restoreLegacyForwardingSnapshot(context, snapshot);
                return;
            }
            validateAppDataSnapshot(snapshot);
            String network = NetworkConfig.storageName(NetworkConfig.get(context));
            if (!network.equals(snapshot.getString("network"))) {
                throw new LocalizedErrors.IOException(R.string.restore_network_mismatch);
            }
            JSONObject categories = snapshot.getJSONObject("categories");
            JSONObject expenseSnapshot = null;
            if (selected.expenseManager && categories.has("expenseManager")) {
                expenseSnapshot = migrateExpenseSnapshotToCurrent(
                        categories.getJSONObject("expenseManager"));
            }
            if (selected.forwarding && categories.has("forwarding")) {
                restoreWholePreferences(context, "forwarding_service_" + network,
                        categories.getJSONObject("forwarding").getJSONObject("values"));
            }
            if (selected.qrTools && categories.has("qrTools")) {
                restoreWholePreferences(context, "qr_tools_history",
                        categories.getJSONObject("qrTools").getJSONObject("values"));
            }
            if (selected.contacts && categories.has("contacts")) {
                JSONObject contacts = categories.getJSONObject("contacts");
                // Restore image files before restoring contact records that reference them.
                // Older backup files do not contain the optional "avatars" object.
                if (contacts.has("avatars")) {
                    restoreContactAvatars(context, contacts.getJSONObject("avatars"),
                            payload.extractedAvatarDirectory);
                }
                restoreWholePreferences(context, networkPrefsName("address_book", network),
                        contacts.getJSONObject("values"));
                // Contact preferences now point at the restored avatar set. Prune only files
                // unreferenced by both Mainnet and Signet, since the image directory is shared.
                AddressBookStore.cleanupOrphanedAvatarFiles(context);
            }
            if (selected.importedWalletMetadata && categories.has("importedWalletMetadata")) {
                restoreFilteredPreferences(context, networkPrefsName("imported_wif_wallets", network),
                        categories.getJSONObject("importedWalletMetadata").getJSONObject("values"),
                        ForwardingBackupBundle::isImportedMetadataKey, true);
            }
            if (selected.requestMetadata && categories.has("requestMetadata")) {
                JSONObject requestMetadata = categories.getJSONObject("requestMetadata");
                restoreFilteredPreferences(context, networkPrefsName("wallet_selection", network),
                        requestMetadata.getJSONObject("values"),
                        ForwardingBackupBundle::isRequestMetadataKey, true);
                // Bluetooth merchant details and the Request screen's receive-payment
                // checkbox belong to the same optional Request data category. Restoring
                // this preference does not start the receiver service; it is considered
                // when the user next opens the Request screen.
                if (requestMetadata.has("bluetoothSettings")) {
                    restoreFilteredPreferences(context, BluetoothSupport.PREFS,
                            requestMetadata.getJSONObject("bluetoothSettings").getJSONObject("values"),
                            ForwardingBackupBundle::isBluetoothRequestSettingKey, true);
                }
            }
            if (selected.watchOnlyAccounts && categories.has("watchOnlyAccounts")) {
                AccountXpubStore.restoreBackupSnapshots(context,
                        categories.getJSONObject("watchOnlyAccounts"));
                // Wallet startup re-derives and registers the imported receive/change
                // lookahead scripts from these account keys before SPV synchronization.
            }
            if (expenseSnapshot != null) {
                restoreWholePreferences(context, "expense_manager_preferences",
                        expenseSnapshot.getJSONObject("preferences").getJSONObject("values"));
                restoreExpenseDatabase(context, expenseSnapshot);
            }
            if (selected.calculator && categories.has("calculator")) {
                restoreWholePreferences(context, "calculator_preferences",
                        categories.getJSONObject("calculator").getJSONObject("values"));
            }
            if (selected.browser && categories.has("browser")) {
                restoreWholePreferences(context, "browser_storage",
                        categories.getJSONObject("browser").getJSONObject("values"));
            }
            if (selected.notepad && categories.has("notepad")) {
                NotepadBackupStore.restoreSnapshot(context, categories.getJSONObject("notepad"));
            }
            if (selected.games && categories.has("games")) {
                JSONObject games = categories.getJSONObject("games");
                if (games.has("storage")) {
                    restoreWholePreferences(context, ArcadeGameDataStore.PREFERENCES_NAME,
                            games.getJSONObject("storage").getJSONObject("values"));
                } else {
                    // Compatibility with backups created before game data was unified.
                    JSONObject unifiedValues = migrateLegacyGameValues(games);
                    restoreWholePreferences(context, ArcadeGameDataStore.PREFERENCES_NAME,
                            unifiedValues);
                }
                if (!ArcadeGameDataStore.markRestored(context)) {
                    throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
                }
            }
            if (selected.appSettings && categories.has("appSettings")) {
                JSONObject settings = categories.getJSONObject("appSettings");
                if (settings.has("moneyDisplay")) {
                    restoreWholePreferences(context, "money_display_preferences",
                            settings.getJSONObject("moneyDisplay").getJSONObject("values"));
                }
                if (settings.has("syncMode")) {
                    String syncKey = network.equals("signet") ? "sync_mode_signet" : "sync_mode_mainnet";
                    JSONObject values = settings.getJSONObject("syncMode").getJSONObject("values");
                    if (values.has(syncKey)) {
                        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(
                                "bitcoin_network", Context.MODE_PRIVATE);
                        Object value = decodeValue(values.getJSONObject(syncKey));
                        if (!(value instanceof String)
                                || !("LITE".equals(value) || "FULL".equals(value))) {
                            throw new LocalizedErrors.IOException(R.string.backup_app_data_invalid);
                        }
                        if (!prefs.edit().putString(syncKey, (String) value).commit()) {
                            throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
                        }
                    }
                }
                if (settings.has("reportSettings")) {
                    restoreReportSettings(context,
                            settings.getJSONObject("reportSettings").getJSONObject("values"));
                }
                if (settings.has("updateSettings")) {
                    restoreUpdateSettings(context,
                            settings.getJSONObject("updateSettings").getJSONObject("values"));
                    // Scheduling and notification cleanup are secondary effects. They must
                    // never turn an otherwise successful wallet restore into a failure.
                    AppUpdateChecker.onAppSettingsRestored(context);
                }
                if (settings.has("networkSettings")) {
                    restoreFilteredPreferences(context, "bitcoin_network",
                            settings.getJSONObject("networkSettings").getJSONObject("values"),
                            ForwardingBackupBundle::isRestorableNetworkSettingKey, true);
                }
            }
        } catch (IOException error) {
            throw error;
        } catch (Exception error) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid, error);
        }
    }

    private static JSONObject createAppDataSnapshot(Context context, String network, Options options)
            throws JSONException, IOException {
        JSONObject root = new JSONObject();
        root.put("formatVersion", FORMAT_VERSION);
        root.put("network", network);
        JSONObject categories = new JSONObject();
        if (options.forwarding) {
            categories.put("forwarding", createPreferencesSnapshot(context,
                    "forwarding_service_" + network, key -> true));
        }
        if (options.contacts) {
            JSONObject contacts = createPreferencesSnapshot(context,
                    networkPrefsName("address_book", network), key -> "entries".equals(key));
            contacts.put("avatars", createContactAvatarsSnapshot(context));
            categories.put("contacts", contacts);
        }
        if (options.qrTools) {
            categories.put("qrTools", createPreferencesSnapshot(context,
                    "qr_tools_history", key -> "entries".equals(key)));
        }
        if (options.importedWalletMetadata) {
            categories.put("importedWalletMetadata", createPreferencesSnapshot(context,
                    networkPrefsName("imported_wif_wallets", network),
                    ForwardingBackupBundle::isImportedMetadataKey));
        }
        if (options.requestMetadata) {
            JSONObject requestMetadata = createPreferencesSnapshot(context,
                    networkPrefsName("wallet_selection", network),
                    ForwardingBackupBundle::isRequestMetadataKey);
            requestMetadata.put("bluetoothSettings", createPreferencesSnapshot(context,
                    BluetoothSupport.PREFS, ForwardingBackupBundle::isBluetoothRequestSettingKey));
            categories.put("requestMetadata", requestMetadata);
        }
        if (options.watchOnlyAccounts) {
            categories.put("watchOnlyAccounts", AccountXpubStore.createBackupSnapshots(context));
        }
        if (options.expenseManager) {
            categories.put("expenseManager", createExpenseManagerSnapshot(context));
        }
        if (options.calculator) {
            categories.put("calculator", createPreferencesSnapshot(context,
                    "calculator_preferences", key -> true));
        }
        if (options.browser) {
            categories.put("browser", createPreferencesSnapshot(context,
                    "browser_storage", key -> true));
        }
        if (options.notepad) {
            try {
                categories.put("notepad", NotepadBackupStore.createSnapshot(context));
            } catch (Exception error) {
                throw new LocalizedErrors.IOException(R.string.notepad_export_failed, error,
                        LocalizedErrors.resource(R.string.error_unknown));
            }
        }
        if (options.games) {
            ArcadeGameDataStore.ensureMigrated(context);
            JSONObject games = new JSONObject();
            games.put("storage", createPreferencesSnapshot(context,
                    ArcadeGameDataStore.PREFERENCES_NAME, ArcadeGameDataStore::isBackupKey));
            categories.put("games", games);
        }
        if (options.appSettings) {
            JSONObject settings = new JSONObject();
            settings.put("moneyDisplay", createPreferencesSnapshot(context,
                    "money_display_preferences", key -> true));
            String syncKey = network.equals("signet") ? "sync_mode_signet" : "sync_mode_mainnet";
            settings.put("syncMode", createPreferencesSnapshot(context, "bitcoin_network",
                    key -> syncKey.equals(key)));
            // Include only user-configurable report/update settings. Crash prompt state,
            // pending crash data, and update-notification state remain device-local.
            settings.put("reportSettings", createPreferencesSnapshot(context,
                    "issue_report_settings", key -> "recipient_email".equals(key)));
            settings.put("updateSettings", createPreferencesSnapshot(context,
                    "app_update_preferences", ForwardingBackupBundle::isRestorableUpdateSettingKey));
            // Include both networks so one app-settings selection preserves each network's
            // independent peer limit and trusted-peer configuration. Active network and sync
            // mode are intentionally excluded from this snapshot.
            settings.put("networkSettings", createPreferencesSnapshot(context,
                    "bitcoin_network", ForwardingBackupBundle::isRestorableNetworkSettingKey));
            categories.put("appSettings", settings);
        }
        root.put("categories", categories);
        return root;
    }

    private static JSONObject migrateLegacyGameValues(JSONObject games)
            throws JSONException, IOException {
        JSONObject unified = new JSONObject();
        JSONObject scores = games.getJSONObject("scores").getJSONObject("values");
        java.util.Iterator<String> scoreKeys = scores.keys();
        while (scoreKeys.hasNext()) {
            String gameKey = scoreKeys.next();
            String targetKey = "score." + gameKey;
            if (!ArcadeGameDataStore.isValidBackupKey(targetKey)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            unified.put(targetKey, scores.getJSONObject(gameKey));
        }

        JSONObject progress = games.getJSONObject("progress").getJSONObject("values");
        java.util.Iterator<String> progressKeys = progress.keys();
        while (progressKeys.hasNext()) {
            String legacyKey = progressKeys.next();
            if (!legacyKey.startsWith("saved_game_")) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            String targetKey = "progress." + legacyKey.substring("saved_game_".length());
            if (!ArcadeGameDataStore.isValidBackupKey(targetKey)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            unified.put(targetKey, progress.getJSONObject(legacyKey));
        }
        validateGameStorageValues(unified);
        return unified;
    }

    private static void validateGameStorageValues(JSONObject values)
            throws IOException, JSONException {
        java.util.Iterator<String> keys = values.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!ArcadeGameDataStore.isValidBackupKey(key)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            JSONObject typed = values.getJSONObject(key);
            Object decoded = decodeValue(typed);
            if (key.startsWith("score.") && !(decoded instanceof Integer)
                    || key.startsWith("progress.") && !(decoded instanceof String)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
    }

    private static JSONObject createExpenseManagerSnapshot(Context context)
            throws JSONException, IOException {
        JSONObject root = new JSONObject();
        root.put("schemaVersion", ExpenseDatabase.DATABASE_VERSION);
        root.put("preferences", createPreferencesSnapshot(context,
                "expense_manager_preferences", key -> true));
        JSONArray transactions = new JSONArray();
        JSONArray budgets = new JSONArray();
        File databaseFile = context.getDatabasePath("personal_expenses.db");
        if (databaseFile.isFile() && databaseFile.length() > 0L) {
            SQLiteDatabase database = SQLiteDatabase.openDatabase(databaseFile.getAbsolutePath(),
                    null, SQLiteDatabase.OPEN_READONLY);
            try {
                try (Cursor cursor = database.rawQuery(
                        "SELECT id,type,amount,currency,category,transaction_date,note FROM transactions ORDER BY id", null)) {
                    while (cursor.moveToNext()) {
                        JSONObject item = new JSONObject();
                        item.put("id", cursor.getLong(0));
                        item.put("type", cursor.getInt(1));
                        item.put("amount", cursor.getString(2));
                        item.put("currency", cursor.getString(3));
                        item.put("category", cursor.getString(4));
                        item.put("date", cursor.getString(5));
                        item.put("note", cursor.getString(6));
                        transactions.put(item);
                    }
                }
                try (Cursor cursor = database.rawQuery(
                        "SELECT month,currency,amount FROM budgets ORDER BY month,currency", null)) {
                    while (cursor.moveToNext()) {
                        JSONObject item = new JSONObject();
                        item.put("month", cursor.getString(0));
                        item.put("currency", cursor.getString(1));
                        item.put("amount", cursor.getString(2));
                        budgets.put(item);
                    }
                }
            } finally {
                database.close();
            }
        }
        root.put("transactions", transactions);
        root.put("budgets", budgets);
        return root;
    }

    private static void restoreExpenseDatabase(Context context, JSONObject snapshot)
            throws IOException, JSONException {
        ExpenseDatabase helper = new ExpenseDatabase(context);
        SQLiteDatabase database = null;
        try {
            // Opening through SQLiteOpenHelper ensures onCreate/onUpgrade completes
            // before backup rows are imported. The helper writes user_version only
            // after its schema callback succeeds.
            database = helper.getWritableDatabase();
            database.beginTransaction();
            database.delete("transactions", null, null);
            database.delete("budgets", null, null);
            JSONArray transactions = snapshot.getJSONArray("transactions");
            for (int i = 0; i < transactions.length(); i++) {
                JSONObject item = transactions.getJSONObject(i);
                ContentValues values = new ContentValues();
                values.put("id", item.getLong("id"));
                values.put("type", item.getInt("type"));
                values.put("amount", item.getString("amount"));
                values.put("currency", item.getString("currency"));
                values.put("category", item.getString("category"));
                values.put("transaction_date", item.getString("date"));
                values.put("note", item.getString("note"));
                database.insertOrThrow("transactions", null, values);
            }
            JSONArray budgets = snapshot.getJSONArray("budgets");
            for (int i = 0; i < budgets.length(); i++) {
                JSONObject item = budgets.getJSONObject(i);
                ContentValues values = new ContentValues();
                values.put("month", item.getString("month"));
                values.put("currency", item.getString("currency"));
                values.put("amount", item.getString("amount"));
                database.insertOrThrow("budgets", null, values);
            }
            database.setTransactionSuccessful();
        } catch (android.database.SQLException error) {
            throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed, error);
        } finally {
            if (database != null && database.inTransaction()) database.endTransaction();
            helper.close();
        }
    }

    /**
     * Converts a versioned expense backup snapshot to the schema used by this app.
     * Backups created before schemaVersion existed are treated as schema version 1.
     * Add an explicit one-version migration here whenever DATABASE_VERSION increases.
     */
    private static JSONObject migrateExpenseSnapshotToCurrent(JSONObject source)
            throws IOException, JSONException {
        int sourceVersion = source.optInt("schemaVersion", LEGACY_EXPENSE_SCHEMA_VERSION);
        int targetVersion = ExpenseDatabase.DATABASE_VERSION;
        if (sourceVersion < LEGACY_EXPENSE_SCHEMA_VERSION || sourceVersion > targetVersion) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }

        JSONObject migrated = new JSONObject(source.toString());
        while (sourceVersion < targetVersion) {
            switch (sourceVersion) {
                // When schema version 2 is introduced, add the concrete
                // schema-1-to-2 JSON transformation here before advancing to 2.
                default:
                    throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
        migrated.put("schemaVersion", targetVersion);
        validateExpenseSnapshot(migrated);
        return migrated;
    }

    private static JSONObject createPreferencesSnapshot(Context context, String preferencesName,
                                                         KeyFilter filter)
            throws JSONException, IOException {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
        JSONObject root = new JSONObject();
        JSONObject values = new JSONObject();
        for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
            String key = entry.getKey();
            if (key == null || !filter.accept(key)) continue;
            values.put(key, encodeValue(entry.getValue()));
        }
        root.put("values", values);
        return root;
    }

    private static JSONObject encodeValue(Object value) throws JSONException, IOException {
        JSONObject typed = new JSONObject();
        if (value instanceof String) {
            typed.put("type", "string");
            typed.put("value", value);
        } else if (value instanceof Boolean) {
            typed.put("type", "boolean");
            typed.put("value", value.toString());
        } else if (value instanceof Integer) {
            typed.put("type", "int");
            typed.put("value", value.toString());
        } else if (value instanceof Long) {
            typed.put("type", "long");
            typed.put("value", value.toString());
        } else if (value instanceof Float) {
            typed.put("type", "float");
            typed.put("value", value.toString());
        } else if (value instanceof Set<?>) {
            JSONArray array = new JSONArray();
            for (Object member : (Set<?>) value) {
                if (!(member instanceof String)) throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
                array.put(member);
            }
            typed.put("type", "string_set");
            typed.put("value", array);
        } else {
            throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
        }
        return typed;
    }

    /** Records only safe avatar filenames in JSON; image bytes are separate ZIP entries. */
    private static JSONObject createContactAvatarsSnapshot(Context context)
            throws IOException, JSONException {
        JSONObject avatars = new JSONObject();
        Set<String> included = new HashSet<>();
        long totalBytes = 0L;
        for (AddressBookStore.Entry contact : AddressBookStore.load(context)) {
            String fileName = contact.avatarFileName;
            if (fileName == null || fileName.isEmpty() || !included.add(fileName)) continue;
            if (!isSafeAvatarFileName(fileName)) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_filename_invalid);
            }
            File avatar = AddressBookStore.getAvatarFile(context, fileName);
            if (avatar == null || !avatar.isFile() || avatar.length() <= 0L) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_missing_create_failed);
            }
            if (avatar.length() > MAX_SINGLE_AVATAR_BYTES) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_size_limit);
            }
            totalBytes += avatar.length();
            if (totalBytes > MAX_TOTAL_AVATAR_BYTES) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatars_total_size_limit);
            }
            if (!isJpegFile(avatar)) throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_jpeg_invalid);
            avatars.put(fileName, true);
        }
        return avatars;
    }

    private static void writeContactAvatarEntries(Context context, JSONObject snapshot, ZipOutputStream zip,
                                                  long packageBytesAlreadyWritten) throws IOException {
        JSONObject categories = snapshot.optJSONObject("categories");
        JSONObject contacts = categories == null ? null : categories.optJSONObject("contacts");
        JSONObject avatars = contacts == null ? null : contacts.optJSONObject("avatars");
        if (avatars == null) return;
        long totalAvatarBytes = 0L;
        long packageBytes = packageBytesAlreadyWritten;
        java.util.Iterator<String> names = avatars.keys();
        while (names.hasNext()) {
            String fileName = names.next();
            if (!isSafeAvatarFileName(fileName)) throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_filename_invalid);
            File avatar = AddressBookStore.getAvatarFile(context, fileName);
            if (avatar == null || !avatar.isFile() || avatar.length() <= 0L
                    || avatar.length() > MAX_SINGLE_AVATAR_BYTES || !isJpegFile(avatar)) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_missing_or_invalid);
            }
            totalAvatarBytes += avatar.length();
            packageBytes += avatar.length();
            if (totalAvatarBytes > MAX_TOTAL_AVATAR_BYTES) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatars_total_size_limit);
            }
            if (packageBytes > MAX_PACKAGE_UNCOMPRESSED_BYTES) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_package_size_limit);
            }
            zip.putNextEntry(new ZipEntry(CONTACT_AVATAR_ENTRY_PREFIX + fileName));
            copy(avatar, zip, MAX_SINGLE_AVATAR_BYTES);
            zip.closeEntry();
        }
    }

    private static void validateContactAvatars(JSONObject avatars) throws IOException, JSONException {
        java.util.Iterator<String> names = avatars.keys();
        while (names.hasNext()) {
            String fileName = names.next();
            if (!isSafeAvatarFileName(fileName) || !avatars.optBoolean(fileName, false)) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_metadata_invalid);
            }
        }
    }

    private static void validateExtractedAvatarSet(JSONObject snapshot, Set<String> extractedNames)
            throws IOException, JSONException {
        JSONObject categories = snapshot.optJSONObject("categories");
        JSONObject contacts = categories == null ? null : categories.optJSONObject("contacts");
        JSONObject avatars = contacts == null ? null : contacts.optJSONObject("avatars");
        Set<String> expected = new HashSet<>();
        if (avatars != null) {
            validateContactAvatars(avatars);
            java.util.Iterator<String> keys = avatars.keys();
            while (keys.hasNext()) expected.add(keys.next());
        }
        if (!expected.equals(extractedNames)) {
            throw new LocalizedErrors.IOException(R.string.backup_contact_metadata_missing);
        }
    }

    private static void restoreContactAvatars(Context context, JSONObject avatars, File extractedDirectory)
            throws IOException, JSONException {
        validateContactAvatars(avatars);
        if (avatars.length() == 0) return;
        if (extractedDirectory == null || !extractedDirectory.isDirectory()) {
            throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_files_missing);
        }
        File directory = AddressBookStore.getAvatarDirectory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_directory_failed);
        }
        java.util.Iterator<String> names = avatars.keys();
        while (names.hasNext()) {
            String fileName = names.next();
            File source = new File(extractedDirectory, fileName);
            File target = AddressBookStore.getAvatarFile(context, fileName);
            if (target == null || !source.isFile() || source.length() <= 0L
                    || source.length() > MAX_SINGLE_AVATAR_BYTES || !isJpegFile(source)) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_restore_file_invalid);
            }
            File temporary = new File(directory, fileName + ".restore.tmp");
            File previous = new File(directory, fileName + ".restore.bak");
            if (temporary.exists() && !temporary.delete()) {
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_restore_prepare_failed);
            }
            copy(source, temporary, MAX_SINGLE_AVATAR_BYTES);
            if (previous.exists() && !previous.delete()) {
                temporary.delete();
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_previous_replace_failed);
            }
            boolean hadTarget = target.exists();
            if (hadTarget && !target.renameTo(previous)) {
                temporary.delete();
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_preserve_failed);
            }
            if (!temporary.renameTo(target)) {
                if (hadTarget && previous.exists()) previous.renameTo(target);
                temporary.delete();
                throw new LocalizedErrors.IOException(R.string.backup_contact_avatar_restore_failed);
            }
            if (previous.exists()) previous.delete();
        }
    }

    private static boolean isSafeAvatarFileName(String fileName) {
        return fileName != null && fileName.matches("avatar_[a-f0-9]{32}\\.jpg");
    }

    private static boolean isJpegFile(File file) throws IOException {
        if (file == null || !file.isFile() || file.length() < 4L) return false;
        try (InputStream input = new FileInputStream(file)) {
            int first = input.read();
            int second = input.read();
            if (first != 0xff || second != 0xd8) return false;
        }
        try (InputStream input = new FileInputStream(file)) {
            long skip = file.length() - 2L;
            while (skip > 0L) {
                long count = input.skip(skip);
                if (count <= 0L) return false;
                skip -= count;
            }
            return input.read() == 0xff && input.read() == 0xd9;
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static void restoreLegacyForwardingSnapshot(Context context, JSONObject snapshot)
            throws IOException, JSONException {
        validateLegacySnapshot(snapshot);
        String network = NetworkConfig.storageName(NetworkConfig.get(context));
        if (!network.equals(snapshot.getString("network"))) {
            throw new LocalizedErrors.IOException(R.string.restore_network_mismatch);
        }
        restoreWholePreferences(context, "forwarding_service_" + network,
                snapshot.getJSONObject("values"));
    }

    private static void restoreWholePreferences(Context context, String name, JSONObject values)
            throws IOException, JSONException {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(name, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit().clear();
        putValues(editor, values, key -> true);
        if (!editor.commit()) throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
    }

    private static void restoreFilteredPreferences(Context context, String name, JSONObject values,
                                                   KeyFilter filter, boolean replaceMatching)
            throws IOException, JSONException {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(name, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        if (replaceMatching) {
            for (String key : preferences.getAll().keySet()) {
                if (filter.accept(key)) editor.remove(key);
            }
        }
        putValues(editor, values, filter);
        if (!editor.commit()) throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
    }

    private static void putValues(SharedPreferences.Editor editor, JSONObject values, KeyFilter filter)
            throws IOException, JSONException {
        java.util.Iterator<String> keys = values.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key == null || key.isEmpty() || !filter.accept(key)) continue;
            Object value = decodeValue(values.getJSONObject(key));
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof Set<?>) {
                @SuppressWarnings("unchecked") Set<String> strings = (Set<String>) value;
                editor.putStringSet(key, new HashSet<>(strings));
            } else throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
        }
    }

    private static Object decodeValue(JSONObject typed) throws IOException, JSONException {
        String type = typed.getString("type");
        String value = typed.optString("value", "");
        switch (type) {
            case "string": return value;
            case "boolean": return Boolean.parseBoolean(value);
            case "int": return Integer.parseInt(value);
            case "long": return Long.parseLong(value);
            case "float": return Float.parseFloat(value);
            case "string_set":
                JSONArray array = typed.getJSONArray("value");
                Set<String> strings = new HashSet<>();
                for (int i = 0; i < array.length(); i++) strings.add(array.getString(i));
                return strings;
            default: throw new LocalizedErrors.IOException(R.string.backup_app_data_restore_failed);
        }
    }

    private static String networkPrefsName(String base, String network) {
        return "mainnet".equals(network) ? base : base + "_" + network;
    }

    private static boolean isImportedMetadataKey(String key) {
        if ("addresses".equals(key) || "address_list_v2".equals(key)) return true;
        for (String prefix : IMPORTED_PREFIXES) if (key.startsWith(prefix)) return true;
        return false;
    }

    private static boolean isRequestMetadataKey(String key) {
        if ("selected_watch_address".equals(key) || "selected_imported_address".equals(key)) return true;
        for (String prefix : REQUEST_PREFIXES) if (key.startsWith(prefix)) return true;
        return false;
    }

    private static boolean isBluetoothRequestSettingKey(String key) {
        return BluetoothSupport.KEY_OWN_NAME.equals(key)
                || BluetoothSupport.KEY_BLUETOOTH_ADDRESS.equals(key)
                || BluetoothSupport.KEY_ACCEPT_PAYMENTS.equals(key);
    }

    private static void validateAppDataSnapshot(JSONObject snapshot) throws IOException, JSONException {
        String network = snapshot.optString("network", "");
        int formatVersion = snapshot.optInt("formatVersion", -1);
        if ((formatVersion != FORMAT_VERSION
                && formatVersion != PREVIOUS_APP_DATA_FORMAT_VERSION
                && formatVersion != OLDER_SUPPORTED_APP_DATA_FORMAT_VERSION
                && formatVersion != OLDEST_SUPPORTED_APP_DATA_FORMAT_VERSION)
                || !("mainnet".equals(network) || "signet".equals(network))
                || !(snapshot.opt("categories") instanceof JSONObject)) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
        JSONObject categories = snapshot.getJSONObject("categories");
        java.util.Iterator<String> keys = categories.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!"forwarding".equals(key) && !"contacts".equals(key) && !"qrTools".equals(key)
                    && !"importedWalletMetadata".equals(key) && !"requestMetadata".equals(key)
                    && !"appSettings".equals(key) && !"expenseManager".equals(key)
                    && !"calculator".equals(key) && !"browser".equals(key)
                    && !"games".equals(key) && !"notepad".equals(key)
                    && !"watchOnlyAccounts".equals(key)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            JSONObject category = categories.getJSONObject(key);
            if ("watchOnlyAccounts".equals(key)) {
                AccountXpubStore.validateBackupSnapshots(category);
            } else if ("expenseManager".equals(key)) {
                validateValues(category.getJSONObject("preferences").getJSONObject("values"), name -> true);
                validateExpenseSnapshot(category);
            } else if ("calculator".equals(key) || "browser".equals(key)) {
                validateValues(category.getJSONObject("values"), name -> true);
            } else if ("notepad".equals(key)) {
                validateNotepadSnapshot(category);
            } else if ("qrTools".equals(key)) {
                JSONObject values = category.getJSONObject("values");
                validateValues(values, name -> "entries".equals(name));
                validateQrToolsSnapshot(values);
            } else if ("games".equals(key)) {
                if (category.has("storage")) {
                    validateGameStorageValues(category.getJSONObject("storage").getJSONObject("values"));
                } else if (formatVersion == OLDEST_SUPPORTED_APP_DATA_FORMAT_VERSION) {
                    // Accept the former split score/progress representation.
                    validateValues(category.getJSONObject("scores").getJSONObject("values"), name -> true);
                    validateValues(category.getJSONObject("progress").getJSONObject("values"), name -> true);
                } else {
                    throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                }
            } else if ("appSettings".equals(key)) {
                if (category.has("moneyDisplay")) {
                    validateValues(category.getJSONObject("moneyDisplay").getJSONObject("values"), name -> true);
                }
                if (category.has("syncMode")) {
                    String syncKey = "signet".equals(network) ? "sync_mode_signet" : "sync_mode_mainnet";
                    validateValues(category.getJSONObject("syncMode").getJSONObject("values"),
                            name -> syncKey.equals(name));
                }
                if (category.has("reportSettings")) {
                    JSONObject values = category.getJSONObject("reportSettings").getJSONObject("values");
                    validateValues(values, name -> "recipient_email".equals(name));
                    if (values.has("recipient_email")) {
                        Object recipient = decodeValue(values.getJSONObject("recipient_email"));
                        if (!(recipient instanceof String) || ((String) recipient).length() > 4096) {
                            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                        }
                    }
                }
                if (category.has("updateSettings")) {
                    validateUpdateSettingsValues(
                            category.getJSONObject("updateSettings").getJSONObject("values"));
                }
                if (category.has("networkSettings")) {
                    validateValues(category.getJSONObject("networkSettings").getJSONObject("values"),
                            ForwardingBackupBundle::isRestorableNetworkSettingKey);
                    validateNetworkSettingsValues(
                            category.getJSONObject("networkSettings").getJSONObject("values"));
                }
            } else {
                JSONObject values = category.getJSONObject("values");
                KeyFilter filter;
                switch (key) {
                    case "contacts": filter = name -> "entries".equals(name);
                    break;
                    case "importedWalletMetadata": filter = ForwardingBackupBundle::isImportedMetadataKey;
                    break;
                    case "requestMetadata": filter = ForwardingBackupBundle::isRequestMetadataKey;
                    break;
                    default: filter = name -> true;
                    break;
                }
                validateValues(values, filter);
                if ("requestMetadata".equals(key) && category.has("bluetoothSettings")) {
                    JSONObject bluetoothValues = category.getJSONObject("bluetoothSettings")
                            .getJSONObject("values");
                    validateValues(bluetoothValues, ForwardingBackupBundle::isBluetoothRequestSettingKey);
                    validateBluetoothRequestSettingsValues(bluetoothValues);
                }
                if ("contacts".equals(key) && category.has("avatars")) {
                    validateContactAvatars(category.getJSONObject("avatars"));
                }
            }
        }
    }


    private static boolean isRestorableNetworkSettingKey(String key) {
        return "trusted_peer_mainnet".equals(key)
                || "trusted_peer_signet".equals(key)
                || "trusted_peer_only_mainnet".equals(key)
                || "trusted_peer_only_signet".equals(key)
                || "max_peer_connections_mainnet".equals(key)
                || "max_peer_connections_signet".equals(key);
    }

    private static void validateBluetoothRequestSettingsValues(JSONObject values)
            throws IOException, JSONException {
        if (values.has(BluetoothSupport.KEY_OWN_NAME)) {
            Object value = decodeValue(values.getJSONObject(BluetoothSupport.KEY_OWN_NAME));
            if (!(value instanceof String) || ((String) value).length() > 32) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
        if (values.has(BluetoothSupport.KEY_BLUETOOTH_ADDRESS)) {
            Object value = decodeValue(values.getJSONObject(BluetoothSupport.KEY_BLUETOOTH_ADDRESS));
            if (!(value instanceof String)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            String address = (String) value;
            if (!address.isEmpty() && !address.equals(BluetoothSupport.normalizeMac(address))) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
        if (values.has(BluetoothSupport.KEY_ACCEPT_PAYMENTS)) {
            Object value = decodeValue(values.getJSONObject(BluetoothSupport.KEY_ACCEPT_PAYMENTS));
            if (!(value instanceof Boolean)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
    }

    private static void validateNetworkSettingsValues(JSONObject values)
            throws IOException, JSONException {
        String[] stringKeys = {"trusted_peer_mainnet", "trusted_peer_signet"};
        for (String key : stringKeys) {
            if (values.has(key)) {
                Object value = decodeValue(values.getJSONObject(key));
                if (!(value instanceof String) || ((String) value).length() > 4096) {
                    throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                }
            }
        }
        String[] booleanKeys = {"trusted_peer_only_mainnet", "trusted_peer_only_signet"};
        for (String key : booleanKeys) {
            if (values.has(key) && !(decodeValue(values.getJSONObject(key)) instanceof Boolean)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
        String[] intKeys = {"max_peer_connections_mainnet", "max_peer_connections_signet"};
        for (String key : intKeys) {
            if (values.has(key)) {
                Object value = decodeValue(values.getJSONObject(key));
                if (!(value instanceof Integer)
                        || !NetworkConfig.isValidMaxPeerConnections((Integer) value)) {
                    throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
                }
            }
        }
    }

    private static boolean isRestorableUpdateSettingKey(String key) {
        return "update_host".equals(key)
                || "automatic_check_enabled".equals(key)
                || "automatic_check_interval_minutes".equals(key);
    }

    private static void restoreReportSettings(Context context, JSONObject values)
            throws IOException, JSONException {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences("issue_report_settings", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit().remove("recipient_email");
        if (values.has("recipient_email")) {
            Object recipient = decodeValue(values.getJSONObject("recipient_email"));
            // Keep invalid/oversized legacy values from blocking restoration of the wallet.
            if (recipient instanceof String && ((String) recipient).length() <= 320) {
                editor.putString("recipient_email", (String) recipient);
            }
        }
        editor.apply();
    }

    private static void restoreUpdateSettings(Context context, JSONObject values)
            throws IOException, JSONException {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences("app_update_preferences", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit()
                .remove("update_host")
                .remove("automatic_check_enabled")
                .remove("automatic_check_interval_minutes");

        if (values.has("update_host")) {
            Object savedHost = decodeValue(values.getJSONObject("update_host"));
            if (savedHost instanceof String) {
                String normalized = AppUpdateChecker.normalizeUpdateHost((String) savedHost);
                if (normalized != null) editor.putString("update_host", normalized);
            }
        }
        if (values.has("automatic_check_enabled")) {
            Object enabled = decodeValue(values.getJSONObject("automatic_check_enabled"));
            if (enabled instanceof Boolean) {
                editor.putBoolean("automatic_check_enabled", (Boolean) enabled);
            }
        }
        if (values.has("automatic_check_interval_minutes")) {
            Object interval = decodeValue(values.getJSONObject("automatic_check_interval_minutes"));
            long minutes = interval instanceof Number ? ((Number) interval).longValue() : -1L;
            if (minutes >= Integer.MIN_VALUE && minutes <= Integer.MAX_VALUE) {
                int candidate = (int) minutes;
                for (int supported : AppUpdateChecker.getSupportedAutomaticCheckIntervalsMinutes()) {
                    if (candidate == supported) {
                        editor.putInt("automatic_check_interval_minutes", candidate);
                        break;
                    }
                }
            }
        }
        editor.apply();
    }

    private static void validateUpdateSettingsValues(JSONObject values)
            throws IOException, JSONException {
        validateValues(values, ForwardingBackupBundle::isRestorableUpdateSettingKey);

        if (values.has("update_host")) {
            Object host = decodeValue(values.getJSONObject("update_host"));
            if (!(host instanceof String) || ((String) host).length() > 512) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
        if (values.has("automatic_check_enabled")
                && !(decodeValue(values.getJSONObject("automatic_check_enabled")) instanceof Boolean)) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
        if (values.has("automatic_check_interval_minutes")) {
            Object interval = decodeValue(values.getJSONObject("automatic_check_interval_minutes"));
            if (!(interval instanceof Integer || interval instanceof Long)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
    }

    private static void validateQrToolsSnapshot(JSONObject values) throws IOException, JSONException {
        if (!values.has("entries")) return;
        Object decoded = decodeValue(values.getJSONObject("entries"));
        if (!(decoded instanceof String)) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }

        JSONArray entries = new JSONArray((String) decoded);
        if (entries.length() > 300) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.getJSONObject(i);
            String id = entry.getString("id");
            String content = entry.getString("content");
            String format = entry.getString("format");
            String type = entry.getString("type");
            String source = entry.getString("source");
            Object timestampValue = entry.get("timestamp");
            Object favoriteValue = entry.get("favorite");
            if (id.isEmpty() || id.length() > 128 || !ids.add(id)
                    || content.isEmpty() || content.length() > MAX_APP_DATA_JSON_BYTES
                    || format.length() > 64 || type.isEmpty() || type.length() > 64
                    || !("scanned".equals(source) || "generated".equals(source))
                    || !(timestampValue instanceof Number)
                    || ((Number) timestampValue).longValue() < 0L
                    || !(favoriteValue instanceof Boolean)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
    }

    private static void validateNotepadSnapshot(JSONObject category)
            throws IOException, JSONException {
        JSONArray notes = category.getJSONArray("notes");
        if (notes.length() > 10000) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
        for (int i = 0; i < notes.length(); i++) {
            JSONObject note = notes.getJSONObject(i);
            String title = note.getString("title");
            String content = note.getString("content");
            long createdAt = note.getLong("createdAt");
            long updatedAt = note.getLong("updatedAt");
            long deletedAt = note.getLong("deletedAt");
            note.getBoolean("pinned");
            if (title.length() > 4096 || content.length() > 1_000_000
                    || createdAt < 0 || updatedAt < 0 || deletedAt < 0) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
    }

    private static void validateExpenseSnapshot(JSONObject category) throws IOException, JSONException {
        int schemaVersion = category.optInt("schemaVersion", LEGACY_EXPENSE_SCHEMA_VERSION);
        if (schemaVersion != LEGACY_EXPENSE_SCHEMA_VERSION) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
        JSONArray transactions = category.getJSONArray("transactions");
        for (int i = 0; i < transactions.length(); i++) {
            JSONObject item = transactions.getJSONObject(i);
            long id = item.getLong("id");
            int type = item.getInt("type");
            String amount = item.getString("amount");
            String currency = item.getString("currency");
            String date = item.getString("date");
            if (id <= 0 || (type != 0 && type != 1) || !isValidDecimal(amount)
                    || !currency.matches("[A-Z]{3}") || !date.matches("\\d{4}-\\d{2}-\\d{2}")) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            item.getString("category");
            item.getString("note");
        }
        JSONArray budgets = category.getJSONArray("budgets");
        for (int i = 0; i < budgets.length(); i++) {
            JSONObject item = budgets.getJSONObject(i);
            if (!item.getString("month").matches("\\d{4}-\\d{2}")
                    || !item.getString("currency").matches("[A-Z]{3}")
                    || !isValidDecimal(item.getString("amount"))) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
        }
    }

    private static boolean isValidDecimal(String value) {
        if (value == null || value.length() > 64) return false;
        try {
            return new java.math.BigDecimal(value).signum() >= 0;
        }
        catch (NumberFormatException error) {
            return false;
        }
    }

    private static void validateValues(JSONObject values, KeyFilter filter)
            throws IOException, JSONException {
        java.util.Iterator<String> keys = values.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (key == null || !filter.accept(key)) {
                throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
            }
            decodeValue(values.getJSONObject(key));
        }
    }

    private static void validateLegacySnapshot(JSONObject snapshot) throws IOException, JSONException {
        if (snapshot.optInt("formatVersion", -1) != LEGACY_FORMAT_VERSION
                || snapshot.optString("network", "").isEmpty()
                || !(snapshot.opt("values") instanceof JSONObject)) {
            throw new LocalizedErrors.IOException(R.string.backup_archive_invalid);
        }
    }

    private interface KeyFilter {
        boolean accept(String key);
    }

    private static void copy(File inputFile, OutputStream output, long limit) throws IOException {
        byte[] buffer = new byte[8192];
        long total = 0L;
        try (InputStream input = new FileInputStream(inputFile)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > limit) throw new LocalizedErrors.IOException(R.string.restore_too_large);
                output.write(buffer, 0, count);
            }
        }
    }

    private static void copy(File inputFile, File outputFile, long limit) throws IOException {
        File parent = outputFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new LocalizedErrors.IOException(R.string.backup_storage_directory_failed);
        }
        try (OutputStream output = new FileOutputStream(outputFile)) {
            copy(inputFile, output, limit);
        } catch (IOException error) {
            if (outputFile.exists()) outputFile.delete();
            throw error;
        }
    }
}
