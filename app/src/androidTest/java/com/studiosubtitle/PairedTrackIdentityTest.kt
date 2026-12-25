package com.studiosubtitle

import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PairedTrackIdentityTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private val source = "\uFEFF09001\r\n00:00:02,501 --> 00:00:04,007\r\n朝です。\r\n\r\n7\r\n00:00:01,027 --> 00:00:03,113\r\n青い空。\r\n"
    private fun idle(vm: StudioViewModel) {
        val until=android.os.SystemClock.elapsedRealtime()+15_000
        while(vm.state.value.running && android.os.SystemClock.elapsedRealtime()<until) Thread.sleep(20)
        assertFalse("project task timed out",vm.state.value.running)
        assertNull(vm.state.value.error,vm.state.value.error)
    }
    private fun action(vm:StudioViewModel, f:()->Unit){inst.runOnMainSync(f);idle(vm)}
    @Test fun importedSavedTrackKeepsOriginalIdentifiersAndOrderWhenExported() {
        val input=File(app.cacheDir,"morning.source.srt").apply{writeText(source)}
        val out=File(app.cacheDir,"morning.saved.ja.srt")
        ActivityScenario.launch(MainActivity::class.java).use {
            val vm=app.studio
            action(vm){vm.select(Uri.fromFile(input),StudioMode.SUBTITLE_ONLY)}
            val p=requireNotNull(vm.state.value.active)
            action(vm){vm.home();vm.open(p)}
            action(vm){vm.export(Uri.fromFile(out),false)}
            val headers=out.readLines().filter{it.matches(Regex("[0-9]+"))}
            assertEquals("Original SRT numbers and file order, not chronological relabeling",listOf("09001","7"),headers)
            assertArrayEquals(source.toByteArray(),StudioStore(app).rawJapaneseSrt(p.id)?.readBytes())
        }
    }
}
