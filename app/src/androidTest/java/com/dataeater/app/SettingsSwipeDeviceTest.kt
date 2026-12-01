package com.dataeater.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test

class SettingsSwipeDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun rightSideSwipeOpensSettingsWithoutHijackingOtherGestures() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val component = instrument.targetContext.packageName + "/com.dataeater.app.MainActivity"
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrument.uiAutomation.executeShellCommand("am start -W -f 0x10008000 -n $component")
        ).use { it.readBytes() }
        compose.waitUntil(30_000) {
            compose.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onRoot().performTouchInput {
            swipe(Offset(width * .9f, height * .65f), Offset(width * .9f, height * .35f), 300)
        }
        compose.onNodeWithContentDescription("Settings").assertExists()
        compose.onRoot().performTouchInput {
            swipe(Offset(width * .65f, height * .45f), Offset(width * .25f, height * .45f), 300)
        }
        compose.onNodeWithContentDescription("Settings").assertExists()
        compose.onRoot().performTouchInput {
            swipe(Offset(width * .9f, height * .45f), Offset(width * .87f, height * .45f), 150)
        }
        compose.onNodeWithContentDescription("Settings").assertExists()

        compose.onRoot().performTouchInput {
            swipe(Offset(width * .9f, height * .45f), Offset(width * .35f, height * .45f), 300)
        }
        compose.onNodeWithText("Model settings").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Model settings").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Choose pack").assertExists()
    }
}
