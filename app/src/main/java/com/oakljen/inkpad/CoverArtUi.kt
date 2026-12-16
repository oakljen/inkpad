package com.oakljen.inkpad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** App-wide cover settings: colours from names, and patterns at all. Both on unless switched off in Settings. */
object CoverPrefs {
    private const val PREFS = "covers"
    var nameColours by mutableStateOf(true)
        private set
    var patterns by mutableStateOf(true)
        private set
    /** Whether the one-time "covers changed" note in the library has been answered. */
    var introSeen by mutableStateOf(true)
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        nameColours = p.getBoolean("name_colours", true)
        patterns = p.getBoolean("patterns", true)
        introSeen = p.getBoolean("intro_seen", false)
    }

    fun setNameColours(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("name_colours", on).apply(); nameColours = on }
    fun setPatterns(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("patterns", on).apply(); patterns = on }
    fun markIntroSeen(ctx: Context) { prefs(ctx).edit().putBoolean("intro_seen", true).apply(); introSeen = true }
}

fun lookOf(title: String, color: Int, props: NotebookProps): CoverLook =
    resolveCoverLook(title, color, props.colorAuto, props.pattern, props.band, CoverPrefs.nameColours, CoverPrefs.patterns)

val Meta.look: CoverLook get() = lookOf(title, color, props)

val CoverShape = RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 6.dp)

// ---- Drawing the art ----

private fun drawLayers(c: android.graphics.Canvas, layers: List<ArtLayer>, base: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    val path = Path()
    for (l in layers) {
        path.rewind()
        for (p in l.polys) {
            path.moveTo(p[0], p[1])
            for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
            if (l.closed) path.close()
        }
        val s = l.segs
        for (i in 0 until s.size step 4) { path.moveTo(s[i], s[i + 1]); path.lineTo(s[i + 2], s[i + 3]) }
        val cs = l.circles
        for (i in 0 until cs.size step 3) path.addCircle(cs[i], cs[i + 1], cs[i + 2], Path.Direction.CW)
        paint.color = toneColor(base, l.tone, l.alpha)
        if (l.width > 0f) { paint.style = Paint.Style.STROKE; paint.strokeWidth = l.width } else paint.style = Paint.Style.FILL
        c.drawPath(path, paint)
    }
}

/** Renders a whole cover face (colour, pattern, light, spine and band) at w x h pixels. */
fun renderCover(look: CoverLook, w: Int, h: Int): Bitmap {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.drawColor(look.color)
    c.scale(w / ART_W, h / ART_H)
    look.pattern?.let { drawLayers(c, coverArt(it, look.seed), look.color) }
    // Soft light from the top left, so the cover reads as a thing, not a flat swatch.
    val light = Paint().apply {
        shader = LinearGradient(
            0f, 0f, ART_W, ART_H, intArrayOf(0x14FFFFFF, 0x00000000, 0x24000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
    }
    c.drawRect(0f, 0f, ART_W, ART_H, light)
    drawLayers(c, coverFrame(look.band), look.color)
    return bmp
}

/** Rendered covers, so scrolling back doesn't draw them again. Sized by bytes, at most an eighth of the heap. */
private object CoverCache {
    private val cache = object : LruCache<String, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(48L * 1024 * 1024).toInt(),
    ) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, img: ImageBitmap) { cache.put(key, img) }
}

/** A cover-shaped box showing [look]. The art is rendered off the main thread; until then the plain colour shows. */
@Composable
fun CoverArtBox(look: CoverLook, modifier: Modifier = Modifier, shape: Shape = CoverShape, content: @Composable BoxScope.() -> Unit = {}) {
    var px by remember { mutableStateOf(IntSize.Zero) }
    val key = "${look.key}|${px.width}x${px.height}"
    val art by produceState<ImageBitmap?>(null, key) {
        if (px.width <= 0 || px.height <= 0) return@produceState
        value = CoverCache.get(key) ?: withContext(Dispatchers.Default) {
            renderCover(look, px.width, px.height).asImageBitmap().also { CoverCache.put(key, it) }
        }
    }
    Box(
        modifier.clip(shape).background(Color(look.color)).onSizeChanged { px = it }
            .drawBehind { art?.let { drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt())) } },
        content = content,
    )
}

/**
 * A notebook cover: the art, the title, the symbol, and a [footer] at the bottom. Text scales down with the
 * cover, so a small preview looks like the real thing. [footer] gets that scale.
 */
@Composable
fun CoverFace(
    look: CoverLook, title: String, symbol: CoverIcon, modifier: Modifier = Modifier,
    footer: @Composable ColumnScope.(Float) -> Unit = {}, overlay: @Composable BoxScope.() -> Unit = {},
) {
    CoverArtBox(look, modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val s = (maxWidth / 190.dp).coerceIn(0.4f, 1f)
            Column(
                Modifier.fillMaxSize().padding(
                    start = 30.dp * s, end = (if (look.band) 30.dp else 16.dp) * s, top = 18.dp * s, bottom = 16.dp * s,
                ),
            ) {
                Text(
                    title, color = Color.White, fontSize = 20.sp * s, lineHeight = 24.sp * s, fontWeight = FontWeight.Bold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(shadow = Shadow(Color(0x66000000), Offset(0f, 1.5f), 6f)),
                )
                Spacer(Modifier.weight(1f))
                if (symbol !is CoverIcon.None) {
                    Box(Modifier.fillMaxWidth().weight(2f), contentAlignment = Alignment.Center) {
                        CoverIconView(symbol, Color(0xEEFFFFFF), 72.dp * s)
                    }
                    Spacer(Modifier.weight(1f))
                }
                footer(s)
            }
        }
        overlay()
    }
}

// ---- Choosing a cover's style ----

/**
 * Colour (from the name, or a picked one), pattern (from the name, a chosen one, or plain) and the elastic band,
 * with a live preview. [onDone] gets the colour field and the new choices.
 */
@Composable
fun CoverStyleDialog(
    title: String, color: Int, props: NotebookProps, symbol: String,
    onDone: (Int, NotebookProps) -> Unit, onDismiss: () -> Unit,
) {
    var auto by remember { mutableStateOf(props.colorAuto) }
    var picked by remember { mutableStateOf(color) }
    var pattern by remember { mutableStateOf(props.pattern) }
    var band by remember { mutableStateOf(props.band) }
    val current = props.copy(colorAuto = auto, pattern = pattern, band = band)
    val look = lookOf(title, picked, current)
    val icon = remember(symbol) { decodeCoverIcon(symbol) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(26.dp), color = UiSurface, modifier = Modifier.widthIn(max = 720.dp)) {
            Column(Modifier.padding(22.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Cover style", color = UiInk, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                BoxWithConstraints {
                    val wide = maxWidth >= 540.dp
                    val preview = @Composable {
                        CoverFace(
                            look, title, icon, Modifier.width(if (wide) 170.dp else 130.dp).aspectRatio(0.75f),
                        )
                    }
                    val choices = @Composable {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Colour", color = UiMuted, fontSize = 13.sp)
                            Row(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(if (auto) ACCENT else UiSubtle)
                                    .clickable { auto = true }.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.size(18.dp).clip(CircleShape).background(Color(nameCoverColor(title))).border(1.dp, Color(0x55FFFFFF), CircleShape))
                                Text("From the name", color = if (auto) Color.White else UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            }
                            val swatches = (if (picked in COVER_PALETTE || auto) COVER_PALETTE.toList() else listOf(picked) + COVER_PALETTE.toList())
                            for (row in swatches.chunked(if (wide) 10 else 7)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (c in row) {
                                        val on = !auto && c == picked
                                        Box(
                                            Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                                                .border(if (on) BorderStroke(3.dp, UiInk) else BorderStroke(1.dp, UiOutline), CircleShape)
                                                .clickable { auto = false; picked = c },
                                        )
                                    }
                                }
                            }
                            if (auto && !CoverPrefs.nameColours) {
                                Text("Colours from names are off in Settings, so this cover shows its own colour.", color = UiMuted, fontSize = 12.sp)
                            }
                            Text("Pattern", color = UiMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                            val tiles = listOf(PATTERN_AUTO, PATTERN_NONE) + CoverPattern.entries.map { it.id }
                            for (row in tiles.chunked(if (wide) 6 else 4)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (id in row) {
                                        val p = when (id) { PATTERN_AUTO -> namePattern(title); PATTERN_NONE -> null; else -> patternById(id) }
                                        val on = pattern == id
                                        Column(
                                            Modifier.width(58.dp).clip(RoundedCornerShape(10.dp)).clickable { pattern = id }.padding(2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            CoverArtBox(
                                                CoverLook(look.color, p, look.seed, false),
                                                Modifier.fillMaxWidth().aspectRatio(0.75f)
                                                    .border(if (on) BorderStroke(3.dp, ACCENT) else BorderStroke(1.dp, UiOutline), RoundedCornerShape(8.dp)),
                                                shape = RoundedCornerShape(8.dp),
                                            )
                                            Text(
                                                when (id) { PATTERN_AUTO -> "Auto"; PATTERN_NONE -> "Plain"; else -> p?.label ?: "" },
                                                color = if (on) UiInk else UiMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                            )
                                        }
                                    }
                                }
                            }
                            if (!CoverPrefs.patterns) Text("Patterns are off in Settings, so covers show plain.", color = UiMuted, fontSize = 12.sp)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Elastic band", color = UiInk, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                Switch(band, { band = it })
                            }
                        }
                    }
                    if (wide) Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) { preview(); Box(Modifier.weight(1f)) { choices() } }
                    else Column(verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally) { preview(); choices() }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onDismiss) { Text("Cancel") }
                    TextButton({ onDone(picked, current) }) { Text("Done") }
                }
            }
        }
    }
}

/** A small live cover for dialogs, e.g. while typing a new notebook's name. */
@Composable
fun CoverPreview(title: String, color: Int, props: NotebookProps, symbol: String, modifier: Modifier = Modifier) {
    val icon = remember(symbol) { decodeCoverIcon(symbol) }
    CoverFace(lookOf(title, color, props), title, icon, modifier)
}
