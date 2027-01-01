/** Selects and restores a wallet backup. */

package wallet.backup;

import wallet.ui.BaseActivity;

import android.net.Uri;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.os.Bundle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Toast;
import android.widget.Spinner;
import android.text.TextUtils;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import android.view.View;
import android.view.ViewGroup;
import android.util.DisplayMetrics;

import org.bitcoinj.crypto.AesKey;
import org.bitcoinj.wallet.Wallet;

import wallet.security.WalletSecurity;

import wallet.main.MainActivityPresenter;
import wallet.main.R;

public class RestoreActivity extends BaseActivity {

    private final ActivityResultLauncher<ScanOptions> seedQrScanner =
            registerForActivityResult(new ScanContract(), result -> {
                if (result != null && !TextUtils.isEmpty(result.getContents())) {
                    EditText paste = findViewById(R.id.etRecoveryPhrasePaste);
                    paste.setText(result.getContents().trim());
                    distributePhrase(result.getContents());
                }
            });
    private static final int[] SEED_WORD_VIEW_IDS = {R.id.seedWord01, R.id.seedWord02, R.id.seedWord03, R.id.seedWord04, R.id.seedWord05, R.id.seedWord06, R.id.seedWord07, R.id.seedWord08, R.id.seedWord09, R.id.seedWord10, R.id.seedWord11, R.id.seedWord12, R.id.seedWord13, R.id.seedWord14, R.id.seedWord15, R.id.seedWord16, R.id.seedWord17, R.id.seedWord18, R.id.seedWord19, R.id.seedWord20, R.id.seedWord21, R.id.seedWord22, R.id.seedWord23, R.id.seedWord24};
    private int selectedWordCount = 12;

    private ForwardingBackupBundle.Options selectedRestoreOptions = new ForwardingBackupBundle.Options();

    private final ActivityResultLauncher<String[]> backupFileLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    confirmRestore(uri);
                }
            });


    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_restore);

        Toolbar toolbar = findViewById(R.id.toolbar_restore);
        setSupportActionBar(toolbar);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.restore_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        toolbar.setNavigationOnClickListener(v -> finish());

        Button chooseButton = findViewById(R.id.btnChooseRestore);
        chooseButton.setOnClickListener(v -> chooseBackup());

        Spinner wordCount = findViewById(R.id.spinnerSeedWordCount);
        wordCount.setSelection(0);
        wordCount.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                  int position, long id) {
                selectedWordCount = 12 + position * 3;
                updateSeedWordVisibility();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        updateSeedWordVisibility();
        findViewById(R.id.btnDistributeSeedPhrase).setOnClickListener(v -> {
            EditText paste = findViewById(R.id.etRecoveryPhrasePaste);
            distributePhrase(paste.getText().toString());
        });
        findViewById(R.id.btnScanSeedQr).setOnClickListener(v -> {
            ScanOptions options = new ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt(getString(R.string.recovery_phrase_scan_qr))
                    .setBeepEnabled(false)
                    .setOrientationLocked(true);
            seedQrScanner.launch(options);
        });
        EditText birthdayInput = findViewById(R.id.etWalletBirthday);
        Button mnemonicButton = findViewById(R.id.btnRestoreMnemonic);
        mnemonicButton.setOnClickListener(v -> restoreFromMnemonic(birthdayInput));
    }

    private void chooseBackup() {
        backupFileLauncher.launch(new String[]{"application/octet-stream", "application/zip", "*/*"});
    }

    private void updateSeedWordVisibility() {
        for (int i = 1; i <= 24; i++) {
            EditText field = seedWordField(i);
            if (field != null) {
                field.setVisibility(i <= selectedWordCount ? View.VISIBLE : View.GONE);
                if (i > selectedWordCount) field.setText("");
            }
        }
    }

    private EditText seedWordField(int index) {
        if (index < 1 || index > SEED_WORD_VIEW_IDS.length) return null;
        return findViewById(SEED_WORD_VIEW_IDS[index - 1]);
    }

    private void distributePhrase(String phrase) {
        if (phrase == null) return;
        String normalized = phrase.trim().toLowerCase(Locale.US)
                .replaceAll("[\\r\\n\\t,;]+", " ")
                .replaceAll("\\s+", " ");
        if (normalized.isEmpty()) return;
        String[] words = normalized.split(" ");
        if (words.length != 12 && words.length != 15 && words.length != 18
                && words.length != 21 && words.length != 24) {
            Toast.makeText(this, R.string.recovery_phrase_word_count_invalid,
                    Toast.LENGTH_LONG).show();
            return;
        }
        selectedWordCount = words.length;
        Spinner count = findViewById(R.id.spinnerSeedWordCount);
        count.setSelection((words.length - 12) / 3);
        updateSeedWordVisibility();
        for (int i = 1; i <= 24; i++) {
            EditText field = seedWordField(i);
            if (field != null) field.setText(i <= words.length ? words[i - 1] : "");
        }
        Toast.makeText(this, R.string.recovery_phrase_distributed, Toast.LENGTH_SHORT).show();
    }

    private void restoreFromMnemonic(EditText birthdayInput) {
        List<String> words = new ArrayList<>();
        for (int i = 1; i <= selectedWordCount; i++) {
            EditText field = seedWordField(i);
            String word = field == null ? "" : field.getText().toString().trim();
            if (word.isEmpty()) {
                Toast.makeText(this, getString(R.string.recovery_phrase_missing_word, i),
                        Toast.LENGTH_LONG).show();
                if (field != null) field.requestFocus();
                return;
            }
            words.add(word.toLowerCase(Locale.US));
        }
        String mnemonic = TextUtils.join(" ", words);
        String birthday = birthdayInput.getText().toString().trim();

        if (!birthday.isEmpty() && !birthday.matches("\\d{4}-\\d{2}-\\d{2}")) {
            Toast.makeText(this, R.string.invalid_wallet_birthday, Toast.LENGTH_LONG).show();
            return;
        }

        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        if (presenter == null) {
            Toast.makeText(this, R.string.wallet_core_not_ready, Toast.LENGTH_LONG).show();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.mnemonic_restore_question)
                .setMessage(R.string.mnemonic_restore_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.restore_action, (dialog, which) -> {
                    presenter.restoreWalletFromMnemonic(mnemonic, birthday);
                    Toast.makeText(this, R.string.mnemonic_restore_in_progress,
                            Toast.LENGTH_LONG).show();
                    finish();
                })
                .show();
    }

    private void confirmRestore(Uri backupUri) {
        View optionsView = getLayoutInflater().inflate(R.layout.dialog_backup_options, null);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int maxDialogContentHeight = (int) (metrics.heightPixels * 0.62f);
        optionsView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxDialogContentHeight));
        CheckBox forwarding = optionsView.findViewById(R.id.backupOptionForwarding);
        CheckBox contacts = optionsView.findViewById(R.id.backupOptionContacts);
        CheckBox imported = optionsView.findViewById(R.id.backupOptionImportedMetadata);
        CheckBox request = optionsView.findViewById(R.id.backupOptionRequest);
        CheckBox watchOnlyAccounts = optionsView.findViewById(R.id.backupOptionAccountXpubs);
        CheckBox qrTools = optionsView.findViewById(R.id.backupOptionQrTools);
        CheckBox settings = optionsView.findViewById(R.id.backupOptionAppSettings);
        CheckBox expense = optionsView.findViewById(R.id.backupOptionExpenseManager);
        CheckBox calculator = optionsView.findViewById(R.id.backupOptionCalculator);
        CheckBox browser = optionsView.findViewById(R.id.backupOptionBrowser);
        CheckBox games = optionsView.findViewById(R.id.backupOptionGames);
        CheckBox notepad = optionsView.findViewById(R.id.backupOptionNotepad);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.backup_options_title)
                .setMessage(R.string.backup_options_description)
                .setView(optionsView)
                .create();
        optionsView.findViewById(R.id.backupOptionsCancel).setOnClickListener(v -> dialog.dismiss());
        Button confirmButton = optionsView.findViewById(R.id.backupOptionsConfirm);
        confirmButton.setText(R.string.restore_action);
        confirmButton.setOnClickListener(v -> {
            ForwardingBackupBundle.Options selection = new ForwardingBackupBundle.Options();
            selection.forwarding = forwarding.isChecked();
            selection.contacts = contacts.isChecked();
            selection.importedWalletMetadata = imported.isChecked();
            selection.requestMetadata = request.isChecked();
            selection.watchOnlyAccounts = watchOnlyAccounts.isChecked();
            selection.qrTools = qrTools.isChecked();
            selection.appSettings = settings.isChecked();
            selection.expenseManager = expense.isChecked();
            selection.calculator = calculator.isChecked();
            selection.browser = browser.isChecked();
            selection.games = games.isChecked();
            selection.notepad = notepad.isChecked();
            selectedRestoreOptions = selection;
            dialog.dismiss();
            authorizeCurrentWalletForRestore(backupUri);
        });
        dialog.show();
    }

    private void authorizeCurrentWalletForRestore(Uri backupUri) {
        MainActivityPresenter presenter = MainActivityPresenter.getActivePresenter();
        Wallet wallet = MainActivityPresenter.getActiveWallet();

        if (presenter == null || wallet == null) {
            Toast.makeText(
                    this,
                    R.string.wallet_core_not_ready,
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (!WalletSecurity.isEncrypted(wallet)) {
            startRestore(presenter, backupUri, null);
            return;
        }

        View passwordView = getLayoutInflater().inflate(R.layout.dialog_password, null);
        final EditText password = passwordView.findViewById(R.id.dialogPasswordInput);

        new AlertDialog.Builder(this)
                .setTitle(R.string.restore_unlock_title)
                .setMessage(R.string.restore_unlock_message)
                .setView(passwordView)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.restore_action, (dialog, which) -> {
                    String enteredPassword = password.getText().toString();
                    new Thread(() -> {
                        AesKey authorizationKey = WalletSecurity.verifyPassword(
                                wallet, enteredPassword);
                        runOnUiThread(() -> {
                            if (authorizationKey == null) {
                                Toast.makeText(
                                        this,
                                        R.string.wrong_password,
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            startRestore(presenter, backupUri, authorizationKey);
                        });
                    }, "wallet-restore-authorize").start();
                })
                .show();
    }

    private void startRestore(
            MainActivityPresenter presenter,
            Uri backupUri,
            AesKey authorizationKey) {
        Toast.makeText(
                this,
                R.string.restore_in_progress,
                Toast.LENGTH_LONG).show();
        presenter.restoreWallet(backupUri, authorizationKey, selectedRestoreOptions,
                new MainActivityPresenter.RestoreResultListener() {
                    @Override
                    public void onRestoreSucceeded() {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(RestoreActivity.this, R.string.restore_success,
                                Toast.LENGTH_LONG).show();
                        finish();
                    }

                    @Override
                    public void onRestoreFailed(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(
                                RestoreActivity.this,
                                message,
                                Toast.LENGTH_LONG).show();
                        finish();
                    }
                });
    }
}
