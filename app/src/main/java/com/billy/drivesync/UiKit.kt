package com.billy.drivesync

import android.content.Context
import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

// ---------------------------------------------------------------- Brand + theme

val Mint = Color(0xFF3EE08F)
val Teal = Color(0xFF19B8D6)
val Ink = Color(0xFF04140C)
val Night = Color(0xFF0A0C0F)
val Panel = Color(0xFF161A1F)
val BrandGradient = Brush.linearGradient(listOf(Mint, Teal))

@Composable
fun DriveMusicTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Mint, onPrimary = Ink, secondary = Teal, onSecondary = Ink,
        background = Night, onBackground = Color(0xFFF3F5F7),
        surface = Night, onSurface = Color(0xFFF3F5F7),
        surfaceVariant = Color(0xFF1C2127), onSurfaceVariant = Color(0xFF8D97A3),
        surfaceContainer = Panel, surfaceContainerHigh = Color(0xFF1C2127), surfaceContainerHighest = Color(0xFF232930),
        surfaceContainerLow = Color(0xFF121519),
        secondaryContainer = Color(0xFF1E2A26), onSecondaryContainer = Mint,
        outline = Color(0x33FFFFFF), outlineVariant = Color(0x1FFFFFFF),
    )
    MaterialTheme(colorScheme = scheme) {
        // Default text/icon colour for every screen: near-white on our dark background
        // (without this, any text that doesn't set its own colour comes out black).
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}

// ---------------------------------------------------------------- Album art + colours

object Thumbs {
    private val cache = LruCache<Uri, ImageBitmap>(300)
    private val colors = LruCache<Uri, Int>(500)
    private val missing = HashSet<Uri>()

    suspend fun get(ctx: Context, uri: Uri): ImageBitmap? {
        cache.get(uri)?.let { return it }
        synchronized(missing) { if (uri in missing) return null }
        val bmp = withContext(Dispatchers.IO) {
            runCatching { ctx.contentResolver.loadThumbnail(uri, Size(400, 400), null).asImageBitmap() }.getOrNull()
        }
        if (bmp != null) cache.put(uri, bmp) else synchronized(missing) { missing.add(uri) }
        return bmp
    }

    /** A vivid colour from the album art (or a stable colour from the song if it has no art). */
    suspend fun color(ctx: Context, uri: Uri, fallbackKey: String): Color {
        colors.get(uri)?.let { return Color(it) }
        val bmp = get(ctx, uri)
        val argb = if (bmp != null) withContext(Dispatchers.Default) {
            runCatching {
                val p = Palette.from(bmp.asAndroidBitmap()).maximumColorCount(16).generate()
                (p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.dominantSwatch)?.rgb
            }.getOrNull()
        } else null
        val c = argb?.let { Color(it) } ?: hashColor(fallbackKey)
        colors.put(uri, c.toArgb())
        return c
    }

    private fun hashColor(key: String): Color {
        val hue = (abs(key.hashCode()) % 360).toFloat()
        return Color.hsl(hue, 0.6f, 0.5f)
    }
}

/** Animated album-art colour for the current song. */
@Composable
fun rememberArtColor(uri: Uri?, key: String): State<Color> {
    val ctx = LocalContext.current
    val target by produceState(initialValue = Mint, uri) {
        if (uri != null) value = Thumbs.color(ctx, uri, key)
    }
    return animateColorAsState(target, animationSpec = tween(900), label = "artColor")
}

@Composable
fun Artwork(uri: Uri?, size: Dp?, modifier: Modifier = Modifier, corner: Dp = 10.dp, round: Boolean = false) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(initialValue = null, uri) {
        value = uri?.let { Thumbs.get(ctx, it) }
    }
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(corner)
    val base = (if (size != null) modifier.size(size) else modifier)
        .clip(shape)
        .background(Brush.linearGradient(listOf(Color(0xFF252B33), Color(0xFF171B20))))
    val image = bmp
    if (image != null) {
        Image(bitmap = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = base)
    } else {
        Box(base, contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_note), contentDescription = null,
                tint = Color(0xFF56606B), modifier = Modifier.fillMaxSize(0.36f),
            )
        }
    }
}

// ---------------------------------------------------------------- Little animated pieces

/** Bouncing bars shown next to the song that's playing. */
@Composable
fun EqBars(playing: Boolean, modifier: Modifier = Modifier, color: Color = Mint) {
    val t = rememberInfiniteTransition(label = "eq")
    val bars = listOf(0, 280, 520).map { offset ->
        t.animateFloat(
            initialValue = 0.25f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(520, delayMillis = offset, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar",
        )
    }
    Row(modifier.size(16.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        bars.forEach { v ->
            Box(
                Modifier.weight(1f).fillMaxHeight(if (playing) v.value else 0.3f)
                    .clip(RoundedCornerShape(2.dp)).background(color),
            )
        }
    }
}

/** Fade + slide in when a list item first appears (only the first screenful, so long lists stay fast). */
@Composable
fun Modifier.enter(index: Int): Modifier {
    if (index > 24) return this
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(min(index, 24) * 22L)
        a.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
    }
    return this.graphicsLayer {
        alpha = a.value
        translationY = (1f - a.value) * 28f
    }
}

/** Rounded pill button; primary ones use the brand gradient. */
@Composable
fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null, primary: Boolean = false, enabled: Boolean = true) {
    val bg = if (primary) Modifier.background(BrandGradient) else Modifier.background(Color(0x14FFFFFF))
    Row(
        modifier.clip(RoundedCornerShape(22.dp)).then(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = if (primary) Ink else Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, color = if (primary) Ink else Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun countLabel(n: Int) = "$n song" + if (n == 1) "" else "s"
