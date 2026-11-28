package com.oakljen.inkpad

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import com.google.mlkit.vision.digitalink.recognition.Ink as MlInk

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
}

/** Groups strokes into text lines (strokes keep their drawing order inside a line). */
fun groupIntoLines(strokes: List<Ink>): List<List<Ink>> {
    val ink = strokes.filter { it.text == null && it.n > 0 }
    if (ink.isEmpty()) return emptyList()
    val heights = ink.map { it.bounds.height }.sorted()
    val medianH = heights[heights.size / 2].coerceAtLeast(4f)
    // Lines sorted by vertical centre; a stroke joins a line when its centre falls inside the line's span.
    class Line(var top: Float, var bottom: Float, val items: MutableList<Ink> = ArrayList())
    val lines = ArrayList<Line>()
    for (s in ink.sortedBy { it.bounds.center.y }) {
        val cy = s.bounds.center.y
        val slack = 0.25f * medianH
        val line = lines.firstOrNull { cy >= it.top - slack && cy <= it.bottom + slack }
        if (line == null) {
            lines.add(Line(s.bounds.top, s.bounds.bottom, mutableListOf(s)))
        } else {
            line.items.add(s)
            line.top = minOf(line.top, s.bounds.top)
            line.bottom = max(line.bottom, s.bounds.bottom)
        }
    }
    // Merge lines that overlap vertically (e.g. the top bar of an "I" that landed in its own line first).
    val sorted = lines.sortedBy { it.top }.toMutableList()
    val slack = 0.25f * medianH
    var i = 0
    while (i < sorted.size - 1) {
        val a = sorted[i]
        val b = sorted[i + 1]
        val aC = (a.top + a.bottom) / 2f
        val bC = (b.top + b.bottom) / 2f
        if (bC in (a.top - slack)..(a.bottom + slack) || aC in (b.top - slack)..(b.bottom + slack)) {
            a.items.addAll(b.items)
            a.top = minOf(a.top, b.top)
            a.bottom = max(a.bottom, b.bottom)
            sorted.removeAt(i + 1)
        } else i++
    }
    val order = ink.withIndex().associate { it.value to it.index }
    return sorted.map { l -> l.items.sortedBy { order[it] ?: 0 } }
}

object Handwriting {
    private const val LANG = "en-US"
    private val model: DigitalInkRecognitionModel by lazy {
        val id = DigitalInkRecognitionModelIdentifier.fromLanguageTag(LANG)
            ?: throw IllegalStateException("Unsupported language")
        DigitalInkRecognitionModel.builder(id).build()
    }

    suspend fun isReady(): Boolean = RemoteModelManager.getInstance().isModelDownloaded(model).await()

    /** Downloads the language model if needed (needs internet the first time only). */
    suspend fun ensureModel() {
        if (!isReady()) {
            RemoteModelManager.getInstance().download(model, DownloadConditions.Builder().build()).await()
        }
    }

    /** Recognises the strokes and returns the text, one recognised line per line of handwriting. */
    suspend fun recognize(strokes: List<Ink>): String {
        ensureModel()
        val recognizer = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
        try {
            val out = ArrayList<String>()
            for (line in groupIntoLines(strokes)) {
                val b = MlInk.builder()
                for (s in line) {
                    val sb = MlInk.Stroke.builder()
                    // Resample very dense strokes lightly; ML Kit does fine with raw points but is faster with fewer.
                    val step = if (s.n > 400) 2 else 1
                    var i = 0
                    var t = 0L
                    while (i < s.n) {
                        sb.addPoint(MlInk.Point.create(s.x[i], s.y[i], t))
                        t += 8
                        i += step
                    }
                    b.addStroke(sb.build())
                }
                val area = unionBounds(line)!!
                val ctx = RecognitionContext.builder()
                    .setPreContext("")
                    .setWritingArea(WritingArea(area.width.coerceAtLeast(1f), area.height.coerceAtLeast(1f)))
                    .build()
                val result = recognizer.recognize(b.build(), ctx).await()
                out.add(result.candidates.firstOrNull()?.text.orEmpty())
            }
            return out.joinToString("\n").trim()
        } finally {
            recognizer.close()
        }
    }
}
