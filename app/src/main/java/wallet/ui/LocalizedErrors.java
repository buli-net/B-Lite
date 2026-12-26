package wallet.ui;

import android.content.Context;
import wallet.main.R;

/** Localized resource-backed exceptions for validation and user-facing operation failures. */
public final class LocalizedErrors {
    private LocalizedErrors() { }

    public interface ResourceMessage {
        int resourceId();
        Object[] resourceArguments();
    }

    private static final class ResourceArgument {
        final int id;
        ResourceArgument(int id) {
            this.id = id;
        }
    }

    public static Object resource(int id) {
        return new ResourceArgument(id);
    }

    public static class IOException extends java.io.IOException implements ResourceMessage {
        private final int id;
        private final Object[] args;
        public IOException(int id, Object... args) {
            super((String) null);
            this.id = id;
            this.args = args == null ? new Object[0] : args.clone();
        }
        public IOException(int id, Throwable cause) {
            super((String) null, cause);
            this.id = id;
            this.args = new Object[0];
        }
        public IOException(int id, Throwable cause, Object... args) {
            super((String) null, cause);
            this.id = id;
            this.args = args == null ? new Object[0] : args.clone();
        }
        @Override
        public int resourceId() {
            return id;
        }
        @Override
        public Object[] resourceArguments() {
            return args.clone();
        }
    }

    public static class IllegalArgumentException extends java.lang.IllegalArgumentException implements ResourceMessage {
        private final int id;
        private final Object[] args;
        public IllegalArgumentException(int id, Object... args) {
            super((String) null);
            this.id = id;
            this.args = args == null ? new Object[0] : args.clone();
        }
        public IllegalArgumentException(int id, Throwable cause) {
            super((String) null, cause);
            this.id = id;
            this.args = new Object[0];
        }
        @Override
        public int resourceId() {
            return id;
        }
        @Override
        public Object[] resourceArguments() {
            return args.clone();
        }
    }

    public static class IllegalStateException extends java.lang.IllegalStateException implements ResourceMessage {
        private final int id;
        private final Object[] args;
        public IllegalStateException(int id, Object... args) {
            super((String) null);
            this.id = id;
            this.args = args == null ? new Object[0] : args.clone();
        }
        public IllegalStateException(int id, Throwable cause) {
            super((String) null, cause);
            this.id = id;
            this.args = new Object[0];
        }
        @Override
        public int resourceId() {
            return id;
        }
        @Override
        public Object[] resourceArguments() {
            return args.clone();
        }
    }

    public static String resolve(Context context, Throwable error) {
        if (context == null) return "";
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof ResourceMessage) {
                ResourceMessage message = (ResourceMessage) current;
                Object[] args = message.resourceArguments();
                for (int i = 0; i < args.length; i++) {
                    if (args[i] instanceof ResourceArgument) args[i] = context.getString(((ResourceArgument) args[i]).id);
                }
                try {
                    return context.getString(message.resourceId(), args);
                }
                catch (RuntimeException ignored) {
                    return context.getString(R.string.error_unknown);
                }
            }
            if (current instanceof org.json.JSONException) {
                return context.getString(R.string.backup_app_data_invalid);
            }
            int nestedCodeResource = resourceForErrorCode(current.getMessage());
            if (nestedCodeResource != 0) return context.getString(nestedCodeResource);
            if (current instanceof wallet.security.WalletSecurity.WalletSecurityException) {
                switch (((wallet.security.WalletSecurity.WalletSecurityException) current).getCode()) {
                    case wallet.security.WalletSecurity.ERROR_ALREADY_ENCRYPTED:
                        return context.getString(R.string.wallet_already_encrypted);
                    case wallet.security.WalletSecurity.ERROR_LOCKED:
                        return context.getString(R.string.wallet_locked);
                    case wallet.security.WalletSecurity.ERROR_NO_DETERMINISTIC_SEED:
                        return context.getString(R.string.recovery_phrase_unavailable);
                    case wallet.security.WalletSecurity.ERROR_UNSUPPORTED_ENCRYPTION:
                        return context.getString(R.string.security_unsupported_wallet_encryption);
                    default:
                        return context.getString(R.string.error_unknown);
                }
            }
        }
        int codeResource = resourceForErrorCode(error == null ? null : error.getMessage());
        if (codeResource != 0) return context.getString(codeResource);
        // Never expose raw exception text: third-party libraries and lower-level
        // protocol code often return English diagnostics, host names, or implementation details.
        return context.getString(R.string.error_unknown);
    }

    private static int resourceForErrorCode(String code) {
        if (code == null) return 0;
        switch (code) {
            case "wallet_not_ready":
            case "network_not_ready":
                return R.string.wallet_not_ready;
            case "wallet_syncing":
                return R.string.wallet_syncing_error;
            case "wallet_locked":
                return R.string.wallet_locked;
            case "forwarding_disabled":
                return R.string.forwarding_status_disabled_before_confirmation;
            case "forwarding_invalid_destination_network":
                return R.string.forwarding_error_destination_network;
            case "forwarding_destination_is_wallet_owned":
                return R.string.forwarding_error_self_destination;
            case "forwarding_invalid_fixed_amount":
                return R.string.forwarding_error_invalid_fixed_amount;
            case "forwarding_fee_unavailable":
                return R.string.forwarding_error_fee_unavailable;
            case "forwarding_output_unavailable":
                return R.string.forwarding_error_output_unavailable;
            case "forwarding_fee_exceeds_amount":
                return R.string.forwarding_error_fee_exceeds_amount;
            case "forwarding_ledger_persist_failed":
            case "forwarding_recovery_conflict":
            case "forwarding_saved_transaction_invalid":
            case "forwarding_saved_transaction_not_committed":
                return R.string.forwarding_status_failed;
            case "invalid_payment_request":
            case "invalid_payment_request_length":
                return R.string.request_uri_invalid;
            case "request_rejected":
            case "request_bluetooth_send_failed":
                return R.string.request_bluetooth_send_failed;
            default:
                return 0;
        }
    }

}
