"""Patch the disposable CI checkout only. Never put the patched Activity in a release."""
from pathlib import Path

p = Path("app/src/main/java/com/studiosubtitle/MainActivity.kt")
source = p.read_text(encoding="utf-8")
before = "    val s by vm.state.collectAsState()"
assert source.count(before) == 1, "Fixture insertion anchor changed"
source = source.replace(before, """    val realState by vm.state.collectAsState()
    val qaActivity = LocalContext.current as? android.app.Activity
    val qaLive = qaActivity != null && qaActivity.intent.getBooleanExtra("studioQaLive", false) &&
        (qaActivity.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    var qaTranscript by remember {
        mutableStateOf(StudioLiveTranscript("Emulator fixture"))
    }
    androidx.compose.runtime.LaunchedEffect(qaLive) {
        if (qaLive) {
            kotlinx.coroutines.delay(2000)
            qaTranscript = qaTranscript.append(listOf(Cue(500L, 2000L, "テストの一行目です。")))
            kotlinx.coroutines.delay(4000)
            qaTranscript = qaTranscript.append(listOf(Cue(2200L, 3400L, "テストの二行目です。")))
        }
    }
    val s = if (qaLive) realState.copy(
        running = true, backgroundWork = true, stage = "Recognizing speech", progress = 0.37f,
        liveTranscript = qaTranscript
    ) else realState""")
p.write_text(source, encoding="utf-8")
