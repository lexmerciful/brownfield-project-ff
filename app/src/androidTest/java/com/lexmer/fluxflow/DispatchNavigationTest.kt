package com.lexmer.fluxflow

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DispatchNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun listsLoadAndSitesCanReconnect() {
        awaitRecord("Inspect outlet pressure sensor")
        compose.onNodeWithText(compose.activity.getString(R.string.sites)).performClick()
        awaitRecord("Northgate Pump Station")

        compose.onNodeWithText("Northgate Pump Station").performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.access_notes)).assertIsDisplayed()
        pressBack()

        compose.onNodeWithText(compose.activity.getString(R.string.go_offline)).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.offline_board_message)).assertIsDisplayed()
        val inactive = compose.activity.getString(R.string.status_inactive)
        compose.onNode(hasText(inactive) and isNotSelected()).performClick()
        compose.onNodeWithText(compose.activity.getString(R.string.reconnect)).performClick()
        awaitRecord("Westline Depot")
    }

    private fun awaitRecord(title: String) {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(title).assertIsDisplayed()
    }
}
