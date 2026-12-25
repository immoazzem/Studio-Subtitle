package com.studiosubtitle

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No mocked telemetry, models, permissions or Compose test clock: launch the product and tap Stats. */
@RunWith(AndroidJUnit4::class)
class PerformanceDashboardJourneyTest {
    private val automation get() = InstrumentationRegistry.getInstrumentation().uiAutomation
    private fun find(node: AccessibilityNodeInfo?, matches: (String) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && listOfNotNull(node.text, node.contentDescription).any { matches(it.toString()) }) return node
        for (i in 0 until node.childCount) find(node.getChild(i), matches)?.let { return it }
        return null
    }
    private fun await(label: String, max: Long = 12_000L, matches: (String) -> Boolean): AccessibilityNodeInfo {
        val until = SystemClock.elapsedRealtime() + max
        do {
            find(automation.rootInActiveWindow, matches)?.let { return it }
            SystemClock.sleep(60)
        } while (SystemClock.elapsedRealtime() < until)
        throw AssertionError("Missing visible dashboard control or reading: $label")
    }
    private fun capture(name: String) {
        // Only the clean test emulator and this app window, never a device or other package.
        assertEquals("com.studiosubtitle", automation.rootInActiveWindow?.packageName?.toString())
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val bitmap = requireNotNull(automation.takeScreenshot())
        try {
            java.io.File(folder, "studio-perf-$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { bitmap.recycle() }
    }
    private fun text(label: String) = await(label) { it == label }
    private fun tap(label: String) {
        var node: AccessibilityNodeInfo? = text(label)
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            node = node.parent
        }
        fail("Not actionable: $label")
    }
    private fun serial(cause: String, min: Int = 0): Int {
        val exp = Regex("Sample ([0-9]+) · " + cause)
        val node = await("$cause newer than $min", 8_000L) {
            exp.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull()?.let { n -> n > min } == true
        }
        return listOfNotNull(node.text, node.contentDescription).firstNotNullOf {
            exp.matchEntire(it.toString())?.groupValues?.get(1)?.toIntOrNull()
        }
    }

    @Test fun nativeStatsOffersIndependentCoreCountAndMatrix() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("Stats")
            text("Performance")
            text("Refresh")
            val count = await("Integer app-visible logical CPU count") { Regex("[1-9][0-9]* logical CPUs? available to this app").matches(it) }
            val label = listOfNotNull(count.text, count.contentDescription).first { it.contains("logical CPU") }.toString()
            assertEquals(Runtime.getRuntime().availableProcessors(), label.substringBefore(' ').toInt())
            android.util.Log.i("StudioPerfQA", label)
            // The short phone viewport should open the actual metrics, not half a background screen.
            text("DEVICE GPU")
            text("APP RAM")
            capture("summary")
            tap("Show core matrix")
            // Some vendors expose neither CPU IDs nor per-core counters. Never infer CPU0..N from the app count.
            val firstCore = await("Actual OS core ID or honest unavailable state") { it.matches(Regex("CPU [0-9]+")) || it == "Device CPU IDs unavailable" }
            android.util.Log.i("StudioPerfQA", "Matrix first visible: " + (firstCore.text ?: firstCore.contentDescription))
            if (!listOfNotNull(firstCore.text, firstCore.contentDescription).any { it.toString() == "Device CPU IDs unavailable" }) {
                val load = await("Visible measured core load or truthful unavailable value") {
                    it == "Load unavailable" || it == "Sampling…" || it == "Offline" || it.matches(Regex("[0-9]{1,3}% busy"))
                }
                android.util.Log.i("StudioPerfQA", "Visible core reading: " + (load.text ?: load.contentDescription))
            }
            capture("matrix")
            tap("Hide core matrix")
            text("Show core matrix")
        }
    }

    @Test fun realClockAutoRefreshTapAndForegroundRestart() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap("Stats")
            text("Every 3 seconds")
            val first = serial("Opened")
            // Measure consecutive full intervals, not how long the sheet took to open.
            val previousAuto = serial("Auto", first)
            val start = SystemClock.elapsedRealtime()
            val auto = serial("Auto", previousAuto)
            val elapsed = SystemClock.elapsedRealtime() - start
            assertTrue("Expected a three-second cadence, observed " + elapsed, elapsed in 2_300..4_900)
            val refreshStart = SystemClock.elapsedRealtime()
            tap("Refresh")
            val manual = serial("Refresh", auto)
            assertTrue(manual > auto)
            android.util.Log.i("StudioPerfQA", "Observed auto interval: " + elapsed + " ms; tap-to-sample: " +
                (SystemClock.elapsedRealtime() - refreshStart) + " ms")
            assertTrue("Manual refresh waited for the auto timer", SystemClock.elapsedRealtime() - refreshStart < 2_500)
            scenario.moveToState(Lifecycle.State.CREATED)
            SystemClock.sleep(3_300)
            scenario.moveToState(Lifecycle.State.RESUMED)
            // No background interval is treated as CPU activity; fresh baseline and sample sequence.
            assertEquals(1, serial("Opened"))
            assertTrue(serial("Auto", 1) >= 2)
        }
    }
}
