package com.doujiao.remote.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.doujiao.remote.media.RemotePeer
import com.doujiao.remote.input.MouseMode
import com.doujiao.remote.input.routeGestures
import com.doujiao.remote.media.Viewport
import com.doujiao.remote.session.RemoteModel
import org.webrtc.SurfaceViewRenderer
import kotlin.math.roundToInt

@Composable
fun ViewerScreen(model: RemoteModel, peer: RemotePeer) {
    BackHandler { model.disconnect() }
    val root = LocalView.current
    DisposableEffect(root) {
        val window = (root.context as Activity).window
        root.keepScreenOn = true
        val bars = WindowCompat.getInsetsController(window, root)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            root.keepScreenOn = false
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    var area by remember { mutableStateOf(IntSize.Zero) }
    val fit = remember(area, model.frame) {
        Viewport.fit(area.width, area.height, model.frame.first, model.frame.second)
    }
    var crop by remember(peer) { mutableStateOf(fit) }
    var viewport by remember(fit) { mutableStateOf(crop.refit(fit)) }
    SideEffect { if (viewport.renderedWidth > 0) crop = viewport }
    var mode by remember { mutableStateOf(MouseMode.DIRECT) }
    var cursor by remember { mutableStateOf(0.5f to 0.5f) }
    val sender = model.input?.takeIf { model.allowInput }
    val dark = Color(0xFF122220)
    Column(Modifier.fillMaxSize().background(dark).safeContentPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(when {
                    !model.controlling -> "仅查看"
                    sender == null -> "等待控制就绪"
                    else -> "键鼠控制"
                }, color = Color.White)
                if (model.route.isNotBlank()) Text(model.route, color = Color(0xFFB9EBDD),
                    style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = { viewport = fit }) { Text("复位", color = Color.White) }
            FilledTonalButton(onClick = model::disconnect,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFFA52C36), contentColor = Color.White)) {
                Text("断开")
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black).clipToBounds()
            .onSizeChanged { area = it }
            .pointerInput(fit, sender, mode) {
                if (sender != null) {
                    routeGestures(sender, mode, { viewport }, { viewport = it }, { viewport.visible(cursor) }, { cursor = it })
                } else detectTransformGestures { _, pan, zoom, _ ->
                    viewport = if (zoom == 1f) viewport.pan(pan.x, pan.y) else viewport.centerZoom(zoom)
                }
            }, contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { context -> SurfaceViewRenderer(context).also(peer::attach) },
                onRelease = peer::detach,
                modifier = Modifier.fillMaxSize().layout { measurable, constraints ->
                    val width = viewport.renderedWidth.roundToInt()
                    val height = viewport.renderedHeight.roundToInt()
                    val measured = if (width > 0 && height > 0) {
                        measurable.measure(Constraints.fixed(width, height))
                    } else measurable.measure(constraints)
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        if (width > 0 && height > 0) measured.place(viewport.left.roundToInt(), viewport.top.roundToInt())
                        else measured.place(0, 0)
                    }
                }
            )
            if (sender != null && mode == MouseMode.PAD) Canvas(Modifier.fillMaxSize()) {
                val visible = viewport.visible(cursor)
                val pos = Offset(viewport.left + viewport.renderedWidth * visible.first,
                    viewport.top + viewport.renderedHeight * visible.second)
                drawCircle(Color.Black, 7.dp.toPx(), pos, style = Stroke(4.dp.toPx()))
                drawCircle(Color.White, 7.dp.toPx(), pos, style = Stroke(2.dp.toPx()))
            }
            if (!model.ready) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color(0xFFADF0C8))
                Text("等待电脑画面…", Modifier.padding(top = 14.dp), color = Color.White)
            }
        }
        if (sender != null) ControlBar(sender, mode, model.unicodeInput, model.keyboardOpen, model::keyboard) { mode = it }
    }
}
