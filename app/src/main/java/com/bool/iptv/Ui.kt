package com.bool.iptv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

val Bg = Color(0xFF0F1724)
val Surface1 = Color(0xFF172133)
val Surface2 = Color(0xFF21304A)
val Line = Color(0xFF2B3B58)
val TextC = Color(0xFFECF1F8)
val Muted = Color(0xFF8C9AB3)
val Tally = Color(0xFFF0503C)
val FocusC = Color(0xFFFFC857)
val PlateC = Color(0xFFE4E9F1)
val Soft = Color(0xFFC5CFDE)

@Composable
fun BoolTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Bg, surface = Surface1, surfaceVariant = Surface2, primary = TextC, onPrimary = Bg,
            onBackground = TextC, onSurface = TextC, onSurfaceVariant = Muted, outline = Line,
        ),
    ) {
        @Suppress("UNUSED_VARIABLE") val lang = I18n.code // a language change redraws everything
        CompositionLocalProvider(LocalLayoutDirection provides (if (I18n.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr), LocalContentColor provides TextC) {
            content()
        }
    }
}

private fun hue(s: String) = (s.fold(7) { a, c -> a * 31 + c.code } and 0x7fffffff) % 360

fun gradientFor(name: String): Brush {
    val h = hue(name).toFloat()
    return Brush.linearGradient(listOf(Color.hsv(h, 0.45f, 0.36f), Color.hsv((h + 50) % 360, 0.5f, 0.18f)))
}

/**
 * A card for the remote: yellow frame and a slight zoom on focus.
 * onLongClick: holding OK on the remote, the Menu key, or a long touch.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun FocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    animate: Boolean = true,
    clipContent: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused && animate) 1.05f else 1f, label = "focus")
    val keys = if (onLongClick == null) Modifier else Modifier.onPreviewKeyEvent { event ->
        when (event.key) {
            Key.Menu, Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                val press = event.nativeKeyEvent
                if (event.type == KeyEventType.KeyUp && !press.isCanceled) {
                    if (event.key == Key.Menu || press.eventTime - press.downTime >= android.view.ViewConfiguration.getLongPressTimeout()) {
                        onLongClick()
                    } else {
                        onClick()
                    }
                }
                true
            }
            else -> false
        }
    }
    Box(
        modifier
            .then(if (animate) Modifier.graphicsLayer { scaleX = scale; scaleY = scale } else Modifier)
            .then(if (clipContent) Modifier.clip(shape) else Modifier)
            .then(keys)
            .combinedClickable(interactionSource = src, indication = null, onClick = onClick, onLongClick = onLongClick),
    ) {
        content()
        // the focus frame is drawn over the content (even over video), so it is always clear where the remote is
        if (focused) Box(Modifier.matchParentSize().border(3.dp, FocusC, shape))
    }
}

@Composable
fun Pill(text: String, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusCard(onClick, modifier, RoundedCornerShape(50)) {
        Text(
            text, fontWeight = FontWeight.Bold, color = if (primary) Bg else TextC, maxLines = 1, softWrap = false,
            modifier = Modifier.background(if (primary) TextC else Surface2).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

@Composable
fun Monogram(title: String, modifier: Modifier = Modifier) {
    val letters = title.replace(Regex("[^\\p{L}\\p{N} ]"), " ").trim().split(Regex("\\s+"))
        .filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.ifEmpty { "?" }
    Box(modifier.background(Color.hsv(hue(title).toFloat(), 0.32f, 0.30f)), contentAlignment = Alignment.Center) {
        Text(letters, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

/** לוגו על משטח בהיר; אם התמונה נכשלת עוברים לכתובת הבאה ובסוף למונוגרמה. */
@Composable
fun LogoPlate(urls: List<String>, title: String, modifier: Modifier = Modifier, onEmpty: (() -> Unit)? = null) {
    var idx by remember(urls) { mutableIntStateOf(0) }
    val url = urls.getOrNull(idx)
    if (url == null && onEmpty != null) androidx.compose.runtime.LaunchedEffect(urls) { onEmpty() }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(PlateC), contentAlignment = Alignment.Center) {
        if (url != null) AsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(0.76f), onError = { idx++ },
        ) else Monogram(title, Modifier.fillMaxSize())
    }
}

@Composable
fun ProgressTrack(p: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Line)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(p.coerceIn(0f, 1f)).background(Tally))
    }
}

fun progressOf(p: Prog?, clock: Long): Float =
    if (p == null) 0f else ((clock / 1000 - p.start).toFloat() / (p.end - p.start).coerceAtLeast(1)).coerceIn(0f, 1f)

@Composable
fun SectionTitle(text: String, extra: String = "") {
    Text(
        if (extra.isEmpty()) text else "$text   $extra",
        fontWeight = FontWeight.Bold, fontSize = 17.sp,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 14.dp, bottom = 2.dp),
    )
}

/**
 * The remote's Back key, handled by the screen itself (not only through the system's back dispatcher):
 * when an element inside has focus, Compose may take the key-down, and then the system never sees a Back press.
 */
fun Modifier.onBackKey(action: () -> Unit): Modifier = this.onPreviewKeyEvent { e ->
    if (e.key != Key.Back && e.key != Key.Escape) return@onPreviewKeyEvent false
    if (e.type == KeyEventType.KeyUp) action()
    true
}
