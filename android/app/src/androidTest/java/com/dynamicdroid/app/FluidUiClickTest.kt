package com.dynamicdroid.app

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * One tap fires one click. Chip, PillChip, LiquidChip and ActionButton used to carry both the
 * Material onClick and an extra clickable modifier, so a tap fired twice (a chip toggled back
 * on itself in one tap).
 */
@RunWith(AndroidJUnit4::class)
class FluidUiClickTest {
    @get:Rule val compose = createComposeRule()

    @Test fun chipTogglesOncePerTap() {
        var selected by mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            DynamicDroidTheme {
                Row {
                    Chip("Size", selected = selected) { selected = !selected; clicks++ }
                }
            }
        }
        compose.onNodeWithText("Size").performClick()
        compose.waitForIdle()
        assertEquals("one tap must fire chip once", 1, clicks)
        assertTrue(selected)
        compose.onNodeWithText("Size").performClick()
        compose.waitForIdle()
        assertEquals(2, clicks)
        assertFalse(selected)
    }

    @Test fun pillChipFiresOncePerTap() {
        var selected by mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            DynamicDroidTheme {
                PillChip("Filter", selected = selected) { selected = !selected; clicks++ }
            }
        }
        compose.onNodeWithText("Filter").performClick()
        compose.waitForIdle()
        assertEquals("one tap must fire pill chip once", 1, clicks)
        assertTrue(selected)
    }

    @Test fun liquidChipFiresOncePerTap() {
        var selected by mutableStateOf(false)
        var clicks = 0
        compose.setContent {
            DynamicDroidTheme {
                Row {
                    LiquidChip("Preset", selected = selected) { selected = !selected; clicks++ }
                }
            }
        }
        compose.onNodeWithText("Preset").performClick()
        compose.waitForIdle()
        assertEquals("one tap must fire liquid chip once", 1, clicks)
        assertTrue(selected)
    }

    @Test fun actionButtonFiresOncePerTap() {
        var clicks = 0
        compose.setContent {
            DynamicDroidTheme {
                ActionButton("Continue") { clicks++ }
            }
        }
        compose.onNodeWithText("Continue").performClick()
        compose.waitForIdle()
        assertEquals("one tap must fire the button once", 1, clicks)
    }
}
