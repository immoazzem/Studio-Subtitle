package com.studiosubtitle

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class StudioProjectArchiveJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StudioApplication
    @Test fun exportScreenCanRestoreIntoAnEmptyInstall() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Export").performClick()
            ui.onNodeWithText("Restore project backup").assertIsEnabled()
            ui.onNodeWithText("Save project backup").assertIsNotEnabled()
        }
    }
}
