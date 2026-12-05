package com.doujiao.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Scheme B (极光青白): crisp light surfaces with vibrant aurora-teal accents. */
internal object AuroraColors {
    val Bg = Color(0xFFF4F7F8)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceAlt = Color(0xFFEDF3F4)
    val Border = Color(0x180F172A)
    val BorderStrong = Color(0x280F172A)
    val TextPrimary = Color(0xFF0F172A)
    val TextMuted = Color(0xFF64748B)
    val Primary = Color(0xFF0D9488)
    val PrimaryDark = Color(0xFF0F766E)
    val PrimaryContainer = Color(0xFFDFF5F2)
    val Success = Color(0xFF059669)
    val SuccessContainer = Color(0xFFDFF7EC)
    val Warning = Color(0xFFD97706)
    val WarningContainer = Color(0xFFFEF3C7)
    val Danger = Color(0xFFDC2626)
    val DangerContainer = Color(0xFFFEE2E2)

    // Immersive dark-glass HUD palette for the remote desktop viewer.
    val ViewerCanvas = Color(0xFF070B12)
    val ViewerHudBg = Color(0xE6111827)
    val ViewerHudSurface = Color(0xFF1A2233)
    val ViewerHudBorder = Color(0x26FFFFFF)
    val ViewerAccent = Color(0xFF14B8A6)
    val ViewerAccentSoft = Color(0x3314B8A6)
    val ViewerDanger = Color(0xFFE11D48)
}

internal val AuroraLightScheme = lightColorScheme(
    primary = AuroraColors.Primary,
    onPrimary = Color.White,
    primaryContainer = AuroraColors.PrimaryContainer,
    onPrimaryContainer = AuroraColors.PrimaryDark,
    secondary = Color(0xFF0F766E),
    onSecondary = Color.White,
    secondaryContainer = AuroraColors.SurfaceAlt,
    onSecondaryContainer = AuroraColors.TextPrimary,
    background = AuroraColors.Bg,
    onBackground = AuroraColors.TextPrimary,
    surface = AuroraColors.Surface,
    onSurface = AuroraColors.TextPrimary,
    surfaceVariant = AuroraColors.SurfaceAlt,
    onSurfaceVariant = AuroraColors.TextMuted,
    outline = Color(0xFFCBD5E1),
    outlineVariant = AuroraColors.Border,
    error = AuroraColors.Danger,
    onError = Color.White,
    errorContainer = AuroraColors.DangerContainer,
    onErrorContainer = Color(0xFF991B1B),
)

@Composable
internal fun AuroraCard(
    modifier: Modifier = Modifier,
    containerColor: Color = AuroraColors.Surface,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, AuroraColors.Border),
        shadowElevation = 0.5.dp
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun StatusPill(
    label: String,
    dotColor: Color,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
        Text(label, color = contentColor, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Lightweight stroke icons with zero external icon-pack dependency. */
internal object RemoteIcons {
    val Monitor: ImageVector by lazy {
        strokeIcon("Monitor") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 4f); lineTo(20f, 4f); quadTo(22f, 4f, 22f, 6f)
                lineTo(22f, 15f); quadTo(22f, 17f, 20f, 17f)
                lineTo(4f, 17f); quadTo(2f, 17f, 2f, 15f)
                lineTo(2f, 6f); quadTo(2f, 4f, 4f, 4f); close()
                moveTo(8f, 21f); lineTo(16f, 21f)
                moveTo(12f, 17f); lineTo(12f, 21f)
            }
        }
    }

    val Link: ImageVector by lazy {
        strokeIcon("Link") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(10f, 13f); lineTo(14f, 11f)
                moveTo(8f, 16f); lineTo(6f, 18f); quadTo(3.5f, 18f, 3.5f, 15.5f); lineTo(6f, 13f); lineTo(9f, 10f)
                moveTo(16f, 8f); lineTo(18f, 6f); quadTo(20.5f, 6f, 20.5f, 8.5f); lineTo(18f, 11f); lineTo(15f, 14f)
            }
        }
    }

    val Person: ImageVector by lazy {
        strokeIcon("Person") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(12f, 4f); quadTo(16f, 4f, 16f, 8f); quadTo(16f, 12f, 12f, 12f)
                quadTo(8f, 12f, 8f, 8f); quadTo(8f, 4f, 12f, 4f); close()
                moveTo(4f, 20f); quadTo(6f, 15.5f, 12f, 15.5f); quadTo(18f, 15.5f, 20f, 20f)
            }
        }
    }

    val Keyboard: ImageVector by lazy {
        strokeIcon("Keyboard") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(4f, 5f); lineTo(20f, 5f); quadTo(22f, 5f, 22f, 7f)
                lineTo(22f, 17f); quadTo(22f, 19f, 20f, 19f)
                lineTo(4f, 19f); quadTo(2f, 19f, 2f, 17f)
                lineTo(2f, 7f); quadTo(2f, 5f, 4f, 5f); close()
                moveTo(6f, 9f); lineTo(7f, 9f); moveTo(10f, 9f); lineTo(11f, 9f)
                moveTo(14f, 9f); lineTo(15f, 9f); moveTo(18f, 9f); lineTo(18.5f, 9f)
                moveTo(6f, 12.5f); lineTo(7f, 12.5f); moveTo(10f, 12.5f); lineTo(11f, 12.5f)
                moveTo(14f, 12.5f); lineTo(15f, 12.5f); moveTo(18f, 12.5f); lineTo(18.5f, 12.5f)
                moveTo(8f, 16f); lineTo(16f, 16f)
            }
        }
    }

    val Bolt: ImageVector by lazy {
        strokeIcon("Bolt") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(13f, 2f); lineTo(4f, 13.5f); lineTo(11.5f, 13.5f); lineTo(10.5f, 22f)
                lineTo(20f, 10.5f); lineTo(12.5f, 10.5f); close()
            }
        }
    }

    val Send: ImageVector by lazy {
        strokeIcon("Send") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(21f, 3f); lineTo(10f, 14f)
                moveTo(21f, 3f); lineTo(14f, 21f); lineTo(10f, 14f); lineTo(3f, 10f); close()
            }
        }
    }

    val Shield: ImageVector by lazy {
        strokeIcon("Shield") {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathFillType = PathFillType.NonZero) {
                moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 12f)
                quadTo(19f, 17.5f, 12f, 21f); quadTo(5f, 17.5f, 5f, 12f); lineTo(5f, 6f); close()
            }
        }
    }

    private fun strokeIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .apply(block)
            .build()
}
