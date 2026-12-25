package com.studiosubtitle;

import java.util.*;
import static java.util.Arrays.asList;

/** Same deterministic fixtures run on the host JVM and inside Gradle's test suite. */
public final class StudioCpuTopologyFixture {
    static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected,actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
    static List<Integer> ids(StudioCpuTopology.Snapshot s) {
        List<Integer> result = new ArrayList<>();
        for (StudioCpuTopology.Core c : s.cores) result.add(c.id);
        return result;
    }
    public static void sparseAndRestricted() {
        StudioCpuTopology.Snapshot s = StudioCpuTopology.read("0,2-3,7", "0,3,7", Collections.emptyList(), null,
                id -> id==0 ? 2_450_000L : null);
        eq(asList(0,2,3,7), ids(s)); eq(4,s.totalIds);
        eq("Load unavailable",s.cores.get(0).loadText()); eq("2450 MHz policy clock",s.cores.get(0).clockText());
        eq("Offline",s.cores.get(1).loadText()); eq(null,s.cores.get(1).clockText());
        eq(null,s.cores.get(3).busy); eq(null,s.cores.get(3).clockText());
        StudioCpuTopology.Snapshot noIds = StudioCpuTopology.read(null,null,Collections.emptyList(),s, id -> 999L);
        eq(0,noIds.totalIds); eq(Collections.emptyList(),ids(noIds));
        eq(null,StudioCpuTopology.parseList("0-4,invalid")); eq(null,StudioCpuTopology.parseList("0-999999"));
        eq(null,StudioCpuTopology.parseList("4-0")); eq(null,StudioCpuTopology.parseList("0,"));
        StudioCpuTopology.Snapshot bounded = StudioCpuTopology.read("0-95",null,Collections.emptyList(),null,id -> null);
        eq(96,bounded.totalIds); eq(64,bounded.cores.size());
    }
    public static void deltasAndDenominator() {
        List<String> before=asList("cpu   0 0 0 0","cpu4 100 3 5 100 20 2 1 5 30 2","cpu7 0 0 0 10");
        List<String> after=asList("cpu   900 8 7 4","cpu4 115 3 5 115 30 2 1 5 41 2","cpu7 0 0 0 25");
        StudioCpuTopology.Snapshot s=StudioCpuTopology.read(null,null,before,null,id -> null);
        eq(asList(4,7),ids(s)); eq("Sampling…",s.cores.get(0).loadText());
        // 15 of 40 ticks busy; 10 iowait are not busy and the 11 guest ticks are included in user.
        StudioCpuTopology.Snapshot t=StudioCpuTopology.read(null,null,after,s,id -> null);
        eq(38,t.cores.get(0).busy); eq("38% busy",t.cores.get(0).loadText());
        eq(0,t.cores.get(1).busy); eq("0% busy",t.cores.get(1).loadText());
        eq(null,StudioCpuTopology.read(null,null,after,t,id -> null).cores.get(0).busy);
        eq(null,StudioCpuTopology.read(null,null,before,t,id -> null).cores.get(0).busy);
    }
    public static void hotplugAndMissingEvidence() {
        List<String> one=asList("cpu0 100 3 5 100","cpu5 1 0 0 99");
        StudioCpuTopology.Snapshot s=StudioCpuTopology.read("0,5","0",one,null,id -> {if(id==5) throw new AssertionError("offline clock read"); return 0L;});
        eq("Offline",s.cores.get(1).loadText()); eq(null,s.cores.get(0).clockText());
        StudioCpuTopology.Snapshot t=StudioCpuTopology.read("0,5","0,5",one,s,id -> id==5 ? 800L : null);
        eq("Sampling…",t.cores.get(1).loadText()); eq("800 kHz policy clock",t.cores.get(1).clockText());
        StudioCpuTopology.Snapshot partial=StudioCpuTopology.read(null,"2,7",asList("cpu2 x 0 1 1","cpu3 1 0 0 10"),t,id -> null);
        eq(asList(2,3,7),ids(partial)); eq(null,partial.cores.get(0).busy);
        StudioCpuTopology.Snapshot malformed=StudioCpuTopology.read("1-2",null,asList("cpu1 -1 0 0 0", "cpu2 5 7"),null,id -> null);
        eq("Load unavailable",malformed.cores.get(0).loadText()); eq("Load unavailable",malformed.cores.get(1).loadText());
    }
    public static void cadence() {
        eq(3000L,StudioCpuTopology.PERIOD_MS); eq(2900L, StudioCpuTopology.waitMs(10_000,10_100));
        eq(0L,StudioCpuTopology.waitMs(10_000,14_000)); eq(3000L,StudioCpuTopology.waitMs(10_000,9_999));
    }
    public static void main(String[] args) {
        sparseAndRestricted(); deltasAndDenominator(); hotplugAndMissingEvidence(); cadence();
        System.out.println("PASS: CPU identities, truthful load/clock, counter deltas, hotplug and 3-second cadence fixtures");
    }
}
