package com.studiosubtitle

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

/** Debug instrumentation selects precisely one built-in fixture in private preferences.
 * No URL, filename, digest, alternate destination or owner identity is accepted as a source. */
internal object StudioOwnedFixtureFactory {
    fun create(context: Context): StudioOwnedPipeline? {
        val ctx = context.applicationContext
        val prefs = ctx.getSharedPreferences("studio_owned_fixture_qa", Context.MODE_PRIVATE)
        if (prefs.all["selected"] != true) return null
        return StudioOwnedFixtureController(ctx, prefs)
    }

    @Composable
    fun Controls(owned: StudioOwnedPipeline, available: Boolean, start: () -> Unit) {
        val panel by owned.panel.collectAsState()
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Text("Local QA model selected")
            Text(panel.heading)
            panel.position?.let { Text("Committed: $it / ${panel.total} bytes") }
            panel.issue?.let { Text(it) }
            if (owned is StudioOwnedFixtureController) when (panel.heading) {
                "Verified QA model", "QA candidate staged" ->
                    Button(onClick = owned::publishFixture, enabled = available) { Text("Publish QA fixture") }
                "QA fixture published; owner held" ->
                    Button(onClick = owned::settleFixture, enabled = available) { Text("Settle QA fixture") }
            }
            when (panel.action) {
                StudioOwnedPanel.Action.START -> Button(onClick = start, enabled = available) { Text("Download selected models") }
                StudioOwnedPanel.Action.PAUSE -> Button(onClick = owned::pause) { Text("Pause download") }
                StudioOwnedPanel.Action.RESUME -> Button(onClick = owned::resume, enabled = available) { Text("Resume download") }
                StudioOwnedPanel.Action.NONE -> Unit
            }
        }
    }

    /** Full backup write/cleanup stays under the same admission lock as an owned claim.
     * For legacy Stop/continue, an entry check plus the existing per-row journal keeps a
     * live/preparing legacy operation visible to that claim until settlement. */
    fun <T> legacyWrite(context: Context, directory: File, action: () -> T): T {
        var result: Result<T>? = null
        StudioModelAdmission(context.applicationContext, directory).legacy { result = Result.success(action()) }
        return checkNotNull(result).getOrThrow()
    }
}
