package com.doujiao.remote

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode
import com.doujiao.remote.input.routeGestures
import com.doujiao.remote.media.Viewport
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Real Compose multi-pointer dispatch, with an in-memory receiver and no network. */
class GestureIntegrationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val sent = mutableListOf<JsonObject>()
    private lateinit var viewport: Viewport
    private val surface get() = rule.onNodeWithTag("video")

    @Before fun attachCanvas() {
        val input = InputSender({ true }, { "42" }, { json, _ ->
            sent.add(JsonParser.parseString(json).asJsonObject)
        }, { _, _ -> {} })
        rule.runOnUiThread {
            rule.activity.setContent {
                Box(Modifier.fillMaxSize().testTag("video")
                    .onSizeChanged { viewport = Viewport.fit(it.width, it.height, 1600, 900) }
                    .pointerInput(input) {
                        routeGestures(input, MouseMode.DIRECT, { viewport }, { viewport = it },
                            { .5f to .5f }, {})
                    })
            }
        }
        rule.waitForIdle()
    }

    @Test fun reversingPinchAtLimitRestoresOriginalCropWithoutJumping() {
        rule.runOnIdle { viewport = viewport.centerZoom(3f).pan(175f, 0f) }
        surface.performTouchInput {
            down(0, center - Offset(80f, 0f))
            down(1, center + Offset(80f, 0f))
            for (span in listOf(180f, 300f, 80f)) {
                updatePointerTo(0, center - Offset(span, 0f))
                updatePointerTo(1, center + Offset(span, 0f))
                move()
            }
            up(1)
            moveBy(Offset(80f, 0f))
            up(0)
        }
        rule.runOnIdle {
            assertEquals(3f, viewport.zoom, .01f)
            assertEquals(175f, viewport.dx, .01f)
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun pinchOnlyChangesLocalScale() {
        surface.performTouchInput {
            down(0, center - Offset(70f, 0f))
            down(1, center + Offset(70f, 0f))
            updatePointerTo(0, center - Offset(140f, 0f))
            updatePointerTo(1, center + Offset(140f, 0f))
            move()
            up(1)
            up(0)
        }
        rule.runOnIdle {
            assertTrue(viewport.zoom > 1f)
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun twoFingerScrollDoesNotClick() {
        surface.performTouchInput {
            down(0, center - Offset(70f, 0f))
            down(1, center + Offset(70f, 0f))
            updatePointerTo(0, center + Offset(-70f, -65f))
            updatePointerTo(1, center + Offset(70f, -65f))
            move()
            up(0)
            up(1)
        }
        rule.runOnIdle {
            assertTrue(sent.isNotEmpty())
            assertTrue(sent.all { it["type"].asString == "wheel" })
            assertTrue(sent.all { it["deltaY"].asFloat > 0f && it["deltaX"].asFloat == 0f })
        }
    }

    @Test fun horizontalScrollKeepsSlowStartAndIgnoresVerticalJitter() {
        surface.performTouchInput {
            down(0, center - Offset(70f, 0f))
            down(1, center + Offset(70f, 0f))
            for (step in 1..12) {
                val delta = Offset(step * 5f, step * .3f)
                updatePointerTo(0, center - Offset(70f, 0f) + delta)
                updatePointerTo(1, center + Offset(70f, 0f) + delta)
                move()
            }
            up(1)
            up(0)
        }
        rule.runOnIdle {
            assertTrue(sent.isNotEmpty())
            assertTrue(sent.all { it["type"].asString == "wheel" && it["deltaY"].asFloat == 0f })
            val total = sent.sumOf { it["deltaX"].asDouble }
            assertEquals(-120.0 / rule.density.density, total, 1.0)
            assertEquals(1f, viewport.zoom)
        }
    }

    @Test fun slowSingleFingerPanKeepsTheInitialTravelWithoutRemoteEvents() {
        rule.runOnIdle { viewport = viewport.centerZoom(3f) }
        surface.performTouchInput {
            down(center)
            repeat(50) { moveBy(Offset(2f, 0f)) }
            up()
        }
        rule.runOnIdle {
            assertEquals(100f, viewport.dx, .01f)
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun longPressIsRightClickAndReleases() {
        surface.performTouchInput { down(center); advanceEventTime(900); up() }
        rule.runOnIdle {
            assertEquals(listOf(true, false), sent.map { it["pressed"].asBoolean })
            assertTrue(sent.all { it["button"].asString == "right" })
        }
    }

    @Test fun doubleTapDragStopsOnLift() {
        surface.performTouchInput {
            click(center)
            advanceEventTime(75)
            down(center)
            moveTo(center + Offset(90f, 0f))
            up()
        }
        rule.runOnIdle {
            val clicks = sent.filter { it["type"].asString == "pointer-button" }
            assertEquals(listOf(true, false, true, false), clicks.map { it["pressed"].asBoolean })
            assertTrue(clicks.last()["x"].asFloat > .5f)
        }
    }

    @Test fun blackBarDoesNotProduceInput() {
        surface.performTouchInput { click(Offset(center.x, 2f)) }
        rule.runOnIdle { assertTrue(sent.isEmpty()) }
    }

    @Test fun pinchStartingOnBorderStillZoomsWithoutRemoteEvents() {
        surface.performTouchInput {
            down(0, Offset(center.x, 20f))
            down(1, center)
            updatePointerTo(1, center + Offset(0f, 170f))
            move()
            up(1)
            up(0)
        }
        rule.runOnIdle {
            assertTrue(viewport.zoom > 1f)
            val center = requireNotNull(viewport.toRemote(viewport.width / 2f, viewport.height / 2f))
            assertEquals(.5f, center.first, .000001f)
            assertEquals(.5f, center.second, .000001f)
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun unevenPinchAndSingleFingerPanDoNotSendMouseInput() {
        surface.performTouchInput {
            down(0, center - Offset(180f, 0f))
            down(1, center - Offset(80f, 0f))
            updatePointerTo(1, center + Offset(120f, 0f))
            move()
            up(0)
            up(1)
        }
        rule.runOnIdle {
            assertEquals(3f, viewport.zoom, .01f)
            assertEquals(0f, viewport.dx, .01f)
        }
        surface.performTouchInput { down(center); moveBy(Offset(105f, 0f)); up() }
        rule.runOnIdle {
            assertTrue(viewport.dx > 0f)
            assertTrue(sent.isEmpty())
        }
    }
}
