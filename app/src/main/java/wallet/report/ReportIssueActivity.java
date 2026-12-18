package wallet.report;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.StatFs;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Patterns;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.FileProvider;

import org.bitcoinj.core.Transaction;
import org.bitcoinj.wallet.Wallet;
import org.bouncycastle.util.encoders.Hex;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import wallet.main.R;
import wallet.main.MainActivityPresenter;
import wallet.network.NetworkConfig;
import wallet.security.WalletSecurity;
import wallet.ui.BaseActivity;

/** Lets users configure a recipient and prepare a privacy-conscious issue report. */
public final class ReportIssueActivity extends BaseActivity {
    private EditText recipientInput;
    private EditText descriptionInput;
    private CheckBox includeDeviceInfo;
    private CheckBox includeCrashDetails;
    private CheckBox includeWalletDump;
    private CheckBox includeTransactionData;
    private CheckBox includeDiagnosticLogs;
    private CheckBox includeHeapDump;
    private TextView crashStatus;
    private Button clearCrashButton;
    private Button shareButton;
    private String savedRecipient;
    private boolean reportGenerationInProgress;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_report_issue);

        Toolbar toolbar = findViewById(R.id.toolbar_report_issue);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(R.string.report_issue_title);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        recipientInput = findViewById(R.id.report_recipient_input);
        descriptionInput = findViewById(R.id.report_description_input);
        includeDeviceInfo = findViewById(R.id.report_include_device_info);
        includeCrashDetails = findViewById(R.id.report_include_crash_details);
        includeWalletDump = findViewById(R.id.report_include_wallet_dump);
        includeTransactionData = findViewById(R.id.report_include_transaction_data);
        includeDiagnosticLogs = findViewById(R.id.report_include_diagnostic_logs);
        includeHeapDump = findViewById(R.id.report_include_heap_dump);
        crashStatus = findViewById(R.id.report_crash_status);
        clearCrashButton = findViewById(R.id.report_clear_crash);
        shareButton = findViewById(R.id.report_share);

        savedRecipient = ReportSettings.getRecipient(this);
        recipientInput.setText(savedRecipient);
        updateCrashAvailability();

        findViewById(R.id.report_save_recipient).setOnClickListener(v -> saveRecipient());
        shareButton.setOnClickListener(v -> shareReport());
        clearCrashButton.setOnClickListener(v -> confirmClearCrash());
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateCrashAvailability();
    }

    private void saveRecipient() {
        String candidate = recipientInput.getText().toString().trim();
        if (candidate.equals(savedRecipient)) {
            Toast.makeText(this, R.string.report_recipient_unchanged, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!candidate.isEmpty() && (candidate.length() > 254
                || !Patterns.EMAIL_ADDRESS.matcher(candidate).matches())) {
            recipientInput.setError(getString(R.string.report_email_invalid));
            return;
        }

        Wallet wallet = MainActivityPresenter.getActiveWallet();
        if (wallet == null) {
            Toast.makeText(this, R.string.wallet_not_ready, Toast.LENGTH_LONG).show();
            return;
        }
        if (!WalletSecurity.isEncrypted(wallet)) {
            persistRecipient(candidate);
            return;
        }

        View passwordView = getLayoutInflater().inflate(R.layout.dialog_password, null);
        EditText passwordInput = passwordView.findViewById(R.id.dialogPasswordInput);
        new AlertDialog.Builder(this)
                .setTitle(R.string.report_password_title)
                .setMessage(R.string.report_password_message)
                .setView(passwordView)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.report_save_recipient, (dialog, which) -> verifyAndSaveRecipient(
                        wallet, candidate, passwordInput.getText().toString()))
                .show();
    }

    private void verifyAndSaveRecipient(Wallet wallet, String candidate, String password) {
        new Thread(() -> {
            boolean valid = false;
            try {
                valid = WalletSecurity.verifyPassword(wallet, password) != null;
            } catch (RuntimeException ignored) {
                valid = false;
            }
            final boolean authorized = valid;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (MainActivityPresenter.getActiveWallet() != wallet) {
                    Toast.makeText(this, R.string.report_wallet_changed, Toast.LENGTH_LONG).show();
                    return;
                }
                if (!authorized) {
                    Toast.makeText(this, R.string.wrong_password, Toast.LENGTH_LONG).show();
                    return;
                }
                persistRecipient(candidate);
            });
        }, "report-recipient-authorization").start();
    }

    private void persistRecipient(String recipient) {
        ReportSettings.setRecipient(this, recipient);
        savedRecipient = recipient;
        recipientInput.setText(recipient);
        recipientInput.setError(null);
        Toast.makeText(this, recipient.isEmpty()
                ? R.string.report_recipient_cleared
                : R.string.report_recipient_saved, Toast.LENGTH_SHORT).show();
    }

    private void shareReport() {
        if (reportGenerationInProgress) {
            return;
        }
        String recipient = ReportSettings.getRecipient(this);
        if (recipient.isEmpty()) {
            recipientInput.setError(getString(R.string.report_recipient_required));
            recipientInput.requestFocus();
            return;
        }
        String visibleRecipient = recipientInput.getText().toString().trim();
        if (!recipient.equals(visibleRecipient)) {
            Toast.makeText(this, R.string.report_recipient_save_before_share, Toast.LENGTH_LONG).show();
            return;
        }

        boolean hasCrash = CrashReporter.hasPendingCrash(this);
        String description = descriptionInput.getText().toString().trim();
        boolean attachCrash = hasCrash && includeCrashDetails.isChecked();
        boolean attachWalletDump = includeWalletDump.isChecked();
        boolean attachTransactionData = includeTransactionData.isChecked();
        boolean attachDiagnosticLogs = includeDiagnosticLogs.isChecked();
        boolean attachHeapDump = includeHeapDump.isChecked();
        if (description.isEmpty() && !attachCrash && !attachDiagnosticLogs
                && !attachWalletDump && !attachTransactionData && !attachHeapDump) {
            descriptionInput.setError(getString(R.string.report_description_required));
            descriptionInput.requestFocus();
            return;
        }

        StringBuilder report = new StringBuilder();
        if (!description.isEmpty()) {
            report.append(getString(R.string.report_body_problem)).append('\n')
                    .append(description).append("\n\n");
        }
        if (includeDeviceInfo.isChecked()) {
            appendApplicationAndDeviceInfo(report);
        }
        String crashDetails = null;
        if (attachCrash) {
            try {
                String crash = CrashReporter.readPendingCrash(this);
                if (!crash.isEmpty()) {
                    crashDetails = crash;
                    // Keep the email body compact and attach the complete stack trace as a file.
                    report.append(getString(R.string.report_crash_attachment_note)).append('\n');
                } else {
                    report.append(getString(R.string.report_crash_read_failed)).append('\n');
                }
            } catch (IOException ignored) {
                report.append(getString(R.string.report_crash_read_failed)).append('\n');
            }
        }

        final String crashDetailsForAttachment = crashDetails;
        if (attachDiagnosticLogs) {
            report.append(getString(R.string.report_diagnostic_attachment_note)).append('\n');
        }
        if (attachWalletDump || attachTransactionData || attachHeapDump) {
            StringBuilder selectedAttachments = new StringBuilder();
            if (attachWalletDump) {
                selectedAttachments.append(getString(R.string.report_wallet_dump_label));
            }
            if (attachTransactionData) {
                appendAttachmentLabel(selectedAttachments,
                        getString(R.string.report_transaction_data_label));
            }
            if (attachHeapDump) {
                appendAttachmentLabel(selectedAttachments,
                        getString(R.string.report_heap_dump_label));
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.report_sensitive_confirm_title)
                    .setMessage(getString(R.string.report_sensitive_confirm_message,
                            selectedAttachments.toString()))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.report_sensitive_confirm_continue,
                            (dialog, which) -> prepareAndShareReport(
                                    recipient, report.toString(), attachWalletDump,
                                    attachTransactionData, attachDiagnosticLogs, attachHeapDump,
                                    crashDetailsForAttachment))
                    .show();
            return;
        }

        if (crashDetailsForAttachment != null || attachDiagnosticLogs) {
            prepareAndShareReport(recipient, report.toString(), false, false,
                    attachDiagnosticLogs, false, crashDetailsForAttachment);
        } else {
            startEmailShare(recipient, report.toString(), new ArrayList<>());
        }
    }

    private void prepareAndShareReport(String recipient, String reportText,
                                       boolean attachWalletDump, boolean attachTransactionData,
                                       boolean attachDiagnosticLogs, boolean attachHeapDump,
                                       String crashDetails) {
        boolean walletDataRequested = attachWalletDump || attachTransactionData;
        Wallet wallet = walletDataRequested ? MainActivityPresenter.getActiveWallet() : null;
        if (walletDataRequested && wallet == null) {
            Toast.makeText(this, R.string.wallet_not_ready, Toast.LENGTH_LONG).show();
            return;
        }

        reportGenerationInProgress = true;
        shareButton.setEnabled(false);
        Toast.makeText(this, R.string.report_prepare_attachments, Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            List<Uri> attachmentUris = new ArrayList<>();
            List<File> createdFiles = new ArrayList<>();
            Exception failure = null;
            try {
                File reportDirectory = new File(getCacheDir(), "report");
                if (!reportDirectory.exists() && !reportDirectory.mkdirs()) {
                    throw new IOException("Could not create report cache directory");
                }
                clearPreviousReportAttachments(reportDirectory);

                if (crashDetails != null && !crashDetails.isEmpty()) {
                    File crashFile = createCrashReportFile(reportDirectory, crashDetails);
                    createdFiles.add(crashFile);
                    attachmentUris.add(FileProvider.getUriForFile(
                            this, getPackageName() + ".qrfileprovider", crashFile));
                }
                if (attachDiagnosticLogs) {
                    File diagnosticsFile = createDiagnosticArchive(reportDirectory);
                    createdFiles.add(diagnosticsFile);
                    attachmentUris.add(FileProvider.getUriForFile(
                            this, getPackageName() + ".qrfileprovider", diagnosticsFile));
                }
                if (attachWalletDump) {
                    File dumpFile = createWalletDumpFile(reportDirectory, wallet);
                    createdFiles.add(dumpFile);
                    attachmentUris.add(FileProvider.getUriForFile(
                            this, getPackageName() + ".qrfileprovider", dumpFile));
                }
                if (attachTransactionData) {
                    File transactionFile = createTransactionDataFile(reportDirectory, wallet);
                    createdFiles.add(transactionFile);
                    attachmentUris.add(FileProvider.getUriForFile(
                            this, getPackageName() + ".qrfileprovider", transactionFile));
                }
                if (attachHeapDump) {
                    File heapDumpFile = createHeapDumpFile(reportDirectory);
                    createdFiles.add(heapDumpFile);
                    attachmentUris.add(FileProvider.getUriForFile(
                            this, getPackageName() + ".qrfileprovider", heapDumpFile));
                }
            } catch (Exception error) {
                failure = error;
                DiagnosticLogger.recordNonFatal("issue_report", "prepare_attachments", error);
            }

            final Exception preparationFailure = failure;
            final List<Uri> preparedUris = attachmentUris;
            final List<File> preparedFiles = createdFiles;
            runOnUiThread(() -> {
                reportGenerationInProgress = false;
                if (isFinishing() || isDestroyed()) {
                    deleteFiles(preparedFiles);
                    return;
                }
                shareButton.setEnabled(true);
                if (preparationFailure != null) {
                    deleteFiles(preparedFiles);
                    Toast.makeText(this, R.string.report_attachment_prepare_failed,
                            Toast.LENGTH_LONG).show();
                    return;
                }
                startEmailShare(recipient, reportText, preparedUris);
            });
        }, "report-attachment-export").start();
    }

    private File createCrashReportFile(File reportDirectory, String crashDetails) throws IOException {
        File file = File.createTempFile("crash-report-", ".txt", reportDirectory);
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(file, false), StandardCharsets.UTF_8)) {
            writer.write(crashDetails);
            if (!crashDetails.endsWith("\n")) {
                writer.write('\n');
            }
        } catch (IOException error) {
            file.delete();
            throw error;
        }
        return file;
    }

    private File createDiagnosticArchive(File reportDirectory) throws IOException {
        File file = new File(reportDirectory, "diagnostic-logs.zip");
        DiagnosticLogger.createDiagnosticArchive(this, file);
        return file;
    }

    private void appendAttachmentLabel(StringBuilder labels, String label) {
        if (labels.length() > 0) {
            labels.append(getString(R.string.report_attachment_list_separator));
        }
        labels.append(label);
    }

    private File createHeapDumpFile(File reportDirectory) throws IOException {
        File rawFile = new File(reportDirectory, "heap-dump.hprof");
        File archiveFile = new File(reportDirectory, "heap-dump.hprof.zip");
        long requiredBytes = Math.max(256L * 1024L * 1024L,
                Runtime.getRuntime().maxMemory() * 5L / 4L);
        rawFile.delete();
        archiveFile.delete();
        StatFs storage = new StatFs(reportDirectory.getAbsolutePath());
        if (storage.getAvailableBytes() < requiredBytes) {
            throw new IOException("Insufficient free space for heap dump");
        }
        try {
            Debug.dumpHprofData(rawFile.getAbsolutePath());
            if (!rawFile.isFile() || rawFile.length() <= 0L
                    || rawFile.length() > 512L * 1024L * 1024L) {
                throw new IOException("Heap dump is missing or exceeds the raw size limit");
            }
            byte[] buffer = new byte[8192];
            try (FileInputStream input = new FileInputStream(rawFile);
                 ZipOutputStream output = new ZipOutputStream(
                         new FileOutputStream(archiveFile, false))) {
                output.putNextEntry(new ZipEntry("heap-dump.hprof"));
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
                output.closeEntry();
            }
            if (!archiveFile.isFile() || archiveFile.length() <= 0L
                    || archiveFile.length() > 20L * 1024L * 1024L) {
                throw new IOException("Compressed heap dump is invalid or too large");
            }
            return archiveFile;
        } catch (IOException | RuntimeException error) {
            archiveFile.delete();
            throw error;
        } catch (OutOfMemoryError error) {
            archiveFile.delete();
            throw new IOException("Not enough memory to create heap dump", error);
        } finally {
            rawFile.delete();
        }
    }

    private File createWalletDumpFile(File reportDirectory, Wallet wallet) throws IOException {
        File file = File.createTempFile("wallet-dump-", ".txt", reportDirectory);
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(file, false), StandardCharsets.UTF_8)) {
            writer.write(getString(R.string.report_dump_file_heading));
            writer.write("\n\n");
            // Keep transaction records in their own separately consented attachment.
            // includePrivateKeys=false prevents raw private-key data from being printed.
            writer.write(wallet.toString(false, false, null, false, true, null));
        } catch (RuntimeException | IOException error) {
            file.delete();
            throw error;
        }
        return file;
    }

    private File createTransactionDataFile(File reportDirectory, Wallet wallet) throws IOException {
        File file = File.createTempFile("transaction-data-", ".txt", reportDirectory);
        try (OutputStreamWriter writer = new OutputStreamWriter(
                new FileOutputStream(file, false), StandardCharsets.UTF_8)) {
            List<Transaction> transactions = new ArrayList<>(wallet.getTransactions(true));
            writer.write(getString(R.string.report_transaction_file_heading));
            writer.write('\n');
            writer.write(getString(R.string.report_transaction_count, transactions.size()));
            writer.write("\n\n");
            if (transactions.isEmpty()) {
                writer.write(getString(R.string.report_transaction_none));
                writer.write('\n');
            } else {
                int index = 1;
                for (Transaction transaction : transactions) {
                    writer.write(getString(R.string.report_transaction_entry, index++));
                    writer.write('\n');
                    writer.write(getString(R.string.report_transaction_id,
                            transaction.getTxId().toString()));
                    writer.write('\n');
                    writer.write(transaction.toString());
                    writer.write('\n');
                    writer.write(getString(R.string.report_transaction_raw));
                    writer.write('\n');
                    writer.write(Hex.toHexString(transaction.serialize()));
                    writer.write("\n\n");
                }
            }
        } catch (RuntimeException | IOException error) {
            file.delete();
            throw error;
        }
        return file;
    }

    private void startEmailShare(String recipient, String reportText, List<Uri> attachments) {
        Intent emailIntent;
        if (attachments == null || attachments.isEmpty()) {
            emailIntent = new Intent(Intent.ACTION_SENDTO);
            emailIntent.setData(Uri.fromParts("mailto", recipient, null));
            emailIntent.putExtra(Intent.EXTRA_TEXT, reportText);
        } else {
            emailIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
            // This branch is used only when real file attachments are present.
            emailIntent.setType("message/rfc822");
            emailIntent.putExtra(Intent.EXTRA_EMAIL, new String[]{recipient});
            emailIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(attachments));
            ClipData clipData = ClipData.newUri(
                    getContentResolver(), getString(R.string.report_attachment_content_label), attachments.get(0));
            for (int i = 1; i < attachments.size(); i++) {
                clipData.addItem(new ClipData.Item(attachments.get(i)));
            }
            emailIntent.setClipData(clipData);
            emailIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            emailIntent.putExtra(Intent.EXTRA_TEXT, reportText);
        }
        emailIntent.putExtra(Intent.EXTRA_SUBJECT, getString(
                R.string.report_email_subject, appVersionName()));
        try {
            startActivity(Intent.createChooser(emailIntent, getString(R.string.report_share_chooser)));
            DiagnosticLogger.clearPendingIncident(this);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, R.string.report_share_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void clearPreviousReportAttachments(File reportDirectory) {
        File[] files = reportDirectory.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isFile() && (file.getName().startsWith("crash-report-")
                    || file.getName().startsWith("wallet-dump-")
                    || file.getName().startsWith("transaction-data-")
                    || file.getName().equals("diagnostic-logs.zip")
                    || file.getName().equals("heap-dump.hprof.zip")
                    || file.getName().equals("heap-dump.hprof"))) {
                file.delete();
            }
        }
    }

    private void deleteFiles(List<File> files) {
        for (File file : files) {
            if (file != null) {
                file.delete();
            }
        }
    }

    private void appendApplicationAndDeviceInfo(StringBuilder report) {
        report.append(getString(R.string.report_body_app_device)).append('\n');
        PackageInfo packageInfo = getPackageInformation();
        String versionName = packageInfo.versionName == null ? "" : packageInfo.versionName;
        report.append(getString(R.string.report_meta_version, versionName,
                packageInfo.getLongVersionCode())).append('\n');
        report.append(getString(R.string.report_meta_package, getPackageName())).append('\n');
        report.append(getString(R.string.report_meta_android, Build.VERSION.RELEASE, Build.VERSION.SDK_INT))
                .append('\n');
        report.append(getString(R.string.report_meta_device, Build.MANUFACTURER, Build.MODEL)).append('\n');
        report.append(getString(R.string.report_meta_network, NetworkConfig.get(this).name())).append("\n\n");
    }

    private PackageInfo getPackageInformation() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException impossible) {
            return new PackageInfo();
        }
    }

    private String appVersionName() {
        String versionName = getPackageInformation().versionName;
        return versionName == null ? "" : versionName;
    }

    private void updateCrashAvailability() {
        if (includeCrashDetails == null) {
            return;
        }
        boolean available = CrashReporter.hasPendingCrash(this);
        includeCrashDetails.setVisibility(available ? View.VISIBLE : View.GONE);
        crashStatus.setVisibility(available ? View.VISIBLE : View.GONE);
        clearCrashButton.setVisibility(available ? View.VISIBLE : View.GONE);
        if (!available) {
            includeCrashDetails.setChecked(false);
        }
    }

    private void confirmClearCrash() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.report_clear_crash_title)
                .setMessage(R.string.report_clear_crash_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.report_clear_crash, (dialog, which) -> {
                    CrashReporter.clearPendingCrash(this);
                    updateCrashAvailability();
                    Toast.makeText(this, R.string.report_crash_cleared, Toast.LENGTH_SHORT).show();
                })
                .show();
    }
}
