package com.studiosubtitle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Device CPU IDs and device-wide counters. The number available to the app is a separate runtime value. */
final class StudioCpuTopology {
    private StudioCpuTopology() {}
    static final long PERIOD_MS = 3000L;
    private static final int MAX_ID = 4095, MAX_SHOWN = 64;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern DECIMAL = Pattern.compile("[0-9]+");

    static long waitMs(long start, long now) {
        return Math.max(0, PERIOD_MS - Math.max(0, now - start));
    }

    interface ClockSource { Long readKHz(int id); }

    static final class Core {
        final int id;
        final Integer busy;
        final boolean offline, needsBaseline;
        final Long policyKHz;

        Core(int id, boolean offline, Integer busy, boolean needsBaseline, Long policyKHz) {
            this.id = id;
            this.offline = offline;
            this.busy = busy;
            this.needsBaseline = needsBaseline;
            this.policyKHz = policyKHz;
        }
        String loadText() {
            if (offline) return "Offline";
            if (busy != null) return busy + "% busy";
            return needsBaseline ? "Sampling…" : "Load unavailable";
        }
        String clockText() {
            if (policyKHz == null || policyKHz <= 0) return null;
            return policyKHz < 1000 ? policyKHz + " kHz policy clock"
                    : Math.round(policyKHz / 1000.0) + " MHz policy clock";
        }
    }

    static final class Snapshot {
        final int totalIds;
        final List<Core> cores;
        private final Map<Integer, long[]> baseline;
        Snapshot(int totalIds, List<Core> cores, Map<Integer, long[]> baseline) {
            this.totalIds = totalIds;
            this.cores = Collections.unmodifiableList(cores);
            this.baseline = baseline;
        }
    }

    // Linux cpulist syntax used by present/online, e.g. "0-3,6,8-10". Never manufacture 0..appCount.
    static Set<Integer> parseList(String raw) {
        if (raw == null || raw.length() > 8192 || raw.trim().isEmpty()) return null;
        TreeSet<Integer> ids = new TreeSet<>();
        for (String field : raw.trim().split(",", -1)) {
            String[] ends = field.split("-", -1);
            if (ends.length > 2) return null;
            int lo = parseId(ends[0]), hi = parseId(ends[ends.length - 1]);
            if (lo < 0 || hi < lo) return null;
            for (int n = lo; n <= hi; n++) ids.add(n);
        }
        return ids;
    }

    private static int parseId(String value) {
        if (value.length() > 4 || !DECIMAL.matcher(value).matches()) return -1;
        int n = Integer.parseInt(value);
        return n <= MAX_ID ? n : -1;
    }

    private static Map<Integer, long[]> parseCounters(List<String> lines) {
        Map<Integer, long[]> result = new HashMap<>();
        Set<Integer> repeated = new HashSet<>();
        for (String line : lines) {
            if (line.length() > 2048 || !line.startsWith("cpu")) continue;
            String[] fields = WHITESPACE.split(line.trim());
            if (fields.length < 5) continue;
            int id = parseId(fields[0].substring(3));
            if (id < 0 || repeated.contains(id)) continue;
            if (result.containsKey(id)) { result.remove(id); repeated.add(id); continue; }
            // guest and guest_nice duplicate time already in user and nice. Never add them.
            int count = Math.min(8, fields.length - 1);
            long[] ticks = new long[count];
            boolean valid = true;
            for (int i = 0; i < count; i++) {
                try { ticks[i] = Long.parseLong(fields[i + 1]); }
                catch (NumberFormatException e) { valid = false; break; }
                if (ticks[i] < 0) { valid = false; break; }
            }
            if (valid) result.put(id, ticks);
        }
        return result;
    }

    private static Integer busyPercent(long[] prev, long[] now) {
        if (prev == null || now == null || prev.length != now.length) return null;
        long total = 0, busy = 0;
        for (int i = 0; i < now.length; i++) {
            if (now[i] < prev[i]) return null; // reset, hotplug or iowait adjustment
            long delta = now[i] - prev[i];
            if (total > Long.MAX_VALUE - delta) return null;
            total += delta;
            if (i != 3 && i != 4) busy += delta; // neither idle nor iowait is busy
        }
        return total == 0 ? null : (int)Math.round(100.0 * busy / total);
    }

    static Snapshot read(String presentText, String onlineText, List<String> procRows, Snapshot prior, ClockSource clocks) {
        Set<Integer> present = parseList(presentText);
        Set<Integer> online = parseList(onlineText);
        Map<Integer,long[]> current = parseCounters(procRows);
        Set<Integer> ids = present;
        if (ids == null) {
            ids = new TreeSet<>(current.keySet());
            if (online != null) ids.addAll(online);
        }
        List<Core> rows = new ArrayList<>();
        Map<Integer,long[]> keep = new HashMap<>();
        for (int id : ids) {
            if (rows.size() == MAX_SHOWN) break;
            boolean offline = online != null && !online.contains(id);
            long[] ticks = offline ? null : current.get(id);
            long[] before = prior == null ? null : prior.baseline.get(id);
            if (ticks != null) keep.put(id, ticks);
            Long clock = offline ? null : clocks.readKHz(id);
            rows.add(new Core(id, offline, busyPercent(before, ticks), ticks != null && before == null,
                    clock != null && clock > 0 ? clock : null));
        }
        return new Snapshot(ids.size(),rows,keep);
    }
}
