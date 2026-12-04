package com.doujiao.remote

import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.doujiao.remote.ui.ValidatedVideo
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class VideoPrivacyTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun oldFrameIsRemovedWhilePausedAndOpaqueUntilFreshFrameAfterValidation() {
        val allowed = mutableStateOf(true); val ready = mutableStateOf(true)
        rule.runOnUiThread { rule.activity.setContent {
            Box(Modifier.size(120.dp).testTag("screen")) {
                ValidatedVideo(allowed.value, 0, ready.value) { Box(Modifier.fillMaxSize().background(Color.Red).testTag("native")) }
            }
        } }
        fun checkPixel(color: Color) {
            val pixels = rule.onNodeWithTag("screen").captureToImage().toPixelMap()
            assertEquals(color,pixels[8,8])
        }
        checkPixel(Color.Red)
        rule.runOnIdle { allowed.value = false; ready.value = false }
        rule.onNodeWithTag("native").assertDoesNotExist()
        checkPixel(Color.Black)
        rule.runOnIdle { allowed.value = true }
        rule.onNodeWithTag("native").assertExists()
        checkPixel(Color.Black)
        rule.runOnIdle { ready.value = true }
        checkPixel(Color.Red)
    }
}
