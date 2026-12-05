package com.doujiao.remote.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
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
import com.doujiao.remote.media.VideoTexture

/** Direct manipulation on the UI thread. Only the optional cursor overlay observes crop changes. */
private class ViewerViewport(private var fit: Viewport) {
    var current by mutableStateOf(fit)
        private set
    private var video: VideoTexture? = null

    fun attach(view: VideoTexture) {
        video = view
        view.viewport = current
    }

    fun detach(view: VideoTexture) { if (video === view) video = null }

    fun resize(next: Viewport) {
        if (fit == next || next.baseWidth <= 0 || next.baseHeight <= 0) return
        fit = next
        update(current.refit(next))
    }

    fun update(next: Viewport) {
        if (next == current) return
        current = next
        video?.viewport = next
    }
}

@Composable
fun ViewerScreen(model: RemoteModel, peer: RemotePeer) {
    var confirmExit by remember(peer) { mutableStateOf(false) }
    BackHandler {
        if (model.keyboardOpen) model.keyboard(false) else confirmExit = true
    }
    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("断开本次协助？") },
        confirmButton = { TextButton(onClick = model::disconnect) { Text("确认断开") } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("继续协助") } }
    )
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
    val viewState = remember(peer) { ViewerViewport(fit) }
    SideEffect { viewState.resize(fit) }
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
            TextButton(onClick = { viewState.update(fit) }) { Text("复位", color = Color.White) }
            FilledTonalButton(onClick = model::disconnect,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFFA52C36), contentColor = Color.White)) {
                Text("断开")
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black).clipToBounds()
            .onSizeChanged { area = it }
            .pointerInput(viewState, fit, sender, mode) {
                routeGestures(sender, if (sender == null) MouseMode.DIRECT else mode,
                    { viewState.current }, viewState::update, { viewState.current.visible(cursor) }, { cursor = it })
            }, contentAlignment = Alignment.Center) {
            ValidatedVideo(model.videoAllowed, model.videoGeneration, model.ready) {
                AndroidView(
                    factory = { context -> VideoTexture(context).also { viewState.attach(it); peer.attach(it) } },
                    onRelease = { viewState.detach(it); peer.detach(it) },
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (sender != null && mode == MouseMode.PAD) Canvas(Modifier.fillMaxSize()) {
                val viewport = viewState.current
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

/** Remove the old native view while paused. A fresh surface stays covered until its first new frame. */
@Composable
internal fun ValidatedVideo(allowed: Boolean, generation: Int, ready: Boolean, render: @Composable () -> Unit) {
    if (allowed) key(generation) { render() }
    if (!allowed || !ready) Box(Modifier.fillMaxSize().background(Color.Black))
}
