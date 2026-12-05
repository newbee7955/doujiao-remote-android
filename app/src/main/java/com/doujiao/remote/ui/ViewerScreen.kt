package com.doujiao.remote.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.doujiao.remote.input.MouseMode
import com.doujiao.remote.input.routeGestures
import com.doujiao.remote.media.RemotePeer
import com.doujiao.remote.media.VideoProfile
import com.doujiao.remote.media.VideoTexture
import com.doujiao.remote.media.Viewport
import com.doujiao.remote.session.RemoteModel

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
    var qualityPanelOpen by remember(peer) { mutableStateOf(false) }
    BackHandler {
        when {
            qualityPanelOpen -> qualityPanelOpen = false
            model.keyboardOpen -> model.keyboard(false)
            else -> confirmExit = true
        }
    }
    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("断开本次协助？", fontWeight = FontWeight.Bold) },
        text = { Text("断开后可随时从设备列表重新连接。") },
        confirmButton = {
            Button(
                onClick = model::disconnect,
                colors = ButtonDefaults.buttonColors(containerColor = AuroraColors.Danger, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp)
            ) { Text("确认断开") }
        },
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

    Column(
        Modifier
            .fillMaxSize()
            .background(AuroraColors.ViewerCanvas)
            .safeDrawingPadding()
            .imePadding()
    ) {
        // Sleek translucent floating HUD bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(999.dp),
                color = AuroraColors.ViewerHudBg,
                border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val dotColor = when {
                        !model.ready -> AuroraColors.Warning
                        model.route.contains("TURN") -> AuroraColors.Warning
                        else -> AuroraColors.ViewerAccent
                    }
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                !model.controlling -> "仅查看"
                                sender == null -> "等待控制就绪"
                                else -> "键鼠控制"
                            },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        if (model.route.isNotBlank()) {
                            Text(
                                model.route,
                                color = Color(0xFFB6EFE6),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Surface(
                onClick = { qualityPanelOpen = !qualityPanelOpen },
                shape = RoundedCornerShape(999.dp),
                color = if (qualityPanelOpen) AuroraColors.ViewerAccent.copy(alpha = 0.22f) else AuroraColors.ViewerHudBg,
                border = BorderStroke(
                    1.dp,
                    if (qualityPanelOpen) AuroraColors.ViewerAccent else AuroraColors.ViewerHudBorder
                )
            ) {
                Text(
                    if (model.profileSwitching) "切换中…" else "${model.videoProfile.label}·${model.videoFps}",
                    Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                    color = if (qualityPanelOpen) Color(0xFFB6EFE6) else Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            Surface(
                onClick = { viewState.update(fit) },
                shape = RoundedCornerShape(999.dp),
                color = AuroraColors.ViewerHudBg,
                border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
            ) {
                Text(
                    "复位",
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            Surface(
                onClick = model::disconnect,
                shape = RoundedCornerShape(999.dp),
                color = AuroraColors.ViewerDanger
            ) {
                Text(
                    "断开",
                    Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (qualityPanelOpen) {
            ViewerQualityPanel(
                profile = model.videoProfile,
                fps = model.videoFps,
                switching = model.profileSwitching,
                onSelect = { nextProfile, nextFps ->
                    model.setVideoQuality(nextProfile, nextFps)
                },
                onClose = { qualityPanelOpen = false }
            )
        }

        // Edge-to-edge desktop canvas
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black)
                .clipToBounds()
                .onSizeChanged { area = it }
                .pointerInput(viewState, fit, sender, mode) {
                    routeGestures(
                        sender,
                        if (sender == null) MouseMode.DIRECT else mode,
                        { viewState.current },
                        viewState::update,
                        { viewState.current.visible(cursor) },
                        { cursor = it }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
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
                val pos = Offset(
                    viewport.left + viewport.renderedWidth * visible.first,
                    viewport.top + viewport.renderedHeight * visible.second
                )
                drawCircle(Color.Black.copy(alpha = 0.75f), 8.dp.toPx(), pos, style = Stroke(4.dp.toPx()))
                drawCircle(AuroraColors.ViewerAccent, 8.dp.toPx(), pos, style = Stroke(2.2.dp.toPx()))
            }
            if (!model.ready) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = AuroraColors.ViewerHudBg,
                    border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
                ) {
                    Column(
                        Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = AuroraColors.ViewerAccent,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(32.dp)
                        )
                        Text("等待电脑画面…", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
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

@Composable
private fun ViewerQualityPanel(
    profile: VideoProfile,
    fps: Int,
    switching: Boolean,
    onSelect: (VideoProfile, Int) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = AuroraColors.ViewerHudBg,
        border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (switching) "正在应用画质设置…" else "画质与帧率",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    onClick = onClose,
                    shape = RoundedCornerShape(999.dp),
                    color = Color.White.copy(alpha = 0.08f)
                ) {
                    Text(
                        "收起",
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoProfile.entries.forEach { option ->
                    val selected = option == profile
                    Surface(
                        onClick = { onSelect(option, fps) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) AuroraColors.ViewerAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
                        border = BorderStroke(
                            1.dp,
                            if (selected) AuroraColors.ViewerAccent else Color.White.copy(alpha = 0.12f)
                        )
                    ) {
                        Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                option.label,
                                color = if (selected) Color(0xFFB6EFE6) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VideoProfile.ALLOWED_FPS.forEach { option ->
                    val selected = option == fps
                    Surface(
                        onClick = { onSelect(profile, option) },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) AuroraColors.ViewerAccent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
                        border = BorderStroke(
                            1.dp,
                            if (selected) AuroraColors.ViewerAccent else Color.White.copy(alpha = 0.12f)
                        )
                    ) {
                        Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "${option} fps",
                                color = if (selected) Color(0xFFB6EFE6) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}
