/** Selects and restores a wallet backup. */

package wallet.backup;

import wallet.ui.BaseActivity;

import android.net.Uri;
import android.text.TextUtils;
import android.content.Intent;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import android.os.Bundle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Toast;
import android.view.View;
import android.view.ViewGroup;
import android.util.DisplayMetrics;

import org.bitcoinj.crypto.AesKey;
import org.bitcoinj.crypto.MnemonicCode;
import org.bitcoinj.wallet.Wallet;

import wallet.security.WalletSecurity;

import wallet.main.MainActivityPresenter;
import wallet.main.R;

public class RestoreActivity extends BaseActivity {

    private ForwardingBackupBundle.Options selectedRestoreOptions = new ForwardingBackupBundle.Options();

    private final ActivityResultLauncher<ScanOptions> recoveryPhraseQrLauncher =
            registerForActivityResult(new ScanContract(), result -> {
                String scanned = result.getContents();
                if (TextUtils.isEmpty(scanned)) return;
                try {
                    java.util.List<String> words = new java.util.ArrayList<>();
                    for (String word : scanned.trim().split("\\s+")) {
                        if (!word.isEmpty()) words.add(word.toLowerCase(java.util.Locale.US));
                    }
                    new MnemonicCode().check(words);
                    EditText input = findViewById(R.id.etRecoveryPhrase);
                    String phrase = android.text.TextUtils.join(" ", words);
                    input.setText(phrase);
                    input.setSelection(input.length());
                } catch (Exception error) {
                    Toast.makeText(this, R.string.recovery_phrase_qr_invalid, Toast.LENGTH_LONG).show();
                }
            });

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

        EditText mnemonicInput = findViewById(R.id.etRecoveryPhrase);
        EditText birthdayInput = findViewById(R.id.etWalletBirthday);
        Button mnemonicButton = findViewById(R.id.btnRestoreMnemonic);
        mnemonicButton.setOnClickListener(v ->
                restoreFromMnemonic(mnemonicInput, birthdayInput));
        findViewById(R.id.btnScanRecoveryPhraseQr).setOnClickListener(v -> {
            ScanOptions options = new ScanOptions()
                    .setPrompt(getString(R.string.scan_recovery_phrase_qr))
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setBeepEnabled(false);
            recoveryPhraseQrLauncher.launch(options);
        });
        findViewById(R.id.btnImportWifKey).setOnClickListener(v ->
                startActivity(new Intent(this, wallet.importwallet.WalletImportWifActivity.class)));
    }

    private void chooseBackup() {
        backupFileLauncher.launch(new String[]{"application/octet-stream", "application/zip", "*/*"});
    }

    private void restoreFromMnemonic(
            EditText mnemonicInput,
            EditText birthdayInput) {
        String mnemonic = mnemonicInput.getText().toString().trim();
        String birthday = birthdayInput.getText().toString().trim();

        if (mnemonic.isEmpty()) {
            Toast.makeText(this, R.string.recovery_phrase_required, Toast.LENGTH_LONG).show();
            return;
        }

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
                    Toast.makeText(
                            this,
                            R.string.mnemonic_restore_in_progress,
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
