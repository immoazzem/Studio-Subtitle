package com.studiosubtitle

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

private data class PerfReading(
    val cpu: Double?, val logicalCores: Int?, val gpu: Int?, val pssMiB: Long?, val freeMiB: Long?, val totalMiB: Long?,
    val level: Int?, val charging: String?, val batteryC: Double?, val thermal: String?,
    val topology: StudioCpuTopology.Snapshot
)

internal fun studioCpuPercent(cpuMs: Long, wallMs: Long): Double? =
    if (cpuMs < 0 || wallMs <= 0) null else cpuMs * 100.0 / wallMs

internal fun studioCoreEquivalent(cpuPercent: Double?): Double? =
    cpuPercent?.takeIf { it.isFinite() && it >= 0 }?.div(100.0)

internal fun studioCpuCapacityFraction(cpuPercent: Double?, logicalCores: Int?): Float? {
    val cores = logicalCores?.takeIf { it > 0 } ?: return null
    return studioCoreEquivalent(cpuPercent)?.div(cores)?.coerceIn(0.0, 1.0)?.toFloat()
}

// Vendor-specific read-only value when the stock Android app sandbox permits it.
private fun deviceGpuLoad(): Int? = runCatching {
    File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").bufferedReader().use { it.readLine() }
        ?.trim()?.removeSuffix("%")?.trim()?.toIntOrNull()?.takeIf { it in 0..100 }
}.getOrNull()

private fun thermalLabel(status: Int): String? = when (status) {
    PowerManager.THERMAL_STATUS_NONE -> "NORMAL"
    PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
    PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
    PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
    PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
    PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
    PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
    else -> null
}

// These are optional, read-only kernel counters under the ordinary app UID. No shell or permissions.
private fun firstLine(path: String): String? = runCatching {
    File(path).bufferedReader().use { it.readLine() }
}.getOrNull()

private fun deviceTopology(prior: StudioCpuTopology.Snapshot?): StudioCpuTopology.Snapshot {
    val base = "/sys/devices/system/cpu"
    val rows = runCatching {
        File("/proc/stat").bufferedReader().useLines { lines ->
            lines.takeWhile { it.startsWith("cpu") }.take(4097).toList()
        }
    }.getOrElse { emptyList() }
    return StudioCpuTopology.read(firstLine("$base/present"), firstLine("$base/online"), rows, prior) { id ->
        firstLine("$base/cpu$id/cpufreq/scaling_cur_freq")?.trim()?.toLongOrNull()
    }
}

private fun readPerformance(context: Context, cpu: Double?, prior: StudioCpuTopology.Snapshot?): PerfReading {
    val battery = runCatching { context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
    val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1)?.takeIf { it >= 0 }?.let { it != 0 }
    val charging = when (battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)) {
        BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
        BatteryManager.BATTERY_STATUS_FULL -> "Full"
        BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
        BatteryManager.BATTERY_STATUS_NOT_CHARGING -> if (plugged == true) "Plugged in · not charging" else "Not charging"
        else -> when (plugged) { true -> "Plugged in"; false -> "On battery"; null -> null }
    }
    val logicalCores = Runtime.getRuntime().availableProcessors().takeIf { it > 0 }
    val pss = runCatching { Debug.getPss().takeIf { it > 0 }?.div(1024L) }.getOrNull()
    val memory = runCatching {
        context.getSystemService(ActivityManager::class.java)?.let { manager ->
            ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        }
    }.getOrNull()
    val thermal = if (Build.VERSION.SDK_INT >= 29) runCatching {
        context.getSystemService(PowerManager::class.java)?.currentThermalStatus?.let(::thermalLabel)
    }.getOrNull() else null
    return PerfReading(cpu, logicalCores, deviceGpuLoad(), pss, memory?.availMem?.div(1048576), memory?.totalMem?.div(1048576),
        if (scale > 0 && level in 0..scale) (level * 100.0 / scale).roundToInt() else null,
        charging, temp.takeIf { it in -500..1500 }?.div(10.0), thermal, deviceTopology(prior))
}

@Composable
internal fun StudioPerformanceMonitor(modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var sample by remember { mutableStateOf<PerfReading?>(null) }
    val cpu = remember { mutableStateListOf<Float>() }
    val gpu = remember { mutableStateListOf<Float>() }
    val ram = remember { mutableStateListOf<Float>() }
    val refresh = remember { Channel<Unit>(Channel.CONFLATED) }
    var sequence by remember { mutableIntStateOf(0) }
    var sampleCause by remember { mutableStateOf("") }
    var sampleIntervalMs by remember { mutableLongStateOf(0L) }
    var showCores by remember { mutableStateOf(false) }
    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Neither a former foreground interval nor a stale tap is a new CPU baseline.
            while (refresh.tryReceive().isSuccess) { /* discard off-screen requests */ }
            sample = null
            sequence = 0
            var cause = "Opened"
            var previousSampleStart: Long? = null
            var previousCpu: Long? = null
            var previousWall: Long? = null
            var previousTopology: StudioCpuTopology.Snapshot? = null
            cpu.clear()
            gpu.clear()
            ram.clear()
            while (true) {
                val wall = SystemClock.elapsedRealtime()
                val elapsedSinceSample = previousSampleStart?.let { (wall - it).coerceAtLeast(0L) } ?: 0L
                previousSampleStart = wall
                val stampCpu = Process.getElapsedCpuTime()
                val lastWall = previousWall
                val lastCpu = previousCpu
                val interval = if (lastWall == null) 0L else wall - lastWall
                // An immediate second tap is not evidence of 0% CPU.
                val cpuLoad = if (lastCpu != null && interval >= 250)
                    studioCpuPercent(stampCpu - lastCpu, interval) else null
                if (lastCpu == null || interval >= 250) {
                    previousCpu = stampCpu
                    previousWall = wall
                }
                val prev = previousTopology
                val result = withContext(Dispatchers.IO) { readPerformance(context, cpuLoad, prev) }
                previousTopology = result.topology
                sample = result
                sampleCause = cause
                sampleIntervalMs = elapsedSinceSample
                sequence++
                studioCpuCapacityFraction(result.cpu, result.logicalCores)?.let {
                    cpu.add(it)
                    if (cpu.size > 24) cpu.removeAt(0)
                } ?: cpu.clear()
                result.gpu?.let {
                    gpu.add(it / 100f)
                    if (gpu.size > 24) gpu.removeAt(0)
                } ?: gpu.clear()
                if (result.pssMiB != null && (result.totalMiB ?: 0L) > 0) {
                    ram.add((result.pssMiB.toFloat() / requireNotNull(result.totalMiB)).coerceIn(0f, 1f))
                    if (ram.size > 24) ram.removeAt(0)
                } else ram.clear()
                val wait = StudioCpuTopology.waitMs(wall, SystemClock.elapsedRealtime())
                cause = if (withTimeoutOrNull(wait) { refresh.receive(); true } == true) "Refresh" else "Auto"
            }
        }
    }

    val s = sample
    val green = Color(0xFF75EFBD)
    val blue = Color(0xFF82B9FF)
    val purple = Color(0xFFCAB3FF)
    val amber = Color(0xFFFFCF83)
    val coral = Color(0xFFFFA396)
    val frame = RoundedCornerShape(24.dp)
    Column(modifier.fillMaxWidth()
        .background(Brush.verticalGradient(listOf(Color(0xFF162332), Color(0xFF10151F))), frame)
        .border(1.dp, Color(0xFF314359), frame).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Performance", color = Color(0xFFF0F6FF), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("STUDIO TELEMETRY", color = Color(0xFF97ABC2), fontSize = 10.sp, letterSpacing = 1.1.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(6.dp).background(green, CircleShape))
                Text(if (s == null) "STARTING" else "LIVE", color = green, fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
            }
        }
        val missing = if (s == null) "Sampling…" else "Unavailable"
        val cores = s?.logicalCores
        val capacity = studioCpuCapacityFraction(s?.cpu, cores)
        val equivalents = studioCoreEquivalent(s?.cpu)
        val availableFraction = s?.freeMiB?.let { free ->
            s?.totalMiB?.takeIf { it > 0 }?.let { (free.toFloat() / it).coerceIn(0f, 1f) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Every 3 seconds", color = Color(0xFFE4EFFA), style = MaterialTheme.typography.bodyMedium)
                val intervalLabel = if (sampleIntervalMs > 0)
                    String.format(Locale.ROOT, " · %.2f s", sampleIntervalMs / 1000.0) else ""
                Text(if (s == null) "Taking the first sample…" else "Sample $sequence · $sampleCause$intervalLabel",
                    color = Color(0xFFAFBDD0), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { refresh.trySend(Unit) }) { Text("Refresh", color = blue) }
        }
        Column {
            Text(cores?.let { "$it logical CPU${if (it == 1) "" else "s"} available to this app" }
                ?: "App CPU count unavailable", color = Color(0xFFF0F6FF), fontWeight = FontWeight.Medium)
            TextButton(onClick = { showCores = !showCores }) {
                Text(if (showCores) "Hide core matrix" else "Show core matrix", color = blue)
            }
            if (showCores && s != null) StudioCoreMatrix(s.topology)
        }
        val tiles = listOf(
            Metric("APP CPU", capacity?.let { "${(it * 100).roundToInt()}%" } ?: if (s != null) "Sampling…" else missing,
                equivalents?.let { String.format(Locale.ROOT, "%.2f core equivalents · app share of available capacity", it) }
                    ?: "Share of available CPU capacity", blue, cpu.toList()),
            Metric("CPU CORES", cores?.toString() ?: missing, "Logical CPUs available to this app · not busy cores", blue),
            Metric("DEVICE GPU", s?.gpu?.let { "$it%" } ?: missing,
                if (s?.gpu == null) "No readable device counter" else "Device-wide · not app GPU", purple, gpu.toList()),
            Metric("APP RAM", s?.pssMiB?.let { "$it MiB" } ?: missing,
                "App PSS (shared memory apportioned)", green, ram.toList()),
            Metric("SYSTEM RAM", s?.freeMiB?.let { gib(it) } ?: missing,
                s?.totalMiB?.let { "Available of ${gib(it)} total" } ?: "Available / total", green, fraction = availableFraction),
            Metric("BATTERY", s?.level?.let { "$it%" } ?: missing,
                s?.charging ?: "Charging status unavailable", amber, fraction = s?.level?.div(100f)),
            Metric("BATTERY TEMP", s?.batteryC?.let { String.format(Locale.ROOT, "%.1f °C", it) } ?: missing,
                "Battery sensor · not CPU temperature", coral),
            Metric("THERMAL STATUS", s?.thermal ?: missing,
                "Android system thermal status", if (s?.thermal == "NORMAL") green else coral),
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = when {
                maxWidth >= 680.dp -> 4
                maxWidth >= 510.dp -> 3
                maxWidth >= 260.dp -> 2
                else -> 1
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tiles.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { tile ->
                            PerfTile(Modifier.weight(1f), tile.label, tile.value, tile.note, tile.color,
                                tile.history, tile.fraction)
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioCoreMatrix(snapshot: StudioCpuTopology.Snapshot) {
    val muted = Color(0xFFAFBDD0)
    if (snapshot.cores.isEmpty()) {
        Text("Device CPU IDs unavailable", color = muted, style = MaterialTheme.typography.bodySmall)
        return
    }
    Text("Device-wide load; a policy clock is not a load reading.", color = muted,
        style = MaterialTheme.typography.bodySmall)
    if (snapshot.totalIds > snapshot.cores.size)
        Text("Showing ${snapshot.cores.size} of ${snapshot.totalIds} device CPUs", color = muted,
            style = MaterialTheme.typography.bodySmall)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 5.dp)) {
        val cols = when { maxWidth >= 660.dp -> 4; maxWidth >= 440.dp -> 3; maxWidth >= 260.dp -> 2; else -> 1 }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            snapshot.cores.chunked(cols).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    group.forEach { core ->
                        val shape = RoundedCornerShape(9.dp)
                        Column(Modifier.weight(1f).background(Color(0xFF1A283A), shape).padding(8.dp)) {
                            Text("CPU ${core.id}", color = Color(0xFFA8CFFF), fontWeight = FontWeight.SemiBold)
                            Text(core.loadText(), color = Color(0xFFEEF3F9), style = MaterialTheme.typography.bodySmall)
                            core.clockText()?.let { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    repeat(cols - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private fun gib(mib: Long): String = String.format(Locale.ROOT, "%.1f GiB", mib / 1024.0)

private data class Metric(val label: String, val value: String, val note: String, val color: Color,
                          val history: List<Float> = emptyList(), val fraction: Float? = null)

@Composable
private fun PerfTile(modifier: Modifier, label: String, value: String, note: String, color: Color,
                     history: List<Float> = emptyList(), fraction: Float? = null) {
    val shape = RoundedCornerShape(13.dp)
    Column(modifier.background(Color(0xFF17212F), shape).border(1.dp, color.copy(alpha = .21f), shape)
        .heightIn(min = 104.dp).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = color, fontSize = 10.sp, letterSpacing = .5.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = Color(0xFFF6F8FF), fontFamily = FontFamily.Monospace,
            fontSize = if (value.length > 9) 14.sp else 20.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(note, color = Color(0xFFAFBDD0), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (history.size >= 2 || fraction != null) Canvas(Modifier.fillMaxWidth().height(11.dp)) {
            if (history.size >= 2) {
                val p = Path()
                history.forEachIndexed { i, y ->
                    val xx = size.width * i / history.lastIndex
                    val yy = size.height * (1f - y) * .83f + size.height * .08f
                    if (i == 0) p.moveTo(xx, yy) else p.lineTo(xx, yy)
                }
                drawPath(p, color, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
            } else {
                val y = size.height / 2
                drawLine(color.copy(alpha = .22f), Offset(0f, y), Offset(size.width, y),
                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                if (fraction != null && fraction > 0f) drawLine(color, Offset(0f, y),
                    Offset(size.width * fraction.coerceIn(0f, 1f), y), 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}
