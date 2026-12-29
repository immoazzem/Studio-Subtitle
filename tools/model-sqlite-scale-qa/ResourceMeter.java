package com.studiosubtitle;

import android.os.Debug;
import android.os.StatFs;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.util.Log;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Path;

/**
 * QA-only point samples on a disposable app-private directory.
 * File allocation is a sampled quantity, not a continuously observed peak.
 * StatFs availability is an observation, not a hard-reservation guarantee.
 */
final class ResourceMeter {
    private static final String TAG = "SqlScaleQA";
    private static final String[] FILES = {
            "chunks.sqlite", "chunks.sqlite-journal",
            "chunks.sqlite-wal", "chunks.sqlite-shm", "qa-candidate.bin"
    };

    private ResourceMeter() {}

    static long tick() {
        return SystemClock.elapsedRealtime();
    }

    static void elapsed(String stage, long startMs) {
        long now = tick();
        if (startMs < 0 || startMs > now) {
            throw new IllegalArgumentException("invalid monotonic start");
        }
        Log.i(TAG, "duration stage=" + stage + " monotonic_ms=" + now
                + " duration_ms=" + (now - startMs));
    }

    static void sample(Path dir, String label) throws IOException {
        long now = tick();
        Path root = dir.toAbsolutePath().normalize();
        StructStat parent = lstat(root);
        if (parent == null || !OsConstants.S_ISDIR(parent.st_mode)) {
            throw new IOException("QA sample directory absent or not a real directory");
        }

        StatFs fs = new StatFs(root.toString());
        long available = fs.getAvailableBytes();
        long blockSize = fs.getBlockSizeLong();
        if (available < 0 || blockSize <= 0) {
            throw new IOException("invalid filesystem capacity sample");
        }

        StringBuilder out = new StringBuilder(768);
        out.append("sample label=").append(label)
                .append(" monotonic_ms=").append(now)
                .append(" pid=").append(android.os.Process.myPid())
                .append(" fs_available_bytes=").append(available)
                .append(" fs_block_bytes=").append(blockSize);
        boolean unexpectedSidecar = false;
        for (int i = 0; i < FILES.length; i++) {
            String name = FILES[i];
            StructStat st = lstat(root.resolve(name));
            out.append(' ').append(name).append('=');
            if (st == null) {
                out.append("absent");
                continue;
            }

            if (!OsConstants.S_ISREG(st.st_mode) || st.st_dev != parent.st_dev
                    || st.st_size < 0 || st.st_blocks < 0
                    || st.st_blocks > Long.MAX_VALUE / 512L) {
                throw new IOException("invalid QA file stat: " + name);
            }

            long allocated = st.st_blocks * 512L;
            out.append("logical_bytes:").append(st.st_size)
                    .append(",allocated_bytes:").append(allocated);
            if (i == 2 || i == 3) {
                unexpectedSidecar = true;
                out.append(",unexpected");
            }
        }

        Runtime runtime = Runtime.getRuntime();
        long javaHeap = runtime.totalMemory() - runtime.freeMemory();
        long nativeHeap = Debug.getNativeHeapAllocatedSize();
        long[] procMemory = readProcMemory();
        out.append(" java_heap_used_bytes=").append(javaHeap)
                .append(" native_heap_allocated_bytes=").append(nativeHeap)
                .append(" proc_VmRSS_bytes=").append(formatMemory(procMemory[0]))
                .append(" proc_VmHWM_bytes=").append(formatMemory(procMemory[1]))
                .append(" unexpected_wal_shm=").append(unexpectedSidecar)
                .append(" file_peak_claim=false")
                .append(" hard_reservation_claim=false");
        Log.i(TAG, out.toString());
        if (unexpectedSidecar) {
            throw new IOException("unexpected SQLite WAL/SHM sidecar in rollback-journal QA");
        }
    }

    private static StructStat lstat(Path path) throws IOException {
        try {
            // No-follow the final component; the enclosing directory is QA-owned.
            return Os.lstat(path.toString());
        } catch (ErrnoException ex) {
            if (ex.errno == OsConstants.ENOENT) {
                return null;
            }
            throw new IOException("lstat failed for QA path", ex);
        }
    }

    private static long[] readProcMemory() {
        // Android can restrict proc visibility; never substitute a fabricated zero.
        long[] result = {-1L, -1L};
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("VmRSS:")) {
                    result[0] = parseKiB(line.substring("VmRSS:".length()));
                } else if (line.startsWith("VmHWM:")) {
                    result[1] = parseKiB(line.substring("VmHWM:".length()));
                }
                if (result[0] >= 0 && result[1] >= 0) {
                    break;
                }
            }
        } catch (IOException | SecurityException ignored) {
            // Explicitly log unavailable for missing measurements.
        }
        return result;
    }

    private static long parseKiB(String value) {
        String[] fields = value.trim().split("\\s+");
        if (fields.length != 2 || !"kB".equals(fields[1])) {
            return -1L;
        }
        try {
            long kib = Long.parseLong(fields[0]);
            if (kib < 0 || kib > Long.MAX_VALUE / 1024L) {
                return -1L;
            }
            return kib * 1024L;
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }

    private static String formatMemory(long bytes) {
        return bytes < 0 ? "unavailable" : Long.toString(bytes);
    }
}
