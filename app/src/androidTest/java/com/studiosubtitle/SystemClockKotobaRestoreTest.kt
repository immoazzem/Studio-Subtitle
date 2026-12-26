package com.studiosubtitle

import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.ConcurrentSkipListSet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** No Compose test rule: the actual Activity, normal Choreographer and DocumentsUI handle
 * the long-running restore. Only observe worker state, never write it or call a VM action. */
@RunWith(AndroidJUnit4::class)
class SystemClockKotobaRestoreTest : ArchiveQaFixture() {
    private fun waitFor(label: String, timeoutMs: Long, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeoutMs
        while (!done() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(70)
        assertTrue(label, done())
    }

    private fun scroll(n: AccessibilityNodeInfo?): Boolean {
        if (n == null || !n.isVisibleToUser) return false
        for (i in 0 until n.childCount) if (scroll(n.getChild(i))) return true
        return n.isScrollable && n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    private fun tapStudio(label: String, allowScroll: Boolean) {
        var nextScroll = SystemClock.uptimeMillis() + 1_100
        val end = SystemClock.uptimeMillis() + 18_000
        while (SystemClock.uptimeMillis() < end) {
            val root = inst.uiAutomation.rootInActiveWindow
            if (root?.packageName?.toString() == app.packageName) {
                var n = find(root) { it == label }
                while (n != null) {
                    if (n.isEnabled && n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        Log.i("StudioRealKotoba", "NORMAL-CLOCK screen action: " + label)
                        return
                    }
                    n = n.parent
                }
                if (allowScroll && SystemClock.uptimeMillis() >= nextScroll) {
                    scroll(root)
                    nextScroll = SystemClock.uptimeMillis() + 550
                }
            }
            SystemClock.sleep(80)
        }
        fail("No enabled Android screen action: " + label)
    }

    @Test fun restoreActualKotoba() {
        val mode = InstrumentationRegistry.getArguments().getString("realKotoba")
        assumeTrue(mode == "control-no-weights" || mode == "pinned-offline")
        val pin = StudioPreset.KotobaQ5.model
        if (mode == "control-no-weights") {
            assertEquals("https://fixture.invalid/kotoba", pin.url)
            assertEquals(64L * 1024 * 1024 + 23, pin.bytes)
        } else {
            assertEquals(537819875L, pin.bytes)
            assertEquals("4a3b92192b5d3578ff854a5876213e2e27af0c2d357492c2d14271e82c303658", pin.sha)
        }
        val file = File(store.models, pin.name)
        assertFalse("Unprepared device: selected speech file already installed", file.exists())
        assertTrue(File(store.models, StudioModels.vad.name).isFile)
        val percentages = ConcurrentSkipListSet<Int>()
        val watch = CoroutineScope(Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            vm.state.collect { s ->
                if (s.modelCopyActive && s.stage.startsWith("Restoring model")) {
                    s.progress?.let { (it * 100).roundToInt() }?.takeIf { it in 1..99 }?.let(percentages::add)
                }
            }
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                tapStudio("Pipeline", false)
                tapStudio("Model backups", true)
                realPickers {
                    tapStudio("Restore model files", true)
                    tapPicker { it == "Kotoba-backup.bin" || it == "Kotoba-backup" }
                }
                waitFor("No completed normal-clock restore", 180_000) {
                    val s = vm.state.value
                    !s.running && (s.info == "1 verified model restored." || s.error != null)
                }
                assertNull(vm.state.value.error, vm.state.value.error)
                assertEquals("1 verified model restored.", vm.state.value.info)
                assertEquals(pin.bytes, file.length())
                assertFalse(File(store.models, StudioPreset.AnimeQ5.model.name).exists())
                assertTrue("Expected several intermediate copy percentages, observed " + percentages, percentages.size >= 3)
                Log.i("StudioRealKotoba", "NORMAL-CLOCK copy verified: " + file.length() + " bytes; interior percentages=" + percentages.size + " range=" + percentages.first() + ".." + percentages.last())
                val nextFrame = CountDownLatch(1)
                inst.runOnMainSync { Choreographer.getInstance().postFrameCallback { nextFrame.countDown() } }
                assertTrue("No real Android UI frame after multi-buffer copy", nextFrame.await(5, TimeUnit.SECONDS))
                // Exercise the same control again. Android owns the new picker; Back cancels,
                // so there is no second import, model acquisition or storage permission change.
                tapStudio("Model backups", true)
                realPickers {
                    tapStudio("Restore model files", true)
                    waitFor("No real Files window after completed restore", 25_000) {
                        inst.uiAutomation.rootInActiveWindow?.packageName?.toString()?.endsWith(".documentsui") == true
                    }
                    // Files starts inside Downloads/StudioProjectQa. Back can traverse its
                    // own folder stack before cancelling. Never press it over Studio itself.
                    var presses = 0
                    var nextBack = 0L
                    val end = SystemClock.uptimeMillis() + 15_000
                    while (SystemClock.uptimeMillis() < end) {
                        val owner = inst.uiAutomation.rootInActiveWindow?.packageName?.toString()
                        if (owner == app.packageName) break
                        if (owner?.endsWith(".documentsui") == true && SystemClock.uptimeMillis() >= nextBack && presses < 6) {
                            assertTrue("Android did not accept Back", inst.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                            presses++
                            nextBack = SystemClock.uptimeMillis() + 850
                        }
                        SystemClock.sleep(90)
                    }
                    assertEquals("Back did not return from Files after " + presses + " Files-only presses",
                        app.packageName, inst.uiAutomation.rootInActiveWindow?.packageName?.toString())
                    Log.i("StudioRealKotoba", "NORMAL-CLOCK Files cancelled after " + presses + " Files-only Back presses.")
                }
                assertEquals(pin.bytes, file.length())
                Log.i("StudioRealKotoba", "PASS restored catalog pin " + pin.name +
                    " on Android's normal frame clock; distinct interior copy percentages=" + percentages.size +
                    " range=" + percentages.first() + ".." + percentages.last() +
                    "; subsequent real Files picker opened and cancelled.")
            }
        } finally { watch.cancel() }
    }
}
