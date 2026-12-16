package com.oakljen.inkpad

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandIn
import androidx.compose.animation.shrinkOut
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt

val PALETTE = intArrayOf(
    0xFF1A1A1A.toInt(), 0xFF757575.toInt(), 0xFFE53935.toInt(), 0xFFFB8C00.toInt(),
    0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF00ACC1.toInt(), 0xFF1E88E5.toInt(),
    0xFF8E24AA.toInt(), 0xFFD81B60.toInt(), 0xFF6D4C41.toInt(), 0xFFFFFFFF.toInt(),
)

/** App-wide preference: open notebooks on a fresh empty page when a new day begins. */
object DailyPage {
    private const val PREFS = "daily_page"
    var enabled by mutableStateOf(true)
        private set

    fun load(ctx: android.content.Context) {
        enabled = ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean("enabled", true)
    }

    fun setEnabled(ctx: android.content.Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("enabled", on).apply()
        enabled = on
    }
}

/** App-wide preference: the top-bar Export button sends the whole notebook instead of just this page. */
object ExportWhole {
    private const val PREFS = "export"
    var enabled by mutableStateOf(false)
        private set

    fun load(ctx: android.content.Context) {
        enabled = ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getBoolean("whole_notebook", false)
    }

    fun setEnabled(ctx: android.content.Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("whole_notebook", on).apply()
        enabled = on
    }
}

class MainActivity : ComponentActivity() {
    /** The notebook currently open (null while on the library screen), so onStop can save it. */
    @Volatile private var active: Notebook? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppTheme.load(this)
        DailyPage.load(this)
        ExportWhole.load(this)
        DateStyle.load(this)
        CoverPrefs.load(this)
        LibraryPrefs.load(this)
        enableEdgeToEdge()
        val m = resources.displayMetrics
        Scale.z100 = (((m.xdpi + m.ydpi) / 2f) / 96f).coerceIn(0.5f, 6f)
        Scale.screen = screenSheet(m.widthPixels, m.heightPixels, m.xdpi, m.ydpi)
        Backup.init(this)
        Library.migrate(this)
        // The one-time "covers now come from names" note is only news to someone who already has notebooks.
        if (!CoverPrefs.introSeen && Library.list(this).isEmpty()) CoverPrefs.markIntroSeen(this)
        CloudSync.load(this)
        // Google Play updates the Play build itself; only the GitHub build looks for new releases.
        if (!BuildConfig.PLAY_STORE) UpdateCheck.check(this)
        SystemSync.load(this)
        SystemSync.start(this)
        setContent { App(onActive = { active = it }) }
    }

    override fun onStop() {
        super.onStop()
        active?.let { nb ->
            runCatching { Store.save(nb, Library.file(this, nb.id)) }
            CloudSync.request(this, nb)
            SystemSync.request(this, nb)
        }
    }
}

@Composable
fun App(onActive: (Notebook?) -> Unit) {
    val ctx = LocalContext.current
    val dark = isDarkTheme(AppTheme.mode, androidx.compose.foundation.isSystemInDarkTheme())
    if (AppTheme.dark != dark) AppTheme.dark = dark
    // Status and navigation bar icons follow the app theme, not just the device's.
    androidx.compose.runtime.SideEffect {
        (ctx as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
    }
    MaterialTheme(colorScheme = appColorScheme(dark)) {
        var open by remember { mutableStateOf<Notebook?>(null) }
        var metas by remember { mutableStateOf(Library.list(ctx)) }
        var lastClosedId by remember { mutableStateOf<String?>(null) }
        fun refresh() { metas = Library.list(ctx) }
        fun close() {
            open?.let {
                runCatching { Store.save(it, Library.file(ctx, it.id)) }
                CloudSync.request(ctx, it) // push the latest PDF to the OneDrive folder
                SystemSync.request(ctx, it)
            }
            open?.let { lastClosedId = it.id }
            open = null; onActive(null); refresh()
        }
        val nb = open
        if (nb == null) {
            LibraryScreen(
                metas,
                lastClosedId = lastClosedId, // a notebook closed by accident leads the list: one tap to reopen
                onOpen = { id, page ->
                    val loaded = Store.load(Library.file(ctx, id))
                    if (loaded == null) Toast.makeText(ctx, "Could not open that notebook", Toast.LENGTH_LONG).show()
                    else {
                        if (DailyPage.enabled) loaded.openFreshPageIfNewDay()
                        // Opened at a page chosen in the preview: go there (a page change counts as a visit today).
                        if (page != null && page in loaded.pages.indices && page != loaded.current) { loaded.current = page; loaded.touch() }
                        open = loaded; onActive(loaded)
                    }
                },
                onCreate = { n, sync ->
                    val created = Library.create(ctx, n)
                    SystemSync.setOn(ctx, created.id, sync)
                    open = created; onActive(created)
                },
                onRefresh = { refresh() },
            )
        } else {
            NotebookScreen(nb, Library.file(ctx, nb.id), onBack = ::close)
        }
    }
}

@Composable
fun NotebookScreen(nb: Notebook, file: File, onBack: () -> Unit) {
    run {
        val ts = remember { ToolState() }
        val page = nb.pages[nb.current]
        val cs = remember(page) { CanvasState() }
        var drawer by remember { mutableStateOf(false) }
        var focus by remember { mutableStateOf(false) }
        var popover by remember { mutableStateOf(false) }
        var showExport by remember { mutableStateOf(false) }
        var barOpen by rememberSaveable { mutableStateOf(false) }
        var panel by remember { mutableStateOf(Panel.NONE) } // which bottom chip is expanded; always starts collapsed
        var strokesSeen by remember { mutableStateOf(cs.strokeStarts) }
        androidx.compose.runtime.LaunchedEffect(cs.strokeStarts) {
            // Pen-down collapses the panel; cs.begin already ran, so the first point is kept.
            panel = panelAfterStroke(panel, strokesSeen, cs.strokeStarts)
            if (panel != Panel.PEN) popover = false
            strokesSeen = cs.strokeStarts
        }
        val scope = rememberCoroutineScope()
        var showStyle by remember { mutableStateOf(false) }
        var showDelete by remember { mutableStateOf(false) }
        var showText by remember { mutableStateOf(false) }
        var editInk by remember { mutableStateOf<Ink?>(null) }
        val ctx = LocalContext.current
        val activity = ctx as? ComponentActivity
        DisposableEffect(nb, activity) {
            val obs = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_RESUME && DailyPage.enabled && nb.openFreshPageIfNewDay()) {
                    drawer = false
                    popover = false
                }
            }
            activity?.lifecycle?.addObserver(obs)
            onDispose { activity?.lifecycle?.removeObserver(obs) }
        }

        LaunchedEffect(Unit) {
            snapshotFlow { nb.rev }.collectLatest {
                delay(700)
                withContext(Dispatchers.IO) { runCatching { Store.save(nb, file) } }
            }
        }
        // Keep the OneDrive copy fresh while writing: a few seconds after the last change.
        LaunchedEffect(nb) {
            snapshotFlow { nb.rev }.collectLatest {
                delay(8000)
                CloudSync.request(ctx, nb)
                SystemSync.request(ctx, nb)
            }
        }

        // Export = this page (or the whole notebook, if set in Settings) as a PDF, straight to the share sheet.
        // "Export options" has the rest.
        fun quickExport() {
            val sheet = nb.sheet()
            val pages = if (ExportWhole.enabled) nb.pages.toList() else listOf(nb.pages[nb.current])
            val snaps = pages.map { PageSnap(it.strokes.toList(), it.paper, it.pattern, sheet, it.dateMs) }
            scope.launch {
                try {
                    val bytes = withContext(Dispatchers.Default) { Exporter.pdf(snaps, withPaper = true) }
                    Exporter.share(ctx, bytes, "pdf", "application/pdf")
                } catch (e: Throwable) {
                    Toast.makeText(ctx, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

        val dens = androidx.compose.ui.platform.LocalDensity.current.density
        BackHandler { if (focus) focus = false else if (drawer) drawer = false else if (popover) popover = false else onBack() }

        Box(Modifier.fillMaxSize().background(UiBackdrop).safeDrawingPadding()) {
            CanvasArea(page, ts, cs, nb.sheet())

            if (!focus) {
                // Tap-away area that closes the colour/size popover.
                if (popover) {
                    Box(
                        Modifier.fillMaxSize().clickable(
                            interactionSource = remember { MutableInteractionSource() }, indication = null,
                        ) { popover = false },
                    )
                }

                // The whole top bar folds into one chip on the left edge; tap to open it and pin it open.
                if (!barOpen) {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(10.dp)
                            .shadow(8.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                            .background(UiSurface).padding(4.dp),
                    ) { IconBtn(Ic.MENU, { barOpen = true }, size = 48.dp) }
                }
                // The bar grows out of the chip's corner (about 200 ms, decelerating) and folds back into it.
                AnimatedVisibility(
                    visible = barOpen, modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                    enter = expandIn(tween(200, easing = LinearOutSlowInEasing), expandFrom = Alignment.TopStart) { IntSize(it.height, it.height) },
                    exit = shrinkOut(tween(160, easing = FastOutLinearInEasing), shrinkTowards = Alignment.TopStart) { IntSize(it.height, it.height) },
                ) { TopBar(
                    nb, page, cs, drawer,
                    onBack = onBack,
                    onFit = { cs.fitView(page, nb.sheet(), dens) },
                    onPages = { drawer = !drawer },
                    onStyle = { showStyle = true },
                    onExport = { quickExport() },
                    onExportOptions = { showExport = true },
                    onCollapse = { barOpen = false; panel = Panel.NONE },
                    onFocus = { focus = true; drawer = false; popover = false },
                    ts = ts,
                ) }

                if (drawer) {
                    PagesDrawer(
                        nb, onClose = { drawer = false }, onDelete = { showDelete = true },
                        modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 78.dp, bottom = 90.dp),
                    )
                }

                val penShown = bottomControls(!barOpen, panel, Panel.PEN)
                val zoomShown = bottomControls(!barOpen, panel, Panel.ZOOM)
                val pct = (page.zoom / Scale.z100 * 100f).roundToInt()
                val zoomClick = {
                    // 100% = real paper size. Tap: jump to 100%, or back to fit-page if already there.
                    if (kotlin.math.abs(page.zoom - Scale.z100) < 0.01f * Scale.z100) cs.fitView(page, nb.sheet(), dens)
                    else cs.realSize(page)
                }
                val zoomLabel = if (pct == 100) "100% real size · tap to fit" else "$pct% · tap for real size"
                if (zoomShown == BottomControls.ALWAYS) {
                    Box(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 18.dp)) { Chip(zoomLabel, zoomClick) }
                } else {
                    // Bar folded: zoom is one chip bottom-right that grows into the zoom control; it folds away at pen-down.
                    Box(Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 24.dp)) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = zoomShown == BottomControls.PANEL,
                            enter = expandIn(tween(200, easing = LinearOutSlowInEasing), expandFrom = Alignment.BottomEnd) { IntSize(it.height, it.height) },
                            exit = shrinkOut(tween(160, easing = FastOutLinearInEasing), shrinkTowards = Alignment.BottomEnd) { IntSize(it.height, it.height) },
                        ) {
                            Row(
                                Modifier.shadow(8.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                                    .background(UiSurface).padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Chip(zoomLabel, zoomClick)
                                IconBtn(Ic.ZOOM, { panel = togglePanel(panel, Panel.ZOOM) }, active = true, size = 48.dp)
                            }
                        }
                        if (zoomShown == BottomControls.CHIP) {
                            Box(
                                Modifier.shadow(8.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                                    .background(UiSurface).padding(4.dp),
                            ) { IconBtn(Ic.ZOOM, { panel = togglePanel(panel, Panel.ZOOM) }, size = 48.dp) }
                        }
                    }
                }
                if (penShown != BottomControls.ALWAYS) {
                    // Bar folded: the pen options are one chip bottom-left that grows into the tool dock; folds away at pen-down.
                    Box(Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 24.dp)) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = penShown == BottomControls.PANEL,
                            enter = expandIn(tween(200, easing = LinearOutSlowInEasing), expandFrom = Alignment.BottomStart) { IntSize(it.height, it.height) },
                            exit = shrinkOut(tween(160, easing = FastOutLinearInEasing), shrinkTowards = Alignment.BottomStart) { IntSize(it.height, it.height) },
                        ) {
                            Row(
                                Modifier.shadow(8.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
                                    .background(UiSurface).padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                IconBtn(Ic.TUNE, { panel = togglePanel(panel, Panel.PEN); popover = false }, active = true, size = 48.dp)
                                ToolDock(
                                    ts, popover, penErase = cs.penButtonDown,
                                    onPick = { t ->
                                        if (ts.tool == t && t != Tool.LASSO) popover = !popover
                                        else { ts.tool = t; popover = false }
                                    },
                                    onColor = { popover = !popover },
                                    flat = true,
                                )
                            }
                        }
                        if (penShown == BottomControls.CHIP) {
                            Box(
                                Modifier.shadow(8.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                                    .background(UiSurface).padding(4.dp),
                            ) { IconBtn(Ic.TUNE, { panel = togglePanel(panel, Panel.PEN) }, size = 48.dp) }
                        }
                    }
                }

                if (cs.selected.isNotEmpty()) {
                    Row(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp)
                            .shadow(8.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                            .background(UiSurface).padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${cs.selected.size} selected", color = UiInk, fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 10.dp),
                        )
                        val onlyText = cs.selected.size == 1 && cs.selected.first().text != null
                        val hasInk = cs.selected.any { it.text == null }
                        if (onlyText) IconBtn(Ic.EDIT, { editInk = cs.selected.first() })
                        IconBtn(Ic.SHAPES, {
                            val n = cs.convertSelectedToShapes(page)
                            Toast.makeText(
                                ctx, if (n > 0) "Converted $n to clean shapes" else "No shapes recognised in the selection",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }, enabled = hasInk)
                        IconBtn(Ic.TEXT, { showText = true }, enabled = hasInk)
                        IconBtn(Ic.COPY, { cs.duplicateSelected(page) })
                        IconBtn(Ic.TRASH, { cs.deleteSelected(page) })
                        IconBtn(Ic.EXPORT, { quickExport() })
                        IconBtn(Ic.CLOSE, { cs.clearSelection() })
                    }
                }

                if (popover && (ts.tool == Tool.PEN || ts.tool == Tool.MARKER || ts.tool == Tool.ERASER)) {
                    ToolPopover(ts, Modifier.align(Alignment.BottomCenter).padding(bottom = 92.dp))
                }

                cs.previewLabel?.let { label ->
                    Row(
                        Modifier.align(Alignment.TopCenter).padding(top = 84.dp)
                            .shadow(8.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                            .background(ACCENT).padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        InkIcon(Ic.SHAPES, Color.White, 20.dp)
                        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }

                if (cs.penButtonDown) {
                    Row(
                        Modifier.align(Alignment.TopCenter).padding(top = 84.dp)
                            .shadow(8.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFFE53935)).padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        InkIcon(Ic.ERASER, Color.White, 20.dp)
                        Text(
                            if (ts.eraserPartial) "Eraser · partial" else "Eraser · whole strokes",
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        )
                    }
                }

                if (penShown == BottomControls.ALWAYS) ToolDock(
                    ts, popover, penErase = cs.penButtonDown,
                    onPick = { t ->
                        if (ts.tool == t && t != Tool.LASSO) popover = !popover
                        else { ts.tool = t; popover = false }
                    },
                    onColor = { popover = !popover },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
                )
            } else {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(14.dp)
                        .shadow(6.dp, CircleShape).clip(CircleShape).background(UiSurface.copy(alpha = 0.92f)),
                ) { IconBtn(Ic.FOCUS, { focus = false }) }
            }
        }

        if (showText) {
            val strokes = page.strokes.filter { it in cs.selected && it.text == null }
            TextConvertDialog(
                strokes,
                onApply = { text ->
                    val r = cs.selRect
                    val lines = groupIntoLines(strokes).size.coerceAtLeast(1)
                    val size = ((r?.height ?: 30f) / lines * 0.8f).coerceIn(14f, 120f)
                    cs.replaceSelectionWithText(page, text, size)
                    showText = false
                },
                onDismiss = { showText = false },
            )
        }
        editInk?.let { old ->
            var text by remember(old) { mutableStateOf(old.text.orEmpty()) }
            AlertDialog(
                onDismissRequest = { editInk = null },
                containerColor = UiSurface,
                title = { Text("Edit text") },
                text = { OutlinedTextField(text, { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth()) },
                confirmButton = { TextButton({ cs.editText(page, old, text); editInk = null }) { Text("Save") } },
                dismissButton = { TextButton({ editInk = null }) { Text("Cancel") } },
            )
        }
        if (showExport) ExportDialog(nb, cs) { showExport = false }
        if (showStyle) TemplateDialog(nb, page) { showStyle = false }
        if (showDelete) {
            AlertDialog(
                onDismissRequest = { showDelete = false },
                title = { Text("Delete this page?") },
                text = { Text("This removes page ${nb.current + 1} and everything on it.") },
                confirmButton = { TextButton({ nb.deleteCurrent(); showDelete = false }) { Text("Delete") } },
                dismissButton = { TextButton({ showDelete = false }) { Text("Cancel") } },
            )
        }
    }
}

@Composable
fun IconBtn(
    ic: Ic,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    size: androidx.compose.ui.unit.Dp = 44.dp,
) {
    Box(
        modifier.size(size).alpha(if (enabled) 1f else 0.35f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) ACCENT else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { InkIcon(ic, if (active) Color.White else UiInk, 24.dp) }
}

@Composable
fun Chip(label: String, onClick: () -> Unit) {
    Box(
        Modifier.shadow(4.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
            .background(UiSurface).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    ) { Text(label, color = UiInk, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
}

@Composable
fun Sep() {
    Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(26.dp).background(UiOutline))
}

@Composable
fun TopBar(
    nb: Notebook, page: Page, cs: CanvasState, drawer: Boolean,
    onBack: () -> Unit, onFit: () -> Unit,
    onPages: () -> Unit, onStyle: () -> Unit, onExport: () -> Unit, onExportOptions: () -> Unit,
    onCollapse: () -> Unit, onFocus: () -> Unit,
    ts: ToolState, modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Row(
        modifier.widthIn(max = 980.dp).fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp))
            .background(UiSurface).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // First item, exactly where the chip was: a tap here folds the bar back into the chip.
        IconBtn(Ic.MENU, onCollapse, active = true, size = 48.dp)
        IconBtn(Ic.PAGES, onPages, active = drawer, size = 48.dp)
        Sep()
        IconBtn(Ic.LEFT, { nb.current = nb.current - 1; nb.touch() }, enabled = nb.current > 0, size = 48.dp)
        Text(
            "${nb.current + 1} / ${nb.pages.size}", color = UiInk, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        IconBtn(Ic.RIGHT, { nb.current = nb.current + 1; nb.touch() }, enabled = nb.current < nb.pages.lastIndex, size = 48.dp)
        val symbol = remember(nb.cover) { decodeCoverIcon(nb.cover) }
        if (symbol !is CoverIcon.None) CoverIconView(symbol, UiMuted, 20.dp)
        Text(
            nb.title, color = UiMuted, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        IconBtn(Ic.STYLE, onStyle, size = 48.dp)
        Sep()
        IconBtn(Ic.UNDO, { page.undo(); cs.clearSelection() }, enabled = page.canUndo, size = 48.dp)
        IconBtn(Ic.REDO, { page.redo(); cs.clearSelection() }, enabled = page.canRedo, size = 48.dp)
        Sep()
        IconBtn(Ic.EXPORT, onExport, size = 48.dp)
        Box {
            IconBtn(Ic.MORE, { menu = true }, size = 48.dp)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (SystemSync.offersChoice) {
                    var syncOn by remember(nb.id) { mutableStateOf(SystemSync.isOn(ctx, nb.id)) }
                    DropdownMenuItem(
                        text = { Text(if (syncOn) "Sync with system: ON" else "Sync with system: OFF") },
                        onClick = {
                            syncOn = !syncOn
                            SystemSync.setOn(ctx, nb.id, syncOn)
                            if (syncOn) SystemSync.request(ctx, nb)
                            menu = false
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Select all") },
                    onClick = { ts.tool = Tool.LASSO; cs.selectAll(page); menu = false },
                )
                DropdownMenuItem(
                    text = { Text(if (ts.fingerDraws) "Finger draws: ON" else "Finger draws: OFF") },
                    onClick = { ts.fingerDraws = !ts.fingerDraws; menu = false },
                )
                DropdownMenuItem(
                    text = { Text(if (ts.snapShapes) "Hold to snap shapes: ON" else "Hold to snap shapes: OFF") },
                    onClick = { ts.snapShapes = !ts.snapShapes; menu = false },
                )
                DropdownMenuItem(
                    text = { Text(if (DailyPage.enabled) "New page each day: ON" else "New page each day: OFF") },
                    onClick = { DailyPage.setEnabled(ctx, !DailyPage.enabled); menu = false },
                )
                DropdownMenuItem(
                    text = { Text(if (ExportWhole.enabled) "Export button: whole notebook" else "Export button: this page") },
                    onClick = { ExportWhole.setEnabled(ctx, !ExportWhole.enabled); menu = false },
                )
                DropdownMenuItem(text = { Text("Export options…") }, onClick = { onExportOptions(); menu = false })
                DropdownMenuItem(
                    text = { Text("Theme: ${THEME_NAMES[AppTheme.mode]}") },
                    onClick = { AppTheme.setMode(ctx, (AppTheme.mode + 1) % 3); menu = false },
                )
                DropdownMenuItem(text = { Text("Fit page to screen") }, onClick = { onFit(); menu = false })
                DropdownMenuItem(
                    text = { Text("Clear page (undoable)") },
                    onClick = { page.commit(emptyList()); cs.clearSelection(); menu = false },
                )
            }
        }
        IconBtn(Ic.FOCUS, onFocus, size = 48.dp)
        // Leaving the notebook lives alone at the far end: a labelled button, a gap and a divider away from everything else.
        Spacer(Modifier.width(8.dp))
        Sep()
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(UiSubtle).clickable(onClick = onBack)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            InkIcon(Ic.BOOKS, UiInk, 22.dp)
            Text("Library", color = UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun ToolDock(
    ts: ToolState, popoverOpen: Boolean, penErase: Boolean,
    onPick: (Tool) -> Unit, onColor: () -> Unit, modifier: Modifier = Modifier, flat: Boolean = false,
) {
    val shown = if (penErase) Tool.ERASER else ts.tool
    Row(
        (if (flat) modifier else modifier.shadow(10.dp, RoundedCornerShape(26.dp)).clip(RoundedCornerShape(26.dp))
            .background(UiSurface)).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconBtn(Ic.PEN, { onPick(Tool.PEN) }, active = shown == Tool.PEN, size = 48.dp)
        IconBtn(Ic.MARKER, { onPick(Tool.MARKER) }, active = shown == Tool.MARKER, size = 48.dp)
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (penErase) Color(0xFFE53935) else Color.Transparent)) {
            IconBtn(Ic.ERASER, { onPick(Tool.ERASER) }, active = shown == Tool.ERASER && !penErase, size = 48.dp)
            if (penErase) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { InkIcon(Ic.ERASER, Color.White, 24.dp) }
        }
        IconBtn(Ic.LASSO, { onPick(Tool.LASSO) }, active = shown == Tool.LASSO, size = 48.dp)
        if (shown == Tool.PEN || shown == Tool.MARKER) {
            Sep()
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(Color(ts.color))
                    .border(BorderStroke(if (popoverOpen) 3.dp else 1.dp, if (popoverOpen) ACCENT else UiBorder), CircleShape)
                    .clickable(onClick = onColor),
            )
        }
    }
}

@Composable
fun ToolPopover(ts: ToolState, modifier: Modifier = Modifier) {
    val isEraser = ts.tool == Tool.ERASER
    Column(
        modifier.width(360.dp).shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
            .background(UiSurface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!isEraser) {
            for (row in PALETTE.toList().chunked(6)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (c in row) {
                        val sel = ts.color == c
                        Box(
                            Modifier.size(42.dp).clip(CircleShape).background(Color(c))
                                .border(
                                    if (sel) BorderStroke(3.dp, ACCENT) else BorderStroke(1.dp, UiOutline), CircleShape,
                                )
                                .clickable { ts.color = c },
                        )
                    }
                }
            }
        }
        val range = if (ts.tool == Tool.PEN) 1f..24f else 6f..60f
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (isEraser) "Eraser size" else "Size", color = UiMuted, fontSize = 13.sp, modifier = Modifier.width(78.dp))
            Slider(
                value = ts.size.coerceIn(range.start, range.endInclusive),
                onValueChange = { ts.size = it },
                valueRange = range,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.width(52.dp).height(52.dp), contentAlignment = Alignment.Center) {
                val d = (ts.size * if (ts.tool == Tool.PEN) 1f else 0.8f).coerceIn(2f, 50f)
                if (isEraser) {
                    Box(Modifier.size(d.dp).border(BorderStroke(1.5.dp, UiInk), CircleShape))
                } else {
                    Box(Modifier.size(d.dp).clip(CircleShape).background(Color(ts.color).copy(alpha = if (ts.tool == Tool.MARKER) 0.5f else 1f)))
                }
            }
        }
        if (isEraser) {
            Text("Erase", color = UiMuted, fontSize = 13.sp)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(UiSubtle).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((label, partial) in listOf("Whole stroke" to false, "Partial" to true)) {
                    val on = ts.eraserPartial == partial
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                            .background(if (on) ACCENT else Color.Transparent)
                            .clickable { ts.eraserPartial = partial }.padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, color = if (on) Color.White else UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Text(
                if (ts.eraserPartial) "Removes only the part under the circle."
                else "Removes the whole stroke the circle touches.",
                color = UiMuted, fontSize = 12.sp,
            )
            Text("Hold the S Pen button with any tool to erase.", color = UiMuted, fontSize = 12.sp)
        }
    }
}

@Composable
fun PagesDrawer(nb: Notebook, onClose: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(nb.current) {
        if (nb.current in nb.pages.indices) listState.animateScrollToItem(nb.current)
    }
    Column(
        modifier.width(212.dp).fillMaxHeight().shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))
            .background(UiSurface).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Pages", color = UiInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 6.dp))
            IconBtn(Ic.CLOSE, onClose, size = 38.dp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            IconBtn(Ic.PLUS, { nb.addPageAfterCurrent() }, size = 38.dp)
            IconBtn(Ic.COPY, { nb.duplicateCurrent() }, size = 38.dp)
            IconBtn(Ic.UP, { nb.moveCurrent(-1) }, enabled = nb.current > 0, size = 38.dp)
            IconBtn(Ic.DOWN, { nb.moveCurrent(1) }, enabled = nb.current < nb.pages.lastIndex, size = 38.dp)
            IconBtn(Ic.TRASH, onDelete, size = 38.dp)
        }
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(nb.pages) { i, p ->
                PageThumb(p, i, i == nb.current, nb.sheet()) { nb.current = i; nb.touch() }
            }
        }
    }
}

/** A page drawn whole into the space given: the sheet for paged notebooks, the writing for infinite ones. */
@Composable
fun PageCanvas(page: Page, sheet: Rect?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val strokes = page.strokes
        val b = unionBounds(strokes)
        val pad = 24f
        val r = sheet ?: if (b == null) Rect(0f, 0f, 1000f, 750f)
        else Rect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad)
        val s = min(size.width / r.width, size.height / r.height)
        val ox = (size.width - r.width * s) / 2f
        val oy = (size.height - r.height * s) / 2f
        drawRect(paperColor(page.paper))
        withTransform({
            translate(ox, oy)
            scale(s, s, Offset.Zero)
            translate(-r.left, -r.top)
        }) {
            if (sheet != null) {
                drawPaper(page.paper, page.pattern, r, s)
                drawPageDate(page.dateMs, page.paper, sheet)
            }
            for (ink in strokes) drawInk(ink)
        }
    }
}

/** The width-to-height ratio a page is shown at. */
fun pageAspect(sheet: Rect?): Float = if (sheet != null) sheet.width / sheet.height else 4f / 3f

@Composable
fun PageThumb(page: Page, index: Int, selected: Boolean, sheet: Rect?, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(pageAspect(sheet))
                .clip(RoundedCornerShape(10.dp))
                .border(
                    if (selected) BorderStroke(3.dp, ACCENT) else BorderStroke(1.dp, UiOutline),
                    RoundedCornerShape(10.dp),
                )
                .clickable(onClick = onClick),
        ) {
            PageCanvas(page, sheet, Modifier.fillMaxSize())
        }
        Text("${index + 1}", color = UiMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
fun TemplateDialog(nb: Notebook, page: Page, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var allPages by remember { mutableStateOf(false) }
    fun apply(pattern: Int? = null, paper: Int? = null) {
        val targets = if (allPages) nb.pages.toList() else listOf(page)
        targets.forEach { t ->
            if (pattern != null) t.pattern = pattern
            if (paper != null) t.paper = paper
            t.touchStyle()
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(26.dp), color = UiSurface) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Page style", color = UiInk, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("Layout", color = UiMuted, fontSize = 13.sp)
                for (row in (0 until PATTERN_NAMES.size).chunked(4)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (i in row) {
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier.fillMaxWidth().aspectRatio(1.3f).clip(RoundedCornerShape(12.dp))
                                        .border(
                                            if (page.pattern == i) BorderStroke(3.dp, ACCENT) else BorderStroke(1.dp, UiOutline),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable { apply(pattern = i) },
                                ) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        val s = size.width / 480f
                                        val vis = Rect(0f, 0f, 480f, size.height / s)
                                        withTransform({ scale(s, s, Offset.Zero) }) { drawPaper(page.paper, i, vis, s) }
                                    }
                                }
                                Text(PATTERN_NAMES[i], color = UiInk, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
                Text("Paper", color = UiMuted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PAPER_NAMES.forEachIndexed { i, n ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier.size(52.dp).clip(CircleShape).background(paperColor(i))
                                    .border(
                                        if (page.paper == i) BorderStroke(3.dp, ACCENT) else BorderStroke(1.dp, UiOutline),
                                        CircleShape,
                                    )
                                    .clickable { apply(paper = i) },
                            )
                            Text(n, color = UiInk, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
                Text("Date", color = UiMuted, fontSize = 13.sp)
                val hasSheet = nb.sheet() != null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Date in the top right", color = UiInk)
                        Text(
                            if (hasSheet) "New pages after a dated page get their own date automatically."
                            else "Needs a page size: Infinite notebooks have no top-right corner.",
                            color = UiMuted, fontSize = 12.sp,
                        )
                    }
                    androidx.compose.material3.Switch(
                        page.dateMs != 0L,
                        { on ->
                            // Pages don't know when they were made, so turning it on dates only this page (today);
                            // turning it off can clear every page.
                            if (on) page.dateMs = System.currentTimeMillis()
                            else (if (allPages) nb.pages.toList() else listOf(page)).forEach { it.dateMs = 0L }
                            page.touchStyle()
                        },
                        enabled = hasSheet,
                    )
                }
                if (page.dateMs != 0L) {
                    // Long or short; each choice shows this page's date written that way.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (short in listOf(false, true)) {
                            val on = DateStyle.short == short
                            Box(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) ACCENT else UiSubtle)
                                    .clickable { DateStyle.setShort(ctx, short) }.padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    formatPageDate(page.dateMs, short),
                                    color = if (on) androidx.compose.ui.graphics.Color.White else UiInk,
                                    fontSize = 14.sp, fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(allPages, { allPages = it })
                    Text("Apply to all pages", color = UiInk)
                    Spacer(Modifier.weight(1f))
                    TextButton(onDismiss) { Text("Done") }
                }
            }
        }
    }
}

@Composable
fun TextConvertDialog(strokes: List<Ink>, onApply: (String) -> Unit, onDismiss: () -> Unit) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Reading your handwriting…") }
    var error by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        loading = true; error = null
        try {
            status = if (Handwriting.isReady()) "Reading your handwriting…"
            else "Downloading the handwriting model (one time, needs internet)…"
            text = Handwriting.recognize(strokes)
            if (text.isBlank()) error = "No text recognised. Try writing a bit larger and clearer."
        } catch (e: Exception) {
            error = "Couldn't recognise it (${e.message ?: e.javaClass.simpleName}). " +
                "The first use needs internet to download the model."
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = UiSurface,
        title = { Text("Convert to text") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    loading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        Text(status)
                    }
                    error != null -> Text(error!!, color = UiWarn)
                    else -> {
                        Text("Check it, fix any mistakes, then replace your writing.", color = UiMuted, fontSize = 13.sp)
                        OutlinedTextField(text, { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (error != null) TextButton({ attempt++ }) { Text("Retry") }
                if (!loading && error == null) {
                    TextButton({ clipboard.setText(androidx.compose.ui.text.AnnotatedString(text)) }) { Text("Copy") }
                    TextButton({ onApply(text) }, enabled = text.isNotBlank()) { Text("Replace writing") }
                }
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ExportDialog(nb: Notebook, cs: CanvasState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasSel = cs.selected.isNotEmpty()
    var target by remember { mutableStateOf(if (hasSel) 0 else if (ExportWhole.enabled) 2 else 1) } // 0 selection, 1 page, 2 notebook
    var fmt by remember { mutableStateOf(0) } // 0 PNG, 1 PDF
    var withPaper by remember { mutableStateOf(!hasSel) }
    var busy by remember { mutableStateOf(false) }
    val effFmt = if (target == 2) 1 else fmt

    fun run(save: Boolean) {
        val page = nb.pages[nb.current]
        val sel = cs.selected
        val sheet = nb.sheet()
        val snaps = if (target == 2) nb.pages.map { PageSnap(it.strokes, it.paper, it.pattern, sheet, it.dateMs) }
        else listOf(
            PageSnap(
                if (target == 0) page.strokes.filter { it in sel } else page.strokes,
                page.paper, page.pattern, if (target == 0) null else sheet, page.dateMs,
            ),
        )
        val pad = if (target == 0) 16f else 24f
        busy = true
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.Default) {
                    if (effFmt == 0) {
                        val s = snaps[0]
                        Exporter.png(s.inks, s.paper, s.pattern, withPaper, s.sheet ?: Exporter.contentRect(s.inks, pad), s.sheet, s.dateMs)
                    } else Exporter.pdf(snaps, withPaper)
                }
                val ext = if (effFmt == 0) "png" else "pdf"
                val mime = if (effFmt == 0) "image/png" else "application/pdf"
                if (save) {
                    val msg = withContext(Dispatchers.IO) { Exporter.saveToDownloads(ctx, bytes, ext, mime) }
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                } else {
                    Exporter.share(ctx, bytes, ext, mime)
                }
                onDismiss()
            } catch (e: Throwable) {
                busy = false
                Toast.makeText(ctx, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    fun Opt(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected, onClick, enabled = enabled)
            Text(label)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = UiSurface,
        title = { Text("Export") },
        text = {
            Column {
                Text("What", fontWeight = FontWeight.Medium)
                Opt("Selection (${cs.selected.size} strokes)", target == 0, hasSel) { target = 0; withPaper = false }
                Opt("This page", target == 1) { target = 1 }
                Opt("Whole notebook (${nb.pages.size} pages, PDF)", target == 2) { target = 2 }
                Text("Format", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                Opt("PNG image", effFmt == 0, target != 2) { fmt = 0 }
                Opt("PDF document", effFmt == 1) { fmt = 1 }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Checkbox(withPaper, { withPaper = it })
                    Text("Include paper background")
                }
                if (busy) Text("Exporting…", modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            Row {
                TextButton({ run(save = true) }, enabled = !busy) { Text("Save to Downloads") }
                TextButton({ run(save = false) }, enabled = !busy) { Text("Share") }
            }
        },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}
