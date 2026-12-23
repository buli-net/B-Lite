package wallet.device;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads system-wide CPU utilization without substituting app-process CPU time or clock speed.
 *
 * <p>Preferred source: Linux /proc/stat counters. When Android denies that read, the reader tries
 * the kernel CPUIdle residency counters exposed by sysfs. CPUFreq time-in-state is used when it is
 * available and consistent; CPUIdle time alone remains a valid fallback because it directly
 * reports the time each online CPU spent idle. Missing or inconsistent idle counters produce an
 * unavailable sample.</p>
 */
final class CpuUsageReader {
    private static final String CPU_BASE = "/sys/devices/system/cpu";
    private static final Pattern CPU_DIRECTORY = Pattern.compile("cpu(\\d+)");
    private static final Pattern STATE_DIRECTORY = Pattern.compile("state\\d+");
    private static final float USER_HZ_MILLIS = 10f; // Linux USER_HZ=100 on supported Android kernels.
    private static final double SYSFS_TIME_TOLERANCE = 0.50d;

    private ProcSnapshot previousProcSnapshot;
    private SysfsSnapshot previousSysfsSnapshot;

    Snapshot read(long elapsedRealtimeMillis) {
        ProcSnapshot procSnapshot = readProcSnapshot();
        if (procSnapshot != null) {
            previousSysfsSnapshot = null;
            Snapshot result = calculateProcUsage(previousProcSnapshot, procSnapshot);
            previousProcSnapshot = procSnapshot;
            return result;
        }

        previousProcSnapshot = null;
        SysfsSnapshot sysfsSnapshot = readSysfsSnapshot(elapsedRealtimeMillis);
        if (sysfsSnapshot == null) {
            previousSysfsSnapshot = null;
            return Snapshot.unavailable();
        }

        Snapshot result = calculateSysfsUsage(previousSysfsSnapshot, sysfsSnapshot);
        previousSysfsSnapshot = sysfsSnapshot;
        return result;
    }

    void reset() {
        previousProcSnapshot = null;
        previousSysfsSnapshot = null;
    }

    private Snapshot calculateProcUsage(ProcSnapshot previous, ProcSnapshot current) {
        if (previous == null || current.total.total <= previous.total.total) {
            return Snapshot.unavailable();
        }
        float totalUsage = calculateDeltaPercent(previous.total, current.total);
        if (!Float.isFinite(totalUsage)) return Snapshot.unavailable();

        Map<Integer, Float> coreUsage = new LinkedHashMap<>();
        for (Map.Entry<Integer, CpuCounters> entry : current.cores.entrySet()) {
            CpuCounters old = previous.cores.get(entry.getKey());
            float value = old == null ? Float.NaN : calculateDeltaPercent(old, entry.getValue());
            coreUsage.put(entry.getKey(), value);
        }
        return new Snapshot(totalUsage, coreUsage);
    }

    private float calculateDeltaPercent(CpuCounters previous, CpuCounters current) {
        long totalDelta = current.total - previous.total;
        long idleDelta = current.idle - previous.idle;
        if (totalDelta <= 0L || idleDelta < 0L) return Float.NaN;
        long boundedIdleDelta = Math.min(totalDelta, idleDelta);
        return clampPercent(100f * (totalDelta - boundedIdleDelta) / (float) totalDelta);
    }

    private ProcSnapshot readProcSnapshot() {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
            String line;
            CpuCounters aggregate = null;
            Map<Integer, CpuCounters> cores = new LinkedHashMap<>();
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String[] fields = trimmed.split("\\s+");
                if (fields.length < 5 || !fields[0].startsWith("cpu")) continue;
                CpuCounters counters = parseProcCounters(fields);
                if (counters == null) continue;
                if ("cpu".equals(fields[0])) {
                    aggregate = counters;
                } else {
                    String suffix = fields[0].substring(3);
                    try {
                        int core = Integer.parseInt(suffix);
                        cores.put(core, counters);
                    } catch (NumberFormatException ignored) {
                        // Ignore labels such as malformed cpu entries.
                    }
                }
            }
            if (aggregate == null || aggregate.total <= 0L) return null;
            return new ProcSnapshot(aggregate, cores);
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private CpuCounters parseProcCounters(String[] fields) {
        try {
            long total = 0L;
            // guest and guest_nice are already included in user and nice; do not add them again.
            for (int i = 1; i < fields.length && i <= 8; i++) {
                long value = Long.parseLong(fields[i]);
                if (value < 0L) return null;
                total = Math.addExact(total, value);
            }
            long idle = Long.parseLong(fields[4]);
            if (fields.length > 5) idle = Math.addExact(idle, Long.parseLong(fields[5]));
            if (idle < 0L) return null;
            return new CpuCounters(total, idle);
        } catch (NumberFormatException | ArithmeticException ignored) {
            return null;
        }
    }

    private SysfsSnapshot readSysfsSnapshot(long elapsedRealtimeMillis) {
        List<Integer> cpuIds = readPresentCpuIds();
        if (cpuIds.isEmpty()) return null;

        Map<Integer, SysfsCpuCounters> counters = new LinkedHashMap<>();
        for (int cpuId : cpuIds) {
            Boolean online = readCpuOnline(cpuId);
            if (online == null) return null;
            if (!online) continue;

            Long totalTimeInState = readTimeInStateTicks(cpuId);
            Long idleTimeMicros = readCpuIdleTimeMicros(cpuId);
            if (idleTimeMicros == null) return null;
            counters.put(cpuId, new SysfsCpuCounters(
                    totalTimeInState == null ? -1L : totalTimeInState, idleTimeMicros));
        }
        if (counters.isEmpty()) return null;
        return new SysfsSnapshot(elapsedRealtimeMillis, counters);
    }

    /** Reads the kernel's present CPU list, e.g. "0-3,6-7". */
    private List<Integer> readPresentCpuIds() {
        String present = readFirstLine(new File(CPU_BASE, "present"));
        if (present != null) {
            TreeSet<Integer> result = new TreeSet<>();
            for (String part : present.split(",")) {
                String[] bounds = part.trim().split("-");
                try {
                    int first = Integer.parseInt(bounds[0]);
                    int last = bounds.length > 1 ? Integer.parseInt(bounds[1]) : first;
                    if (first < 0 || last < first || last - first > 255) return Collections.emptyList();
                    for (int cpu = first; cpu <= last; cpu++) result.add(cpu);
                } catch (NumberFormatException ignored) {
                    return Collections.emptyList();
                }
            }
            return new ArrayList<>(result);
        }

        File root = new File(CPU_BASE);
        File[] entries = root.listFiles();
        TreeSet<Integer> result = new TreeSet<>();
        if (entries != null) {
            for (File entry : entries) {
                Matcher matcher = CPU_DIRECTORY.matcher(entry.getName());
                if (!entry.isDirectory() || !matcher.matches()) continue;
                try {
                    result.add(Integer.parseInt(matcher.group(1)));
                } catch (NumberFormatException ignored) {
                    // Ignore malformed directory names.
                }
            }
        }
        if (result.isEmpty()) {
            int count = Math.max(1, Runtime.getRuntime().availableProcessors());
            for (int cpu = 0; cpu < count; cpu++) result.add(cpu);
        }
        return new ArrayList<>(result);
    }

    /** Returns null when an existing online attribute cannot be read or parsed. */
    private Boolean readCpuOnline(int cpuId) {
        File onlineFile = new File(CPU_BASE + "/cpu" + cpuId + "/online");
        if (!onlineFile.exists()) return true; // CPU0 and some kernels omit this attribute.
        String value = readFirstLine(onlineFile);
        if ("1".equals(value)) return true;
        if ("0".equals(value)) return false;
        return null;
    }

    /** cpufreq stats time_in_state is expressed in 10 ms units by the Linux cpufreq stats ABI. */
    private Long readTimeInStateTicks(int cpuId) {
        File cpuStats = new File(CPU_BASE + "/cpu" + cpuId + "/cpufreq/stats/time_in_state");
        Long direct = readTimeInStateFile(cpuStats);
        if (direct != null) return direct;

        // Newer kernels may expose stats only below policyN instead of cpuN/cpufreq.
        File policyRoot = new File(CPU_BASE + "/cpufreq");
        File[] policies = policyRoot.listFiles();
        if (policies == null) return null;
        for (File policy : policies) {
            if (!policy.isDirectory() || !policy.getName().startsWith("policy")) continue;
            String related = readFirstLine(new File(policy, "related_cpus"));
            if (related == null || related.isEmpty()) {
                related = readFirstLine(new File(policy, "affected_cpus"));
            }
            if (cpuListContains(related, cpuId)) {
                Long policyStats = readTimeInStateFile(new File(policy, "stats/time_in_state"));
                if (policyStats != null) return policyStats;
            }
        }
        return null;
    }

    private Long readTimeInStateFile(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            long total = 0L;
            int rows = 0;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String[] fields = trimmed.split("\\s+");
                if (fields.length < 2) return null;
                long frequency = Long.parseLong(fields[0]);
                long time = Long.parseLong(fields[1]);
                if (frequency <= 0L || time < 0L) return null;
                total = Math.addExact(total, time);
                rows++;
            }
            return rows > 0 && total > 0L ? total : null;
        } catch (IOException | NumberFormatException | ArithmeticException | SecurityException ignored) {
            return null;
        }
    }

    private boolean cpuListContains(String value, int cpuId) {
        if (value == null || value.trim().isEmpty()) return false;
        for (String item : value.trim().split("[,\\s]+")) {
            String[] bounds = item.split("-");
            try {
                int first = Integer.parseInt(bounds[0]);
                int last = bounds.length > 1 ? Integer.parseInt(bounds[1]) : first;
                if (cpuId >= first && cpuId <= last) return true;
            } catch (NumberFormatException ignored) {
                // Ignore malformed ranges; an unverified policy must not be treated as a match.
            }
        }
        return false;
    }

    /** CPUIdle state time counters are exposed in microseconds. */
    private Long readCpuIdleTimeMicros(int cpuId) {
        File idleDirectory = new File(CPU_BASE + "/cpu" + cpuId + "/cpuidle");
        File[] states = idleDirectory.listFiles();
        if (states == null) return null;

        long total = 0L;
        int readableStates = 0;
        for (File state : states) {
            if (!state.isDirectory() || !STATE_DIRECTORY.matcher(state.getName()).matches()) continue;
            File timeFile = new File(state, "time");
            if (!timeFile.exists()) continue;
            String value = readFirstLine(timeFile);
            if (value == null) return null;
            try {
                long time = Long.parseLong(value);
                if (time < 0L) return null;
                total = Math.addExact(total, time);
                readableStates++;
            } catch (NumberFormatException | ArithmeticException ignored) {
                return null;
            }
        }
        return readableStates > 0 ? total : null;
    }

    private Snapshot calculateSysfsUsage(SysfsSnapshot previous, SysfsSnapshot current) {
        if (previous == null || current.elapsedRealtimeMillis <= previous.elapsedRealtimeMillis) {
            return Snapshot.unavailable();
        }
        if (!previous.cores.keySet().equals(current.cores.keySet())) {
            return Snapshot.unavailable();
        }

        long elapsedMillis = current.elapsedRealtimeMillis - previous.elapsedRealtimeMillis;
        if (elapsedMillis < 500L || elapsedMillis > 30_000L) return Snapshot.unavailable();
        double wallTicks = elapsedMillis / USER_HZ_MILLIS;
        if (wallTicks <= 0d) return Snapshot.unavailable();

        Map<Integer, Float> coreUsage = new LinkedHashMap<>();
        double usageSum = 0d;
        int validCores = 0;
        for (Map.Entry<Integer, SysfsCpuCounters> entry : current.cores.entrySet()) {
            SysfsCpuCounters old = previous.cores.get(entry.getKey());
            SysfsCpuCounters now = entry.getValue();
            if (old == null || now.idleTimeMicros < old.idleTimeMicros) {
                return Snapshot.unavailable();
            }

            long idleDeltaMicros = now.idleTimeMicros - old.idleTimeMicros;
            double idleDeltaMillis = idleDeltaMicros / 1_000d;
            if (idleDeltaMillis > elapsedMillis * (1d + SYSFS_TIME_TOLERANCE)) {
                return Snapshot.unavailable();
            }

            // CPUIdle reports cumulative idle residency in microseconds. Wall time minus idle
            // residency is the CPU's active time for this interval.
            float usage = clampPercent((float) (100d * (elapsedMillis - idleDeltaMillis)
                    / elapsedMillis));

            // When CPUFreq time_in_state is also exported, prefer the paired calculation after
            // checking that its 10 ms counters agree with the elapsed interval and CPUIdle data.
            if (old.timeInStateTicks >= 0L && now.timeInStateTicks > old.timeInStateTicks) {
                long totalDeltaTicks = now.timeInStateTicks - old.timeInStateTicks;
                double idleDeltaTicks = idleDeltaMicros / 10_000d;
                boolean timeInStateConsistent = totalDeltaTicks >= wallTicks * (1d - SYSFS_TIME_TOLERANCE)
                        && totalDeltaTicks <= wallTicks * (1d + SYSFS_TIME_TOLERANCE)
                        && idleDeltaTicks <= totalDeltaTicks * 1.10d;
                if (timeInStateConsistent) {
                    usage = clampPercent((float) (100d * Math.max(0d, totalDeltaTicks - idleDeltaTicks)
                            / wallTicks));
                }
            }

            if (!Float.isFinite(usage)) return Snapshot.unavailable();
            coreUsage.put(entry.getKey(), usage);
            usageSum += usage;
            validCores++;
        }
        if (validCores == 0) return Snapshot.unavailable();
        return new Snapshot((float) (usageSum / validCores), coreUsage);
    }

    private String readFirstLine(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String value = reader.readLine();
            return value == null ? null : value.trim();
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private float clampPercent(float value) {
        if (!Float.isFinite(value)) return Float.NaN;
        return Math.max(0f, Math.min(100f, value));
    }

    static final class Snapshot {
        final float totalUsagePercent;
        final Map<Integer, Float> coreUsagePercent;

        Snapshot(float totalUsagePercent, Map<Integer, Float> coreUsagePercent) {
            this.totalUsagePercent = totalUsagePercent;
            this.coreUsagePercent = Collections.unmodifiableMap(new LinkedHashMap<>(coreUsagePercent));
        }

        static Snapshot unavailable() {
            return new Snapshot(Float.NaN, Collections.emptyMap());
        }
    }

    private static final class CpuCounters {
        final long total;
        final long idle;

        CpuCounters(long total, long idle) {
            this.total = total;
            this.idle = idle;
        }
    }

    private static final class ProcSnapshot {
        final CpuCounters total;
        final Map<Integer, CpuCounters> cores;

        ProcSnapshot(CpuCounters total, Map<Integer, CpuCounters> cores) {
            this.total = total;
            this.cores = cores;
        }
    }

    private static final class SysfsCpuCounters {
        final long timeInStateTicks;
        final long idleTimeMicros;

        SysfsCpuCounters(long timeInStateTicks, long idleTimeMicros) {
            this.timeInStateTicks = timeInStateTicks;
            this.idleTimeMicros = idleTimeMicros;
        }
    }

    private static final class SysfsSnapshot {
        final long elapsedRealtimeMillis;
        final Map<Integer, SysfsCpuCounters> cores;

        SysfsSnapshot(long elapsedRealtimeMillis, Map<Integer, SysfsCpuCounters> cores) {
            this.elapsedRealtimeMillis = elapsedRealtimeMillis;
            this.cores = cores;
        }
    }
}
