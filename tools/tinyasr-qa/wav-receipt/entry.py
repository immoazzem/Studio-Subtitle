"""Compile the exact delete action. Use a synchronous runWork stand-in, not an emulated Android UI."""
from pathlib import Path
import sys

source, activity, target = map(Path, sys.argv[1:])
jobs = source.read_text()
screen = activity.read_text()
assert 'Text("Delete saved WAV")' in screen and 'vm.deleteExtractedWav(project.id)' in screen
assert 'fun runMediaJob() { vm.start();' in screen
assert 'checkNotNull(automaticAudio).save(p.id, out, p.title, check)' in jobs
start = jobs.index('    fun deleteExtractedWav(projectId: String) {')
end = jobs.index('    fun export(uri: Uri, audio: Boolean) {', start)
action = jobs[start:end]
assert action.count('fun ') == 1 and 'automaticAudio?.deleteSaved(project.id)' in action
target.write_text('''package com.studiosubtitle
import android.os.Build

internal enum class StudioMode { EXTRACT, VIDEO }
internal data class Project(val id: String, val mode: StudioMode)
internal data class ProjectState(val active: Project?, val savedExtractedWav: String?,
                                val info: String? = null, val error: String? = null)
internal class Box(var value: ProjectState) {
    fun update(edit: (ProjectState) -> ProjectState) { value = edit(value) }
}
internal class HostAction(private val automaticAudio: StudioAutomaticAudio?, initial: ProjectState) {
    private val _state = Box(initial)
    val state get() = _state.value
    private fun runWork(label: String, action: (() -> Unit) -> Unit) {
        check(label == "Deleting saved WAV")
        _state.update { it.copy(info = null, error = null) }
        try { action {} } catch (e: Exception) {
            _state.update { it.copy(error = e.message ?: "This operation failed.") }
        }
    }
''' + action + '}\n')
