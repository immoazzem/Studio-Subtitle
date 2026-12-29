package com.studiosubtitle

import kotlinx.coroutines.flow.StateFlow

/** Optional, build-selected Pipeline controller. The release factory can only return null.
 * The on-screen position is confirmed storage, never a count of received network bytes. */
internal data class StudioOwnedPanel(
    val heading: String, val position: Long?, val total: Long,
    val action: Action = Action.NONE, val issue: String? = null
) {
    enum class Action { NONE, START, PAUSE, RESUME }
}
internal interface StudioOwnedPipeline {
    val panel: StateFlow<StudioOwnedPanel>
    fun start()
    fun pause()
    fun resume()
    /** For automated timing only; not exposed to UI as committed progress. */
    fun bufferedForQa(): Long
}
