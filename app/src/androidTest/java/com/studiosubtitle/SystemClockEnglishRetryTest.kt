package com.studiosubtitle

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Actual MainActivity and application ViewModel, real Android frame clock and screen taps.
 * No Compose test rule, substitute translator, model, or direct ViewModel action. */
@RunWith(AndroidJUnit4::class)
class SystemClockEnglishRetryTest : ArchiveQaFixture() {
    private fun lookup(n: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isVisibleToUser && n.isEnabled && (n.text?.toString() == label || n.contentDescription?.toString() == label)) return n
        for (i in 0 until n.childCount) lookup(n.getChild(i), label)?.let { return it }
        return null
    }
    private fun screenTap(label: String) {
        val until = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < until) {
            var node = lookup(inst.uiAutomation.rootInActiveWindow, label)
            while (node != null && !node.isClickable) node = node.parent
            if (node != null && node.isEnabled && node.isVisibleToUser) {
                val r = Rect(); node.getBoundsInScreen(r)
                if (!r.isEmpty) {
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, r.exactCenterX(), r.exactCenterY(), 0)
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        try { assertTrue("Android did not accept the tap event", inst.uiAutomation.injectInputEvent(event, true)) }
                        finally { event.recycle() }
                        if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(60)
                    }
                    return
                }
            }
            SystemClock.sleep(80)
        }
        fail("Android did not present an enabled, visible " + label)
    }
    private fun awaitResult(label: String, result: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 15_000
        while (!result() && SystemClock.uptimeMillis() < until) SystemClock.sleep(70)
        assertTrue(label, result())
    }
    @Test fun normalActivityAndPhysicalRetryTapReadRecoveredEnglishWithoutChangingIt() {
        val p = StudioProject("qa-clock-english", "", "System clock.srt", -1, StudioMode.SUBTITLE_ONLY, "qa-clock", 1L)
        val disk = store
        disk.storeSubtitleImport(p, before, raw); disk.saveCues(p.id, edited, true); disk.saveEnglish(p.id, english)
        val path = File(app.filesDir, "studio/projects/" + p.id + ".en.cues")
        val good = path.readBytes(); val fragment = good.copyOf(good.size - 3); path.writeBytes(fragment)
        ActivityScenario.launch(MainActivity::class.java).use {
            screenTap("Open latest project")
            awaitResult("Normal project did not open with a protected track") {
                val state = vm.state.value
                state.active?.id == p.id && !state.running && state.englishIssue != null && state.englishTrack == null
            }
            assertArrayEquals(fragment, path.readBytes())
            path.writeBytes(good)
            val stamp = 1_620_000_000_000L; assertTrue(path.setLastModified(stamp))
            screenTap("Retry reading English")
            awaitResult("A physical Android tap did not restore the earlier English version") {
                val state = vm.state.value
                !state.running && state.englishIssue == null && state.englishStale && state.englishTrack == english
            }
            assertArrayEquals(good, path.readBytes()); assertEquals(stamp, path.lastModified())
            assertEquals(edited, disk.loadCues(p.id)); assertArrayEquals(raw, disk.rawJapaneseSrt(p.id)!!.readBytes())
        }
    }
}
