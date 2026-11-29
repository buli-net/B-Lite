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
        final Object[] args;
        ResourceArgument(int id, Object[] args) {
            this.id = id;
            this.args = args == null ? new Object[0] : args.clone();
        }
    }

    public static Object resource(int id, Object... args) {
        return new ResourceArgument(id, args);
    }

    private static Object resolveArgument(Context context, Object argument) {
        if (!(argument instanceof ResourceArgument)) return argument;
        ResourceArgument resource = (ResourceArgument) argument;
        Object[] nested = resource.args.clone();
        for (int i = 0; i < nested.length; i++) nested[i] = resolveArgument(context, nested[i]);
        try {
            return nested.length == 0
                    ? context.getString(resource.id)
                    : context.getString(resource.id, nested);
        } catch (RuntimeException ignored) {
            return context.getString(resource.id);
        }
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
                for (int i = 0; i < args.length; i++) args[i] = resolveArgument(context, args[i]);
                try {
                    return context.getString(message.resourceId(), args);
                }
                catch (RuntimeException ignored) {
                    return context.getString(message.resourceId());
                }
            }
            if (current instanceof org.json.JSONException) {
                return context.getString(R.string.backup_app_data_invalid);
            }
            if (current instanceof java.net.UnknownHostException) {
                return context.getString(R.string.error_network_dns);
            }
            if (current instanceof java.net.SocketTimeoutException) {
                return context.getString(R.string.error_network_timeout);
            }
            if (current instanceof java.net.ConnectException) {
                return context.getString(R.string.error_network_connection);
            }
            if (current instanceof SecurityException) {
                return context.getString(R.string.error_permission_denied);
            }
            if (current instanceof java.lang.IllegalArgumentException) {
                return context.getString(R.string.error_invalid_input);
            }
            if (current instanceof java.lang.IllegalStateException) {
                return context.getString(R.string.error_operation_unavailable);
            }
            if (current instanceof java.io.IOException) {
                return context.getString(R.string.error_io);
            }
        }
        // Low-level exception messages are implementation/platform text and are not UI strings.
        // Never expose them directly: use a localized, non-sensitive fallback instead.
        return context.getString(R.string.error_unknown);
    }

}
