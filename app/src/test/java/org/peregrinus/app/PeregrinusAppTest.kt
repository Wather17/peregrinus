package org.peregrinus.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PeregrinusAppTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun initialScreenShowsTodayAndAllDestinations() {
        composeRule.setContent { PeregrinusApp() }

        composeRule.onNodeWithText("Hoje selecionado").assertExists()
        composeRule.onNodeWithText("Progresso").assertExists()
        composeRule.onNodeWithText("Plano").assertExists()
    }

    @Test
    fun selectingPlanShowsPlanScreen() {
        composeRule.setContent { PeregrinusApp() }

        composeRule.onNodeWithText("Plano").performClick()

        composeRule.onNodeWithText("Plano selecionado").assertExists()
    }
}
