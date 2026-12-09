package com.familyguard.child.router

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Router section palette: a modern dark "network tool" look, always dark (like most network apps). */
object RC {
    val bg = Color(0xFF0B1220)
    val surface = Color(0xFF131C2E)
    val surface2 = Color(0xFF1B2740)
    val line = Color(0xFF26324A)
    val text = Color(0xFFE8EEF8)
    val muted = Color(0xFF8C9BB5)
    val cyan = Color(0xFF22D3EE)
    val blue = Color(0xFF3B82F6)
    val violet = Color(0xFF8B5CF6)
    val green = Color(0xFF22C55E)
    val amber = Color(0xFFF59E0B)
    val red = Color(0xFFEF4444)
    val accent = Brush.linearGradient(listOf(cyan, blue))
}

/** Material Design icon paths (Apache 2.0), built once. */
object FgIcons {
    private fun icon(name: String, path: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.White)).build()

    const val WIFI = "M1,9l2,2c4.97,-4.97 13.03,-4.97 18,0l2,-2C16.93,2.93 7.08,2.93 1,9zM9,17l3,3 3,-3c-1.65,-1.66 -4.34,-1.66 -6,0zM5,13l2,2c2.76,-2.76 7.24,-2.76 10,0l2,-2C15.14,9.14 8.87,9.14 5,13z"
    const val SPEED = "M20.38,8.57l-1.23,1.85a8,8 0,0 1,-0.22 7.58H5.07A8,8 0,0 1,15.58 6.85l1.85,-1.23A10,10 0,0 0,3.35 19a2,2 0,0 0,1.72 1h13.85a2,2 0,0 0,1.74 -1,10 10,0 0,0 -0.27,-10.44zM10.59,15.41a2,2 0,0 0,2.83 0l5.66,-8.49 -8.49,5.66a2,2 0,0 0,0 2.83z"
    const val DEVICES = "M4,6h18V4H4c-1.1,0 -2,0.9 -2,2v11H0v3h14v-3H4V6zM23,8h-6c-0.55,0 -1,0.45 -1,1v10c0,0.55 0.45,1 1,1h6c0.55,0 1,-0.45 1,-1V9c0,-0.55 -0.45,-1 -1,-1zM22,17h-4v-7h4v7z"
    const val POWER = "M13,3h-2v10h2V3zM17.83,5.17l-1.42,1.42C17.99,7.86 19,9.81 19,12c0,3.87 -3.13,7 -7,7s-7,-3.13 -7,-7c0,-2.19 1.01,-4.14 2.58,-5.42L6.17,5.17C4.23,6.82 3,9.26 3,12c0,4.97 4.03,9 9,9s9,-4.03 9,-9c0,-2.74 -1.23,-5.18 -3.17,-6.83z"
    const val BLOCK = "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM4,12c0,-4.42 3.58,-8 8,-8 1.85,0 3.55,0.63 4.9,1.69L5.69,16.9C4.63,15.55 4,13.85 4,12zM12,20c-1.85,0 -3.55,-0.63 -4.9,-1.69L18.31,7.1C19.37,8.45 20,10.15 20,12c0,4.42 -3.58,8 -8,8z"
    const val ROUTER = "M20.2,5.9l0.8,-0.8C19.6,3.7 17.8,3 16,3s-3.6,0.7 -5,2.1l0.8,0.8C13,4.8 14.5,4.2 16,4.2s3,0.6 4.2,1.7zM19.3,6.7c-0.9,-0.9 -2.1,-1.4 -3.3,-1.4s-2.4,0.5 -3.3,1.4l0.8,0.8c0.7,-0.7 1.6,-1 2.5,-1 0.9,0 1.8,0.3 2.5,1l0.8,-0.8zM19,13h-2V9h-2v4H5c-1.1,0 -2,0.9 -2,2v4c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2v-4c0,-1.1 -0.9,-2 -2,-2zM8,18H6v-2h2v2zM11.5,18h-2v-2h2v2zM15,18h-2v-2h2v2z"
    const val PING = "M15.9,5c-0.17,0 -0.32,0.09 -0.41,0.23l-0.07,0.15 -5.18,11.65c-0.16,0.29 -0.26,0.61 -0.26,0.96 0,1.11 0.9,2.01 2.01,2.01 0.96,0 1.77,-0.68 1.96,-1.59l0.01,-0.03L16.4,5.5c0,-0.28 -0.22,-0.5 -0.5,-0.5zM1,9l2,2c2.88,-2.88 6.79,-4.08 10.53,-3.62l1.19,-2.68C9.89,3.84 4.74,5.27 1,9zM21,11l2,-2c-1.64,-1.64 -3.55,-2.82 -5.59,-3.57l-0.53,2.82c1.5,0.62 2.9,1.53 4.12,2.75zM17,15l2,-2c-0.8,-0.8 -1.7,-1.42 -2.66,-1.89l-0.55,2.92c0.42,0.27 0.83,0.59 1.21,0.97zM5,13l2,2c1.13,-1.13 2.56,-1.79 4.03,-2l1.28,-2.88c-2.63,-0.08 -5.3,0.87 -7.31,2.88z"
    const val DATA = "M13,2.05v3.03c3.39,0.49 6,3.39 6,6.92 0,0.9 -0.18,1.75 -0.48,2.54l2.6,1.53c0.56,-1.24 0.88,-2.62 0.88,-4.07 0,-5.18 -3.95,-9.45 -9,-9.95zM12,19c-3.87,0 -7,-3.13 -7,-7 0,-3.53 2.61,-6.43 6,-6.92V2.05c-5.06,0.5 -9,4.76 -9,9.95 0,5.52 4.47,10 9.99,10 3.31,0 6.24,-1.61 8.06,-4.09l-2.6,-1.53C16.17,17.98 14.21,19 12,19z"
    const val HIDE = "M12,7c2.76,0 5,2.24 5,5 0,0.65 -0.13,1.26 -0.36,1.83l2.92,2.92c1.51,-1.26 2.7,-2.89 3.43,-4.75 -1.73,-4.39 -6,-7.5 -11,-7.5 -1.4,0 -2.74,0.25 -3.98,0.7l2.16,2.16C10.74,7.13 11.35,7 12,7zM2,4.27l2.28,2.28 0.46,0.46C3.08,8.3 1.78,10.02 1,12c1.73,4.39 6,7.5 11,7.5 1.55,0 3.03,-0.3 4.38,-0.84l0.42,0.42L19.73,22 21,20.73 3.27,3 2,4.27zM7.53,9.8l1.55,1.55c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.66 1.34,3 3,3 0.22,0 0.44,-0.03 0.65,-0.08l1.55,1.55c-0.67,0.33 -1.41,0.53 -2.2,0.53 -2.76,0 -5,-2.24 -5,-5 0,-0.79 0.2,-1.53 0.53,-2.2zM11.84,9.02l3.15,3.15 0.02,-0.16c0,-1.66 -1.34,-3 -3,-3l-0.17,0.01z"
    const val SHIELD = "M12,1L3,5v6c0,5.55 3.84,10.74 9,12 5.16,-1.26 9,-6.45 9,-12V5l-9,-4z"
    const val EYE = "M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z"
    const val KEY = "M12.65,10C11.83,7.67 9.61,6 7,6c-3.31,0 -6,2.69 -6,6s2.69,6 6,6c2.61,0 4.83,-1.67 5.65,-4H17v4h4v-4h2v-4H12.65zM7,14c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2z"
    const val DOWN = "M20,12l-1.41,-1.41L13,16.17V4h-2v12.17l-5.58,-5.59L4,12l8,8 8,-8z"
    const val UP = "M4,12l1.41,1.41L11,7.83V20h2V7.83l5.58,5.59L20,12l-8,-8 -8,8z"

    val all = mapOf("wifi" to WIFI, "speed" to SPEED, "devices" to DEVICES, "power" to POWER, "block" to BLOCK, "router" to ROUTER,
        "ping" to PING, "data" to DATA, "hide" to HIDE, "eye" to EYE, "shield" to SHIELD, "key" to KEY, "down" to DOWN, "up" to UP)

    private val cache = HashMap<String, ImageVector>()
    fun get(path: String): ImageVector = cache.getOrPut(path) { icon(path.take(8), path) }
}

@Composable
fun RIcon(path: String, tint: Color = RC.text, size: Int = 24) =
    Icon(FgIcons.get(path), contentDescription = null, tint = tint, modifier = Modifier.size(size.dp))

/** A rounded icon badge with a coloured gradient. */
@Composable
fun IconBadge(path: String, colors: List<Color>, size: Int = 48) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3.2).dp)).background(Brush.linearGradient(colors)), contentAlignment = Alignment.Center) {
        RIcon(path, Color.White, (size * 0.52).toInt())
    }
}

@Composable
fun Surface(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val base = modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(RC.surface).border(1.dp, RC.line, RoundedCornerShape(20.dp))
    Box(if (onClick != null) base.clickable(onClick = onClick) else base) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() } }
}

/** Square tool tile for the grid. */
@Composable
fun ToolTile(path: String, colors: List<Color>, title: String, modifier: Modifier = Modifier, badge: String? = null, onClick: () -> Unit) {
    Box(
        modifier.aspectRatio(1.05f).clip(RoundedCornerShape(22.dp)).background(RC.surface).border(1.dp, RC.line, RoundedCornerShape(22.dp)).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            IconBadge(path, colors, 46)
            Spacer(Modifier.height(10.dp))
            Text(title, color = RC.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
        }
        badge?.let {
            Text(it, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).clip(CircleShape).background(RC.blue).padding(horizontal = 8.dp, vertical = 2.dp))
        }
    }
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick, enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, disabledContainerColor = RC.surface2),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(56.dp).background(if (enabled) RC.accent else Brush.linearGradient(listOf(RC.surface2, RC.surface2))), contentAlignment = Alignment.Center) {
            Text(text, color = if (enabled) Color(0xFF041019) else RC.muted, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Small status pill. */
@Composable
fun Pill(text: String, color: Color) {
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp))
}

/** Result / error banner shown inside the screen. */
@Composable
fun Banner(text: String, ok: Boolean) {
    val c = if (ok) RC.green else RC.red
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.copy(alpha = 0.14f)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "!", color = c, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(26.dp))
        Text(text, color = RC.text, fontSize = 15.sp, lineHeight = 21.sp)
    }
}

/** Animated speed gauge (0 … scale Mbps). */
@Composable
fun SpeedGauge(value: Double, label: String, unit: String = "Mbps") {
    val scale = listOf(10.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1000.0).firstOrNull { value <= it * 0.95 } ?: 1000.0
    val fraction by animateFloatAsState((value / scale).toFloat().coerceIn(0f, 1f), tween(450, easing = FastOutSlowInEasing), label = "gauge")
    val shown by animateFloatAsState(value.toFloat(), tween(450), label = "num")
    Box(Modifier.fillMaxWidth().aspectRatio(1.25f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(18.dp)) {
            val stroke = size.minDimension * 0.075f
            val arc = Size(size.width - stroke, size.height - stroke)
            val tl = Offset(stroke / 2, stroke / 2)
            drawArc(RC.surface2, 150f, 240f, false, tl, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(Brush.sweepGradient(listOf(RC.cyan, RC.blue, RC.violet, RC.cyan)), 150f, 240f * fraction, false, tl, arc, style = Stroke(stroke, cap = StrokeCap.Round))
            // Needle dot at the end of the arc.
            val angle = Math.toRadians((150 + 240 * fraction).toDouble())
            val r = (size.minDimension - stroke) / 2
            drawCircle(Color.White, stroke * 0.42f, Offset(center.x + (r * kotlin.math.cos(angle)).toFloat(), center.y + (r * kotlin.math.sin(angle)).toFloat()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(Speed.format(shown.toDouble()), color = RC.text, fontSize = 56.sp, fontWeight = FontWeight.Bold)
            Text(unit, color = RC.muted, fontSize = 15.sp)
            Spacer(Modifier.height(6.dp))
            Text(label, color = RC.cyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** Simple brand-coloured marks for the ping list (drawn, not the companies' logo files). */
@Composable
fun BrandMark(id: String, size: Int = 44) {
    val (bg, fg) = when (id) {
        "facebook" -> Brush.linearGradient(listOf(Color(0xFF1877F2), Color(0xFF0C5DD6))) to "f"
        "youtube" -> Brush.linearGradient(listOf(Color(0xFFFF0033), Color(0xFFCC0000))) to "▶"
        "messenger" -> Brush.linearGradient(listOf(Color(0xFF00B2FF), Color(0xFF7A3CFF), Color(0xFFFF4D8D))) to "m"
        "pubg" -> Brush.linearGradient(listOf(Color(0xFFF2A900), Color(0xFFB37400))) to "PUBG"
        else -> RC.accent to "•"
    }
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3.4).dp)).background(bg), contentAlignment = Alignment.Center) {
        Text(fg, color = Color.White, fontWeight = FontWeight.Black, fontSize = if (fg.length > 2) (size * 0.24).sp else (size * 0.5).sp)
    }
}

/** A tiny vertical "signal bars" indicator for a latency result. */
@Composable
fun SignalBars(quality: LatencyStats.Quality?) {
    val n = when (quality) { LatencyStats.Quality.GOOD -> 4; LatencyStats.Quality.OK -> 3; LatencyStats.Quality.WEAK -> 2; LatencyStats.Quality.BAD -> 0; null -> 0 }
    val c = when (quality) { LatencyStats.Quality.GOOD, LatencyStats.Quality.OK -> RC.green; LatencyStats.Quality.WEAK -> RC.amber; else -> RC.red }
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        (1..4).forEach { i -> Box(Modifier.width(5.dp).height((6 + i * 4).dp).clip(RoundedCornerShape(2.dp)).background(if (i <= n) c else RC.surface2)) }
    }
}

@Suppress("unused")
private fun unusedPath() = Path()
