# B-Lite — Bitcoin Wallet for Android

An open-source Bitcoin wallet for Android, built with BitcoinJ and designed around a simple, clean interface.

---

✨ Features

- ₿ Bitcoin Mainnet
  Send and receive real Bitcoin.

- 👛 Wallet
  Create and load a Bitcoin wallet.

- 🔐 Backup & Restore
  Securely backup and restore wallet data.

- 📤 Send
  Send Bitcoin with transaction details and fee information.

- 📥 Receive
  Display Bitcoin addresses and QR codes.

- 👁️ Watch-Only
  Monitor Bitcoin addresses without private keys.

- 📜 Transactions
  View wallet transaction history.

- 🔄 Synchronization
  Synchronize wallet data with Bitcoin Mainnet or Signet. Mainnet and Signet each support Lite and Full Block sync modes.

- 🌓 System Theme
  Automatically follows the Android light/dark system theme.

---

📱 Screens

Bitcoin Wallet is designed around a simple wallet interface without unnecessary graphics or visual components.

The interface focuses on:

- Wallet balance
- Selected Bitcoin address
- Receive QR code
- Transaction history
- Send and receive actions
- Watch-only address monitoring

---

🔎 Watch-Only

Bitcoin Wallet supports watch-only Bitcoin addresses.

A watch-only address can be used to:

- Monitor the address balance
- View incoming and outgoing transactions
- Display the address and QR code

Watch-only addresses do not contain private keys and cannot be used to spend Bitcoin.

---

🌐 Network

Bitcoin Wallet supports:

Bitcoin Mainnet
Bitcoin Signet

Each network keeps separate wallet and blockchain storage. Sync mode can be selected independently per network:

- Lite: filtered block synchronization with lower data and resource usage.
- Full Block: complete block transaction download for richer blockchain data.

---

🔔 App Updates

B-Lite checks the release manifest at `https://buli-net.github.io/update/version.json` when automatic update checks are enabled. The manifest provides the latest `versionCode`, `versionName`, release date, GitHub Releases download page, and localized Vietnamese/English What's New URLs.

For each release, increase `versionCode` in `app/build.gradle`, publish the signed APK to the B-Lite GitHub Releases page, update the GitHub Pages `update/version.json`, and add the corresponding Vietnamese and English Markdown release notes. The update check compares numeric `versionCode` values. Update APKs must use the same signing key as the installed app.

See the companion update-files README for the GitHub Pages file structure and publishing steps.

---

🛠️ Built With

- Android
- Java
- BitcoinJ
- Gradle

---

🔐 Security

Bitcoin Wallet is designed to keep wallet data on the Android device.

Always maintain a secure backup of your wallet before:

- Restoring a wallet
- Moving to another device
- Modifying wallet data
- Performing wallet maintenance

Never share

- Wallet backups
- Private keys
- Seed phrases
- Wallet credentials

Bitcoin transactions are irreversible. Always verify the recipient address and transaction amount before confirming a transaction.

---

📜 License

Bitcoin Wallet is licensed under the:

Apache License 2.0

See `LICENSE` for the complete license text.

---

⚠️ Disclaimer

Bitcoin Wallet is open-source software provided for informational and personal use.

Use the application responsibly and always maintain secure backups of your wallet data.

---

## Request and NFC

Request Coins creates a BIP21 `bitcoin:` URI and QR code from the selected receive address, optional amount, and label. The same request can be copied, shared, opened in another installed Bitcoin wallet, or sent as a standard `application/bitcoin-paymentrequest` NDEF message when legacy NFC push is available on the device.

The QR and URI flow is available on Mainnet and Signet; incoming requests are checked against the currently selected network. Android versions without legacy NDEF push can still use QR, copy, share, and local-app handling.


### Manual NFC receive behavior

While **Receive NFC** is active on the Send screen, the wallet uses explicit foreground NFC dispatch so Bitcoin URI, PaymentRequest NDEF, HCE/ISO-DEP, and supported protected-tag discoveries are routed back to `SendActivity` before Android's normal activity chooser. The same existing receive handler handles the tag; protected tags add only the password prompt. Automatic NFC launch behavior outside this manual receive mode remains registered through the existing manifest filters.
