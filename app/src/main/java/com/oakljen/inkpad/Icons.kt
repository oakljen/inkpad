package com.oakljen.inkpad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Line icons drawn from 24x24 SVG path data, so no icon library or image assets are needed. */
enum class Ic(val d: String?) {
    PEN("M15 5l4 4L8 20l-4.5 1L4 16.5z M13 7l4 4"),
    MARKER("M9 14l6-6 5 5-6 6z M9 14l-4 5 2 2h5 M4 22h16"),
    ERASER("M4 15L14 5l6 6-9 9H7z M9 10l6 6 M11 20h10"),
    LASSO("M12 4C7 4 3 7 3 10s4 5 9 5 9-2 9-5-4-6-9-6z M9 15c0 3-1 4-2 5"),
    UNDO("M9 5L4 10l5 5 M4 10h10a5 5 0 0 1 0 10h-4"),
    REDO("M15 5l5 5-5 5 M20 10H10a5 5 0 0 0 0 10h4"),
    BOOKS("M5 4h12a2 2 0 0 1 2 2v14H7a2 2 0 0 1-2-2z M9 4v16 M12 8h4"),
    CLOUD("M7 18a4 4 0 0 1-.6-7.95A6 6 0 0 1 18 9.6 4.2 4.2 0 0 1 17.5 18z"),
    SHAPES("M4 20L10 7l6 13z M15 4h5v5h-5z"),
    TEXT("M5 7V5h14v2 M12 5v14 M9 19h6"),
    EDIT("M4 20h4L19 9l-4-4L4 16z M13 7l4 4"),
    PAGES("M7 4h10a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z M9 9h6 M9 13h6"),
    EXPORT("M12 15V4 M8 8l4-4 4 4 M5 13v6h14v-6"),
    MENU("M4 7h16 M4 12h16 M4 17h16"),
    TUNE("M4 6h9 M17 6h3 M4 12h3 M11 12h9 M4 18h11 M19 18h1 M15 4v4 M7 10v4 M17 16v4"),
    ZOOM("M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14 M20 20l-4-4 M8 11h6 M11 8v6"),
    MORE(null),
    STYLE("M4 4h16v16H4z M4 10h16 M4 16h16 M10 4v16 M16 4v16"),
    FOCUS("M4 9V4h5 M20 9V4h-5 M4 15v5h5 M20 15v5h-5"),
    PLUS("M12 5v14 M5 12h14"),
    COPY("M9 9h10v11H9z M5 15V4h10"),
    TRASH("M5 7h14 M9 7V4h6v3 M7 7l1 13h8l1-13"),
    UP("M6 15l6-6 6 6"),
    DOWN("M6 9l6 6 6-6"),
    LEFT("M15 5l-7 7 7 7"),
    RIGHT("M9 5l7 7-7 7"),
    CLOSE("M6 6l12 12 M18 6L6 18"),
    SEARCH("M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14 M20 20l-4-4"),
    SORT("M7 4v16 M4 17l3 3 3-3 M17 20V4 M14 7l3-3 3 3"),
    PIN("M9 4h6 M10 4v6l-3 4h10l-3-4V4 M12 14v6"),
    SHELF("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
    CHECK("M5 12l5 5 9-10"),
    SELECT("M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z M8 12l3 3 5-6"),
}

@Composable
fun InkIcon(ic: Ic, tint: Color, size: Dp = 24.dp) {
    val path = remember(ic) { ic.d?.let { PathParser().parsePathString(it).toPath() } }
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 24f
        withTransform({ scale(s, s, Offset.Zero) }) {
            if (ic == Ic.MORE) {
                for (y in floatArrayOf(5f, 12f, 19f)) drawCircle(tint, 1.9f, Offset(12f, y))
            } else if (path != null) {
                drawPath(
                    path, tint,
                    style = Stroke(
                        width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                        pathEffect = if (ic == Ic.LASSO) PathEffect.dashPathEffect(floatArrayOf(3f, 2.4f)) else null,
                    ),
                )
            }
        }
    }
}
