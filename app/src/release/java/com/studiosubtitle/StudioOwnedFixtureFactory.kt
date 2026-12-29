package com.studiosubtitle

import android.content.Context
import androidx.compose.runtime.Composable
import java.io.File

/** No selection, source, preference, worker, or network/storage behavior in release. */
@Suppress("UNUSED_PARAMETER")
internal object StudioOwnedFixtureFactory {
    fun create(context: Context): StudioOwnedPipeline? = null
    @Composable fun Controls(owned: StudioOwnedPipeline, available: Boolean, start: () -> Unit) = Unit
    inline fun <T> legacyWrite(context: Context, directory: File, action: () -> T): T = action()
}
