package com.oakljen.inkpad

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Draws a cover icon in one colour, fitted into a square of `size`. Nothing is drawn for None. */
@Composable
fun CoverIconView(icon: CoverIcon, tint: Color, size: Dp) {
    when (icon) {
        is CoverIcon.None -> {}
        is CoverIcon.Symbol -> Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Text(icon.text, fontSize = (size.value * 0.78f).sp, color = tint, maxLines = 1)
        }
        is CoverIcon.Builtin -> {
            val path = remember(icon.name) { BUILTIN_SYMBOLS[icon.name]?.let { runCatching { PathParser().parsePathString(it).toPath() }.getOrNull() } }
            if (path != null) Canvas(Modifier.size(size)) {
                val s = this.size.width / 24f
                withTransform({ scale(s, s, Offset.Zero) }) {
                    drawPath(path, tint, style = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        is CoverIcon.Svg -> {
            val svg = icon.icon
            val paths = remember(svg) { svg.shapes.mapNotNull { sh -> runCatching { PathParser().parsePathString(sh.d).toPath() to sh.stroke }.getOrNull() } }
            Canvas(Modifier.size(size)) {
                val side = maxOf(svg.vw, svg.vh)
                val s = this.size.width / side
                val ox = (side - svg.vw) / 2f; val oy = (side - svg.vh) / 2f
                withTransform({ scale(s, s, Offset.Zero); translate(ox - svg.vx, oy - svg.vy) }) {
                    for ((p, stroke) in paths) {
                        if (stroke) drawPath(p, tint, style = Stroke(width = side / 24f * 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        else drawPath(p, tint)
                    }
                }
            }
        }
    }
}

/** Choose a cover symbol: a built-in one, any one emoji or character, a custom one-colour SVG, or none. */
@Composable
fun CoverIconPicker(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf((decodeCoverIcon(current) as? CoverIcon.Symbol)?.text ?: "") }
    var textBad by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val bytes = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readNBytes(SVG_MAX_BYTES + 1) }
        }.getOrNull()
        when (val r = if (bytes == null) SvgImport.Unsupported else importSvg(bytes)) {
            is SvgImport.Ok -> onPick(CoverIcon.Svg(r.icon).encode())
            else -> Toast.makeText(ctx, SVG_UNSUPPORTED_MESSAGE, Toast.LENGTH_LONG).show()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = UiSurface,
        title = { Text("Cover symbol") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (row in BUILTIN_SYMBOLS.keys.chunked(5)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (name in row) {
                            val on = current == "b:$name"
                            Box(
                                Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).background(if (on) ACCENT else UiSubtle)
                                    .clickable { onPick("b:$name") },
                                contentAlignment = Alignment.Center,
                            ) { CoverIconView(CoverIcon.Builtin(name), if (on) Color.White else UiInk, 28.dp) }
                        }
                    }
                }
                Text("Or type one emoji or character", color = UiMuted, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        text, { text = it; textBad = false }, singleLine = true, isError = textBad,
                        modifier = Modifier.weight(1f), placeholder = { Text("🙂") },
                    )
                    TextButton({
                        val s = coverSymbolFromInput(text)
                        if (s == null) textBad = true else onPick("t:$s")
                    }) { Text("Use") }
                }
                if (textBad) Text("Use exactly one emoji or character.", color = UiWarn, fontSize = 12.sp)
                TextButton(
                    { picker.launch(arrayOf("image/svg+xml", "text/xml", "application/xml")) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Import SVG…", fontWeight = FontWeight.Medium) }
                Text("A simple one-colour icon works best. It takes the cover's colour.", color = UiMuted, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        dismissButton = { TextButton({ onPick("") }) { Text("None") } },
    )
}
