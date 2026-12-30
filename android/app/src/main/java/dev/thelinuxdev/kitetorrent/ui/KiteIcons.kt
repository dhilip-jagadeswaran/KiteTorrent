package dev.thelinuxdev.kitetorrent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Exact Stitch header diamond Kite SVG (24x24 viewBox, no tail). */
@Composable
fun KiteHeaderMark(
    color: Color = KiteTheme.palette.onPrimaryContainer,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 24f
        val sy = this.size.height / 24f
        val sw = 2f * sx
        val kite = Path().apply {
            moveTo(12f * sx, 2f * sy)
            lineTo(4.5f * sx, 10.5f * sy)
            lineTo(12f * sx, 22f * sy)
            lineTo(19.5f * sx, 10.5f * sy)
            close()
        }
        drawPath(kite, color = color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(12f * sx, 2f * sy), Offset(12f * sx, 22f * sy), sw, StrokeCap.Round)
        drawLine(color, Offset(4.5f * sx, 10.5f * sy), Offset(19.5f * sx, 10.5f * sy), sw, StrokeCap.Round)
    }
}

/** Exact Stitch hero Kite SVG emblem (48x48 viewBox with soft fill and curved tail). */
@Composable
fun KiteLogoMark(
    color: Color = KiteTheme.palette.primary,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 48f
        val sy = this.size.height / 48f
        val sw = 2.2f * sx
        val kite = Path().apply {
            moveTo(24f * sx, 5f * sy)
            lineTo(9f * sx, 20.5f * sy)
            lineTo(24f * sx, 41f * sy)
            lineTo(39f * sx, 20.5f * sy)
            close()
        }
        drawPath(kite, color = color.copy(alpha = 0.10f))
        drawPath(kite, color = color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(24f * sx, 5f * sy), Offset(24f * sx, 41f * sy), sw, StrokeCap.Round)
        drawLine(color, Offset(9f * sx, 20.5f * sy), Offset(39f * sx, 20.5f * sy), sw, StrokeCap.Round)
        val tail = Path().apply {
            moveTo(24f * sx, 41f * sy)
            cubicTo(24f * sx, 44f * sy, 26.5f * sx, 45.5f * sy, 29f * sx, 45.5f * sy)
        }
        drawPath(tail, color, style = Stroke(sw, cap = StrokeCap.Round))
    }
}

@Composable
fun PauseIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.22f
        val barH = h * 0.62f
        val top = (h - barH) / 2f
        val r = CornerRadius(w * 0.06f, w * 0.06f)
        drawRoundRect(color, Offset(w * 0.20f, top), Size(barW, barH), r)
        drawRoundRect(color, Offset(w * 0.58f, top), Size(barW, barH), r)
    }
}

@Composable
fun PlayIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.28f, h * 0.19f)
            lineTo(w * 0.82f, h * 0.50f)
            lineTo(w * 0.28f, h * 0.81f)
            close()
        }
        drawPath(p, color = color)
    }
}

@Composable
fun DownloadArrowIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        drawLine(color, Offset(w * 0.5f, h * 0.16f), Offset(w * 0.5f, h * 0.66f), sw, StrokeCap.Round)
        val chev = Path().apply {
            moveTo(w * 0.27f, h * 0.45f)
            lineTo(w * 0.50f, h * 0.68f)
            lineTo(w * 0.73f, h * 0.45f)
        }
        drawPath(chev, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.20f, h * 0.85f), Offset(w * 0.80f, h * 0.85f), sw, StrokeCap.Round)
    }
}

@Composable
fun FolderIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.12f, h * 0.25f)
            lineTo(w * 0.39f, h * 0.25f)
            lineTo(w * 0.49f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.79f)
            lineTo(w * 0.12f, h * 0.79f)
            close()
        }
        drawPath(p, color, style = Stroke(w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun UploadFileGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val doc = Path().apply {
            moveTo(w * 0.22f, h * 0.12f)
            lineTo(w * 0.60f, h * 0.12f)
            lineTo(w * 0.80f, h * 0.32f)
            lineTo(w * 0.80f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.88f)
            close()
        }
        drawPath(doc, color, style = Stroke(sw, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.51f, h * 0.72f), Offset(w * 0.51f, h * 0.44f), sw, StrokeCap.Round)
        val up = Path().apply {
            moveTo(w * 0.37f, h * 0.57f)
            lineTo(w * 0.51f, h * 0.43f)
            lineTo(w * 0.65f, h * 0.57f)
        }
        drawPath(up, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun MovieGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        drawRoundRect(color, Offset(w * 0.12f, h * 0.20f), Size(w * 0.76f, h * 0.62f), CornerRadius(w * 0.10f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.12f, h * 0.42f), Offset(w * 0.88f, h * 0.42f), sw)
        drawLine(color, Offset(w * 0.30f, h * 0.20f), Offset(w * 0.42f, h * 0.42f), sw)
        drawLine(color, Offset(w * 0.54f, h * 0.20f), Offset(w * 0.66f, h * 0.42f), sw)
    }
}

@Composable
fun ArchiveZipGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val p = Path().apply {
            moveTo(w * 0.12f, h * 0.25f)
            lineTo(w * 0.39f, h * 0.25f)
            lineTo(w * 0.49f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.38f)
            lineTo(w * 0.88f, h * 0.79f)
            lineTo(w * 0.12f, h * 0.79f)
            close()
        }
        drawPath(p, color, style = Stroke(sw, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.58f, h * 0.38f), Offset(w * 0.58f, h * 0.79f), sw * 0.9f, StrokeCap.Round)
        drawRect(color, Offset(w * 0.60f, h * 0.48f), Size(w * 0.09f, h * 0.07f))
        drawRect(color, Offset(w * 0.49f, h * 0.59f), Size(w * 0.09f, h * 0.07f))
    }
}

@Composable
fun DocumentGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val doc = Path().apply {
            moveTo(w * 0.22f, h * 0.12f)
            lineTo(w * 0.62f, h * 0.12f)
            lineTo(w * 0.80f, h * 0.30f)
            lineTo(w * 0.80f, h * 0.88f)
            lineTo(w * 0.22f, h * 0.88f)
            close()
        }
        drawPath(doc, color, style = Stroke(sw, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.35f, h * 0.50f), Offset(w * 0.67f, h * 0.50f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.35f, h * 0.66f), Offset(w * 0.67f, h * 0.66f), sw, StrokeCap.Round)
    }
}

@Composable
fun OpenInNewGlyph(color: Color, size: Dp = 15.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        val box = Path().apply {
            moveTo(w * 0.52f, h * 0.20f)
            lineTo(w * 0.18f, h * 0.20f)
            lineTo(w * 0.18f, h * 0.82f)
            lineTo(w * 0.80f, h * 0.82f)
            lineTo(w * 0.80f, h * 0.48f)
        }
        drawPath(box, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.48f, h * 0.52f), Offset(w * 0.84f, h * 0.16f), sw, StrokeCap.Round)
        val arr = Path().apply {
            moveTo(w * 0.62f, h * 0.16f)
            lineTo(w * 0.84f, h * 0.16f)
            lineTo(w * 0.84f, h * 0.38f)
        }
        drawPath(arr, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun PaletteGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val outer = Path().apply {
            moveTo(w * 0.50f, h * 0.12f)
            cubicTo(w * 0.20f, h * 0.12f, w * 0.10f, h * 0.38f, w * 0.14f, h * 0.62f)
            cubicTo(w * 0.20f, h * 0.84f, w * 0.44f, h * 0.88f, w * 0.54f, h * 0.82f)
            cubicTo(w * 0.62f, h * 0.78f, w * 0.58f, h * 0.66f, w * 0.68f, h * 0.62f)
            cubicTo(w * 0.84f, h * 0.58f, w * 0.90f, h * 0.46f, w * 0.86f, h * 0.32f)
            cubicTo(w * 0.82f, h * 0.18f, w * 0.66f, h * 0.12f, w * 0.50f, h * 0.12f)
            close()
        }
        drawPath(outer, color, style = Stroke(sw, join = StrokeJoin.Round))
        drawCircle(color, w * 0.06f, Offset(w * 0.34f, h * 0.42f))
        drawCircle(color, w * 0.06f, Offset(w * 0.50f, h * 0.30f))
        drawCircle(color, w * 0.06f, Offset(w * 0.68f, h * 0.36f))
    }
}

@Composable
fun ShieldCheckIcon(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        val shield = Path().apply {
            moveTo(w * 0.50f, h * 0.10f)
            lineTo(w * 0.84f, h * 0.24f)
            lineTo(w * 0.84f, h * 0.52f)
            quadraticTo(w * 0.84f, h * 0.78f, w * 0.50f, h * 0.92f)
            quadraticTo(w * 0.16f, h * 0.78f, w * 0.16f, h * 0.52f)
            lineTo(w * 0.16f, h * 0.24f)
            close()
        }
        drawPath(shield, color, style = Stroke(sw, join = StrokeJoin.Round))
        val check = Path().apply {
            moveTo(w * 0.34f, h * 0.52f)
            lineTo(w * 0.46f, h * 0.64f)
            lineTo(w * 0.68f, h * 0.40f)
        }
        drawPath(check, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun MoonIcon(color: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val moon = Path().apply {
            moveTo(w * 0.58f, h * 0.14f)
            cubicTo(w * 0.28f, h * 0.14f, w * 0.14f, h * 0.42f, w * 0.20f, h * 0.64f)
            cubicTo(w * 0.28f, h * 0.90f, w * 0.62f, h * 0.94f, w * 0.82f, h * 0.72f)
            cubicTo(w * 0.52f, h * 0.76f, w * 0.36f, h * 0.52f, w * 0.58f, h * 0.14f)
            close()
        }
        drawPath(moon, color, style = Stroke(w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun SunIcon(color: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val c = Offset(size.toPx() / 2f, size.toPx() / 2f)
        val r = size.toPx() * 0.22f
        val sw = size.toPx() * 0.08f
        drawCircle(color, r, c, style = Stroke(sw))
        val dirs = listOf(
            Offset(0f, -1f), Offset(0f, 1f), Offset(-1f, 0f), Offset(1f, 0f),
            Offset(-0.7f, -0.7f), Offset(0.7f, -0.7f), Offset(-0.7f, 0.7f), Offset(0.7f, 0.7f)
        )
        val inner = size.toPx() * 0.34f
        val outer = size.toPx() * 0.44f
        dirs.forEach { d ->
            drawLine(color, c + d * inner, c + d * outer, sw, StrokeCap.Round)
        }
    }
}

@Composable
fun SearchGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val sw = w * 0.095f
        drawCircle(color, w * 0.29f, Offset(w * 0.43f, w * 0.43f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.65f, w * 0.65f), Offset(w * 0.88f, w * 0.88f), sw, StrokeCap.Round)
    }
}

@Composable
fun SortGlyph(color: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.10f
        drawLine(color, Offset(w * 0.30f, h * 0.20f), Offset(w * 0.30f, h * 0.80f), sw, StrokeCap.Round)
        val up = Path().apply {
            moveTo(w * 0.14f, h * 0.38f); lineTo(w * 0.30f, h * 0.20f); lineTo(w * 0.46f, h * 0.38f)
        }
        drawPath(up, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.70f, h * 0.20f), Offset(w * 0.70f, h * 0.80f), sw, StrokeCap.Round)
        val dn = Path().apply {
            moveTo(w * 0.54f, h * 0.62f); lineTo(w * 0.70f, h * 0.80f); lineTo(w * 0.86f, h * 0.62f)
        }
        drawPath(dn, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun ShareGlyph(color: Color, size: Dp = 15.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        val left = Offset(w * 0.24f, h * 0.50f)
        val top = Offset(w * 0.74f, h * 0.22f)
        val bot = Offset(w * 0.74f, h * 0.78f)
        drawLine(color, left, top, sw)
        drawLine(color, left, bot, sw)
        drawCircle(color, w * 0.11f, left)
        drawCircle(color, w * 0.11f, top)
        drawCircle(color, w * 0.11f, bot)
    }
}

@Composable
fun LinkGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        drawRoundRect(color, Offset(w * 0.10f, h * 0.34f), Size(w * 0.44f, h * 0.32f), CornerRadius(w * 0.16f), style = Stroke(sw))
        drawRoundRect(color, Offset(w * 0.46f, h * 0.34f), Size(w * 0.44f, h * 0.32f), CornerRadius(w * 0.16f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.36f, h * 0.50f), Offset(w * 0.64f, h * 0.50f), sw, StrokeCap.Round)
    }
}

@Composable
fun WifiGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.09f
        drawArc(color, 225f, 90f, false, Offset(w * 0.08f, h * 0.20f), Size(w * 0.84f, h * 0.84f), style = Stroke(sw, cap = StrokeCap.Round))
        drawArc(color, 225f, 90f, false, Offset(w * 0.26f, h * 0.40f), Size(w * 0.48f, h * 0.48f), style = Stroke(sw, cap = StrokeCap.Round))
        drawCircle(color, w * 0.07f, Offset(w * 0.50f, h * 0.78f))
    }
}

@Composable
fun BatteryGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        drawRoundRect(color, Offset(w * 0.28f, h * 0.22f), Size(w * 0.44f, h * 0.66f), CornerRadius(w * 0.08f), style = Stroke(sw))
        drawRoundRect(color, Offset(w * 0.40f, h * 0.11f), Size(w * 0.20f, h * 0.10f), CornerRadius(w * 0.03f))
    }
}

@Composable
fun StatsPanelGlyph(color: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.085f
        drawRoundRect(color, Offset(w * 0.12f, h * 0.18f), Size(w * 0.76f, h * 0.64f), CornerRadius(w * 0.10f), style = Stroke(sw))
        drawLine(color, Offset(w * 0.54f, h * 0.18f), Offset(w * 0.54f, h * 0.82f), sw)
        drawLine(color, Offset(w * 0.64f, h * 0.40f), Offset(w * 0.78f, h * 0.40f), sw * 0.85f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.64f, h * 0.56f), Offset(w * 0.78f, h * 0.56f), sw * 0.85f, StrokeCap.Round)
    }
}

@Composable
fun ExpandGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        // Top-right arrow
        drawLine(color, Offset(w * 0.56f, h * 0.44f), Offset(w * 0.82f, h * 0.18f), sw, StrokeCap.Round)
        drawPath(Path().apply {
            moveTo(w * 0.60f, h * 0.18f); lineTo(w * 0.82f, h * 0.18f); lineTo(w * 0.82f, h * 0.40f)
        }, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Bottom-left arrow
        drawLine(color, Offset(w * 0.44f, h * 0.56f), Offset(w * 0.18f, h * 0.82f), sw, StrokeCap.Round)
        drawPath(Path().apply {
            moveTo(w * 0.18f, h * 0.60f); lineTo(w * 0.18f, h * 0.82f); lineTo(w * 0.40f, h * 0.82f)
        }, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun CollapseSplitGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        // Inward top-right
        drawLine(color, Offset(w * 0.82f, h * 0.18f), Offset(w * 0.56f, h * 0.44f), sw, StrokeCap.Round)
        drawPath(Path().apply {
            moveTo(w * 0.78f, h * 0.44f); lineTo(w * 0.56f, h * 0.44f); lineTo(w * 0.56f, h * 0.22f)
        }, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        // Inward bottom-left
        drawLine(color, Offset(w * 0.18f, h * 0.82f), Offset(w * 0.44f, h * 0.56f), sw, StrokeCap.Round)
        drawPath(Path().apply {
            moveTo(w * 0.22f, h * 0.56f); lineTo(w * 0.44f, h * 0.56f); lineTo(w * 0.44f, h * 0.78f)
        }, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun CloseGlyph(color: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.095f
        drawLine(color, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), sw, StrokeCap.Round)
        drawLine(color, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), sw, StrokeCap.Round)
    }
}
