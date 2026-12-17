package wallet.sync;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Persists a small, bounded diagnostic history for the Bitcoin sync service. */
public final class SyncServiceStateStore {

    public static final String REASON_NONE = "none";
    public static final String REASON_TIMEOUT = "timeout";
    public static final String REASON_SERVICE_STOPPED = "service_stopped";
    public static final String REASON_START_FAILED = "start_failed";

    public static final String EVENT_START_REQUESTED = "start_requested";
    public static final String EVENT_USER_RESTART = "user_restart";
    public static final String EVENT_SERVICE_STARTED = "service_started";
    public static final String EVENT_SERVICE_STOPPED = "service_stopped";
    public static final String EVENT_TIMEOUT = "timeout";
    public static final String EVENT_START_FAILED = "start_failed";
    public static final String EVENT_ENGINE_ERROR = "engine_error";
    public static final String EVENT_NETWORK_LOST = "network_lost";
    public static final String EVENT_NETWORK_AVAILABLE = "network_available";
    public static final String EVENT_SYNC_COMPLETED = "sync_completed";

    private static final String PREFS = "bitcoin_sync_service_state";
    private static final String KEY_PHASE = "phase";
    private static final String KEY_LAST_STOP_REASON = "last_stop_reason";
    private static final String KEY_LAST_STOP_AT = "last_stop_at";
    private static final String KEY_EVENTS = "events";
    private static final String KEY_SNAPSHOT_PERCENT = "snapshot_percent";
    private static final String KEY_SNAPSHOT_CURRENT = "snapshot_current";
    private static final String KEY_SNAPSHOT_TARGET = "snapshot_target";
    private static final String KEY_SNAPSHOT_BEST = "snapshot_best";
    private static final String KEY_SNAPSHOT_PEERS = "snapshot_peers";
    private static final String KEY_SNAPSHOT_PENDING = "snapshot_pending";
    private static final String KEY_SNAPSHOT_SYNCING = "snapshot_syncing";
    private static final String KEY_SNAPSHOT_INTERNET = "snapshot_internet";
    private static final String KEY_SNAPSHOT_BLOCK_RATE = "snapshot_block_rate";
    private static final String KEY_SNAPSHOT_DOWNLOAD_RATE = "snapshot_download_rate";
    private static final String KEY_SNAPSHOT_UPLOAD_RATE = "snapshot_upload_rate";
    private static final String KEY_SNAPSHOT_PING = "snapshot_ping";
    private static final String KEY_SNAPSHOT_BLOCK_TIME = "snapshot_block_time";
    private static final String KEY_SNAPSHOT_ELAPSED = "snapshot_elapsed";
    private static final String KEY_SNAPSHOT_UPDATED = "snapshot_updated";
    private static final int MAX_EVENTS = 20;
    private static final Object LOCK = new Object();

    private SyncServiceStateStore() { }

    /** Last known live metrics, retained so a pause notification survives service teardown. */
    public static final class SyncSnapshot {
        public final int percent;
        public final int currentBlock;
        public final int targetBlock;
        public final int bestChainHeight;
        public final int connectedPeers;
        public final int pendingPeers;
        public final boolean syncing;
        public final boolean internetAvailable;
        public final float blocksPerSecond;
        public final float downloadKiBPerSecond;
        public final float uploadKiBPerSecond;
        public final long averagePeerPingMillis;
        public final long bestBlockTimeSeconds;
        public final long elapsedSeconds;
        public final long updatedAtMillis;

        SyncSnapshot(int percent, int currentBlock, int targetBlock, int bestChainHeight,
                     int connectedPeers, int pendingPeers, boolean syncing,
                     boolean internetAvailable, float blocksPerSecond,
                     float downloadKiBPerSecond, float uploadKiBPerSecond,
                     long averagePeerPingMillis, long bestBlockTimeSeconds,
                     long elapsedSeconds, long updatedAtMillis) {
            this.percent = percent;
            this.currentBlock = currentBlock;
            this.targetBlock = targetBlock;
            this.bestChainHeight = bestChainHeight;
            this.connectedPeers = connectedPeers;
            this.pendingPeers = pendingPeers;
            this.syncing = syncing;
            this.internetAvailable = internetAvailable;
            this.blocksPerSecond = blocksPerSecond;
            this.downloadKiBPerSecond = downloadKiBPerSecond;
            this.uploadKiBPerSecond = uploadKiBPerSecond;
            this.averagePeerPingMillis = averagePeerPingMillis;
            this.bestBlockTimeSeconds = bestBlockTimeSeconds;
            this.elapsedSeconds = elapsedSeconds;
            this.updatedAtMillis = updatedAtMillis;
        }
    }

    public static void saveSyncSnapshot(Context context, int percent, int currentBlock,
            int targetBlock, int bestChainHeight, int connectedPeers, int pendingPeers,
            boolean syncing, boolean internetAvailable, float blocksPerSecond,
            float downloadKiBPerSecond, float uploadKiBPerSecond,
            long averagePeerPingMillis, long bestBlockTimeSeconds, long elapsedSeconds,
            long updatedAtMillis) {
        if (context == null) return;
        SharedPreferences prefs = preferences(context);
        prefs.edit()
                .putInt(KEY_SNAPSHOT_PERCENT, Math.max(0, Math.min(100, percent)))
                .putInt(KEY_SNAPSHOT_CURRENT, Math.max(0, currentBlock))
                .putInt(KEY_SNAPSHOT_TARGET, Math.max(0, targetBlock))
                .putInt(KEY_SNAPSHOT_BEST, Math.max(0, bestChainHeight))
                .putInt(KEY_SNAPSHOT_PEERS, Math.max(0, connectedPeers))
                .putInt(KEY_SNAPSHOT_PENDING, Math.max(0, pendingPeers))
                .putBoolean(KEY_SNAPSHOT_SYNCING, syncing)
                .putBoolean(KEY_SNAPSHOT_INTERNET, internetAvailable)
                .putFloat(KEY_SNAPSHOT_BLOCK_RATE, blocksPerSecond)
                .putFloat(KEY_SNAPSHOT_DOWNLOAD_RATE, downloadKiBPerSecond)
                .putFloat(KEY_SNAPSHOT_UPLOAD_RATE, uploadKiBPerSecond)
                .putLong(KEY_SNAPSHOT_PING, averagePeerPingMillis)
                .putLong(KEY_SNAPSHOT_BLOCK_TIME, bestBlockTimeSeconds)
                .putLong(KEY_SNAPSHOT_ELAPSED, Math.max(0L, elapsedSeconds))
                .putLong(KEY_SNAPSHOT_UPDATED, Math.max(0L, updatedAtMillis))
                .apply();
    }

    public static SyncSnapshot getSyncSnapshot(Context context) {
        if (context == null) return null;
        SharedPreferences prefs = preferences(context);
        long updatedAt = prefs.getLong(KEY_SNAPSHOT_UPDATED, 0L);
        if (updatedAt <= 0L) return null;
        return new SyncSnapshot(
                prefs.getInt(KEY_SNAPSHOT_PERCENT, 0),
                prefs.getInt(KEY_SNAPSHOT_CURRENT, 0),
                prefs.getInt(KEY_SNAPSHOT_TARGET, 0),
                prefs.getInt(KEY_SNAPSHOT_BEST, 0),
                prefs.getInt(KEY_SNAPSHOT_PEERS, 0),
                prefs.getInt(KEY_SNAPSHOT_PENDING, 0),
                prefs.getBoolean(KEY_SNAPSHOT_SYNCING, true),
                prefs.getBoolean(KEY_SNAPSHOT_INTERNET, false),
                prefs.getFloat(KEY_SNAPSHOT_BLOCK_RATE, Float.NaN),
                prefs.getFloat(KEY_SNAPSHOT_DOWNLOAD_RATE, Float.NaN),
                prefs.getFloat(KEY_SNAPSHOT_UPLOAD_RATE, Float.NaN),
                prefs.getLong(KEY_SNAPSHOT_PING, -1L),
                prefs.getLong(KEY_SNAPSHOT_BLOCK_TIME, 0L),
                prefs.getLong(KEY_SNAPSHOT_ELAPSED, 0L),
                updatedAt);
    }

    public static final class Event {
        public final String code;
        public final long timestampMillis;

        Event(String code, long timestampMillis) {
            this.code = code;
            this.timestampMillis = timestampMillis;
        }
    }

    public static void markStartRequested(Context context, boolean userInitiated) {
        if (context == null) return;
        synchronized (LOCK) {
            SharedPreferences prefs = preferences(context);
            SharedPreferences.Editor editor = prefs.edit().putString(KEY_PHASE, "starting");
            appendEventLocked(prefs, editor,
                    userInitiated ? EVENT_USER_RESTART : EVENT_START_REQUESTED,
                    System.currentTimeMillis());
            editor.apply();
        }
    }

    public static void markServiceStarted(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            SharedPreferences prefs = preferences(context);
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(KEY_PHASE, "running")
                    .putString(KEY_LAST_STOP_REASON, REASON_NONE)
                    .putLong(KEY_LAST_STOP_AT, 0L);
            if (!"running".equals(prefs.getString(KEY_PHASE, ""))) {
                appendEventLocked(prefs, editor, EVENT_SERVICE_STARTED,
                        System.currentTimeMillis());
            }
            editor.apply();
        }
    }

    public static void markStartFailed(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            SharedPreferences prefs = preferences(context);
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(KEY_PHASE, "failed")
                    .putString(KEY_LAST_STOP_REASON, REASON_START_FAILED)
                    .putLong(KEY_LAST_STOP_AT, now);
            appendEventLocked(prefs, editor, EVENT_START_FAILED, now);
            editor.apply();
        }
    }

    @SuppressLint("ApplySharedPref")
    public static void markTimedOut(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            SharedPreferences prefs = preferences(context);
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(KEY_PHASE, "stopping")
                    .putString(KEY_LAST_STOP_REASON, REASON_TIMEOUT)
                    .putLong(KEY_LAST_STOP_AT, now);
            appendEventLocked(prefs, editor, EVENT_TIMEOUT, now);
            // A synchronous write is intentional here: Android may terminate the process
            // shortly after the timeout callback, so persist the reason before stopSelf().
            editor.commit();
        }
    }

    public static void markServiceStopped(Context context) {
        if (context == null) return;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            SharedPreferences prefs = preferences(context);
            String reason = prefs.getString(KEY_LAST_STOP_REASON, REASON_NONE);
            SharedPreferences.Editor editor = prefs.edit().putString(KEY_PHASE, "stopped");
            if (!REASON_TIMEOUT.equals(reason)) {
                editor.putString(KEY_LAST_STOP_REASON, REASON_SERVICE_STOPPED)
                        .putLong(KEY_LAST_STOP_AT, now);
            }
            appendEventLocked(prefs, editor, EVENT_SERVICE_STOPPED, now);
            editor.apply();
        }
    }

    public static void recordNetworkLost(Context context) {
        recordEvent(context, EVENT_NETWORK_LOST);
    }

    public static void recordNetworkAvailable(Context context) {
        recordEvent(context, EVENT_NETWORK_AVAILABLE);
    }

    public static void recordSyncCompleted(Context context) {
        recordEvent(context, EVENT_SYNC_COMPLETED);
    }

    public static void recordEngineError(Context context) {
        recordEvent(context, EVENT_ENGINE_ERROR);
    }

    private static void recordEvent(Context context, String code) {
        if (context == null) return;
        synchronized (LOCK) {
            SharedPreferences prefs = preferences(context);
            JSONArray oldEvents = readEvents(prefs);
            if (oldEvents.length() > 0) {
                JSONObject last = oldEvents.optJSONObject(oldEvents.length() - 1);
                if (last != null && code.equals(last.optString("code"))
                        && System.currentTimeMillis() - last.optLong("time") < 60_000L) {
                    return;
                }
            }
            SharedPreferences.Editor editor = prefs.edit();
            appendEventLocked(prefs, editor, code, System.currentTimeMillis());
            editor.apply();
        }
    }

    private static void appendEventLocked(
            SharedPreferences prefs, SharedPreferences.Editor editor,
            String code, long timestampMillis) {
        JSONArray oldEvents = readEvents(prefs);
        // State notifications can repeat while nothing changes. Lifecycle events such as
        // service starts/stops must remain separate because each can describe a real restart.
        if (isRepeatableStateEvent(code) && oldEvents.length() > 0) {
            JSONObject last = oldEvents.optJSONObject(oldEvents.length() - 1);
            if (last != null && code.equals(last.optString("code"))) return;
        }
        JSONArray updated = new JSONArray();
        int first = Math.max(0, oldEvents.length() - (MAX_EVENTS - 1));
        for (int i = first; i < oldEvents.length(); i++) {
            JSONObject old = oldEvents.optJSONObject(i);
            if (old != null) updated.put(old);
        }
        JSONObject event = new JSONObject();
        try {
            event.put("code", code);
            event.put("time", timestampMillis);
            updated.put(event);
        } catch (Exception ignored) {
            // Diagnostic history must never interrupt wallet synchronization.
        }
        editor.putString(KEY_EVENTS, updated.toString());
    }

    private static boolean isRepeatableStateEvent(String code) {
        return EVENT_SYNC_COMPLETED.equals(code)
                || EVENT_NETWORK_LOST.equals(code)
                || EVENT_NETWORK_AVAILABLE.equals(code)
                || EVENT_ENGINE_ERROR.equals(code);
    }

    private static JSONArray readEvents(SharedPreferences prefs) {
        String raw = prefs.getString(KEY_EVENTS, "[]");
        try {
            return new JSONArray(raw);
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
    }

    public static String getLastStopReason(Context context) {
        return context == null ? REASON_NONE
                : preferences(context).getString(KEY_LAST_STOP_REASON, REASON_NONE);
    }

    public static String getPhase(Context context) {
        return context == null ? "unknown"
                : preferences(context).getString(KEY_PHASE, "unknown");
    }

    public static long getLastStopAt(Context context) {
        return context == null ? 0L
                : preferences(context).getLong(KEY_LAST_STOP_AT, 0L);
    }

    public static List<Event> getRecentEvents(Context context, int maximum) {
        if (context == null || maximum <= 0) return Collections.emptyList();
        JSONArray events = readEvents(preferences(context));
        ArrayList<Event> result = new ArrayList<>();
        String previousCode = null;
        for (int i = events.length() - 1; i >= 0 && result.size() < maximum; i--) {
            JSONObject item = events.optJSONObject(i);
            if (item == null) continue;
            String code = item.optString("code", "");
            long time = item.optLong("time", 0L);
            if (code.isEmpty() || time <= 0L
                    || (isRepeatableStateEvent(code) && code.equals(previousCode))) continue;
            result.add(new Event(code, time));
            previousCode = isRepeatableStateEvent(code) ? code : null;
        }
        return result;
    }
}
