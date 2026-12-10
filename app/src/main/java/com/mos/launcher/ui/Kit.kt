@file:OptIn(ExperimentalFoundationApi::class)

package com.mos.launcher.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.mos.launcher.Store
import com.mos.launcher.Sys

val Bg = Color(0xFF000000)
val TileC = Color(0xFF141414)
val Raised = Color(0xFF262626)
val Muted = Color(0xFF8F8F8F)
val Hair = Color(0xFF242424)
val Edge = Color(0xFF2E2E2E)
val Gap = 6.dp
private val SolidShape = RoundedCornerShape(4.dp)
private val GlassTile = RoundedCornerShape(20.dp)
private val GlassSmall = RoundedCornerShape(14.dp)

/** Tile corners: 20dp in the glass theme, 4dp in the solid one. */
val Shape: androidx.compose.ui.graphics.Shape get() = if (Store.glass) GlassTile else SolidShape
/** Buttons, chips, fields and app tiles: 14dp in glass, 4dp in solid. */
val SmallShape: androidx.compose.ui.graphics.Shape get() = if (Store.glass) GlassSmall else SolidShape

// Liquid glass on pure black: a faint white wash that is brighter at the top left, and a rim
// that is bright along the top edge and fades down the sides (the specular highlight).
// Plain gradients, no live blur, so it costs no more to draw than the solid look.
private val GlassWash = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.15f), 0.45f to Color.White.copy(alpha = 0.05f), 1f to Color.White.copy(alpha = 0.08f),
    start = Offset(0f, 0f), end = Offset(600f, 1100f),
)
private val GlassRaised = SolidColor(Color.White.copy(alpha = 0.12f))
private val GlassRim = Brush.verticalGradient(
    0f to Color.White.copy(alpha = 0.34f), 0.18f to Color.White.copy(alpha = 0.12f), 1f to Color.White.copy(alpha = 0.06f),
)

/**
 * The background of a tile or button in the current theme. In glass, the two greys ([TileC] and
 * [Raised]) become frosted glass with a lit rim; any other colour (accent, white, black) stays solid.
 */
fun Modifier.surface(bg: Color = TileC, shape: androidx.compose.ui.graphics.Shape = Shape): Modifier = when {
    !Store.glass -> clip(shape).background(bg, shape)
    bg == TileC -> clip(shape).background(GlassWash, shape).border(1.dp, GlassRim, shape)
    bg == Raised -> clip(shape).background(GlassRaised, shape).border(1.dp, GlassRim, shape)
    else -> clip(shape).background(bg, shape)
}

fun accent() = Color(Store.accent)

private val Gray = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** Line icons drawn from 24×24 SVG path data, as in the mockup. */
object P {
    const val LOCK = "M6 11h12a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-6a2 2 0 0 1 2-2zM8 11V7a4 4 0 0 1 8 0v4"
    const val PLUS = "M12 5v14M5 12h14"
    const val FOLDER = "M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"
    const val FOLDER_PLUS = "M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2zM12 11v6M9 14h6"
    const val CHEVRON = "M9 6l6 6-6 6"
    const val CHECK = "M5 12l5 5L20 7"
    const val BOLT = "M13 2.5L4.5 14H11l-1 7.5L18.5 10H12z"
    const val PLAY = "M8 5.5v13l10.5-6.5z"
    const val PAUSE = "M9 5.5v13M15 5.5v13"
    const val PREV = "M18.5 5.5L9 12l9.5 6.5zM5.5 5.5v13"
    const val NEXT = "M5.5 5.5L15 12l-9.5 6.5zM18.5 5.5v13"
}

@Composable
fun Ico(path: String, size: Dp, color: Color, stroke: Float = 1.8f, modifier: Modifier = Modifier) {
    val v = remember(path, stroke) {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path),
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ).build()
    }
    Image(rememberVectorPainter(v), null, modifier.size(size), colorFilter = ColorFilter.tint(color))
}

@Composable
fun AppIcon(pkg: String, size: Dp, alpha: Float = 1f) {
    val ctx = LocalContext.current
    val bmp = remember(pkg) { Sys.icon(ctx, pkg) }
    if (bmp != null) {
        Image(bmp, null, Modifier.size(size), alpha = alpha, colorFilter = if (Store.mono) Gray else null)
    }
}

@Composable
fun Txt(
    text: String,
    size: TextUnit = 14.sp,
    color: Color = Color.White,
    weight: FontWeight = FontWeight.Normal,
    num: Boolean = false,
    modifier: Modifier = Modifier,
    lines: Int = Int.MAX_VALUE,
    spacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    strike: Boolean = false,
) = Text(
    text, modifier, color = color, fontSize = size, fontWeight = weight, letterSpacing = spacing,
    lineHeight = lineHeight, maxLines = lines, overflow = TextOverflow.Ellipsis,
    textDecoration = if (strike) TextDecoration.LineThrough else null,
    style = if (num) TextStyle(fontFeatureSettings = "tnum") else TextStyle.Default,
)

/** The small uppercase grey label used on every tile. */
@Composable
fun Lbl(text: String, color: Color = Muted, modifier: Modifier = Modifier) =
    Txt(text.uppercase(), 11.sp, color, spacing = 0.9.sp, modifier = modifier, lines = 1)

fun Modifier.press(onClick: (() -> Unit)?, onLong: (() -> Unit)? = null): Modifier =
    if (onClick == null && onLong == null) this
    else this.combinedClickable(onClick = onClick ?: {}, onLongClick = onLong)

@Composable
fun Tile(
    modifier: Modifier = Modifier,
    bg: Color = TileC,
    onClick: (() -> Unit)? = null,
    onLong: (() -> Unit)? = null,
    pad: Dp = 14.dp,
    arrangement: Arrangement.Vertical = Arrangement.SpaceBetween,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.surface(bg).press(onClick, onLong).padding(pad),
    verticalArrangement = arrangement,
    content = content,
)

/** A flat button: a filled rectangle with centred text. */
@Composable
fun Btn(
    text: String,
    modifier: Modifier = Modifier,
    bg: Color = Raised,
    fg: Color = Color.White,
    height: Dp = 48.dp,
    weight: FontWeight = FontWeight.Medium,
    size: TextUnit = 14.sp,
    enabled: Boolean = true,
    onClick: () -> Unit,
) = Box(
    modifier.height(height).surface(bg, SmallShape).let { if (enabled) it.press(onClick) else it }
        .padding(horizontal = 10.dp),
    contentAlignment = Alignment.Center,
) { Txt(text, size, fg, weight, lines = 1) }

/** Lays items out in rows of [cols] equal tiles with 6dp gaps. */
@Composable
fun <T> Grid(items: List<T>, cols: Int = 4, cell: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Gap)) {
        items.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Gap)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    bg: Color = Bg,
    border: Color = Edge,
    height: Dp = 44.dp,
    size: TextUnit = 14.sp,
    keyboard: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    onDone: (() -> Unit)? = null,
    password: Boolean = false,
) = BasicTextField(
    value = value,
    onValueChange = onChange,
    modifier = modifier.height(height).clip(SmallShape).background(bg).border(1.dp, border, SmallShape),
    singleLine = true,
    textStyle = TextStyle(color = Color.White, fontSize = size),
    cursorBrush = SolidColor(accent()),
    keyboardOptions = keyboard,
    keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
    visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    decorationBox = { inner ->
        Box(Modifier.fillMaxSize().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Txt(placeholder, size, Muted, lines = 1)
            inner()
        }
    },
)

/** A dark sheet in the launcher's style. */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(onDismissRequest = onDismiss) {
    Column(
        // Over the dimmed launcher a translucent sheet would be murky, so glass sheets get a solid base.
        Modifier.fillMaxWidth().clip(Shape).background(Color(0xFF0E0E0E)).surface().let { if (Store.glass) it else it.border(1.dp, Edge, Shape) }
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

fun fmt(sec: Long): String {
    val s = maxOf(0, sec)
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, s % 60) else "%02d:%02d".format(m, s % 60)
}

fun countdown(end: Long, now: Long) = fmt((end - now + 999) / 1000)
