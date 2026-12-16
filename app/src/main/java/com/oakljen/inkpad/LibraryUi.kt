package com.oakljen.inkpad

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** The library's sort order, remembered across launches. */
object LibraryPrefs {
    private const val PREFS = "library"
    var sort by mutableStateOf(SortOrder.RECENT)
        private set

    fun load(ctx: Context) {
        val i = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("sort", 0)
        sort = SortOrder.entries.getOrElse(i) { SortOrder.RECENT }
    }

    fun setSort(ctx: Context, s: SortOrder) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("sort", s.ordinal).apply()
        sort = s
    }
}

/** A change that can be taken back from the bar at the bottom of the library. */
private class Undo(val message: String, val action: () -> Unit)

@Composable
fun LibraryScreen(
    metas: List<Meta>,
    lastClosedId: String?,
    onOpen: (id: String, page: Int?) -> Unit,
    onCreate: (Notebook, Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    var query by rememberSaveable { mutableStateOf("") }
    var shelf by rememberSaveable { mutableStateOf<String?>(null) }
    var trashView by rememberSaveable { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var trash by remember { mutableStateOf(emptyList<Trashed>()) }
    var undo by remember { mutableStateOf<Undo?>(null) }

    var showNew by remember { mutableStateOf(false) }
    var showSync by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Meta?>(null) }
    var styling by remember { mutableStateOf<Meta?>(null) }
    var symbolFor by remember { mutableStateOf<Meta?>(null) }
    var previewing by remember { mutableStateOf<Meta?>(null) }
    var moving by remember { mutableStateOf<List<String>?>(null) }
    var newShelf by remember { mutableStateOf(false) }
    var renamingShelf by remember { mutableStateOf<String?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    var confirmForever by remember { mutableStateOf<Trashed?>(null) }

    LaunchedEffect(metas) { trash = withContext(Dispatchers.IO) { Library.trashed(ctx) } }
    LaunchedEffect(undo) { if (undo != null) { delay(7000); undo = null } }

    val shelves = remember(metas) { shelvesOf(metas) }
    // A shelf that was renamed or emptied: show everything instead of an empty view.
    LaunchedEffect(shelves) { if (shelf != null && shelves.none { it.first == shelf }) shelf = null }
    val shown = remember(metas, query, shelf, LibraryPrefs.sort, lastClosedId) {
        arrangeLibrary(metas, query, shelf, LibraryPrefs.sort, lastClosedId)
    }
    val byId = remember(metas) { metas.associateBy { it.id } }
    // Selected notebooks that are gone (deleted elsewhere) drop out of the selection.
    LaunchedEffect(byId) { selected = selected.filterTo(HashSet()) { it in byId } }

    fun endSelection() { selecting = false; selected = emptySet() }
    BackHandler(enabled = selecting || trashView) { if (selecting) endSelection() else trashView = false }

    /** File work off the main thread, then a fresh list. */
    fun work(block: () -> Unit) {
        scope.launch { withContext(Dispatchers.IO) { runCatching(block) }; onRefresh() }
    }

    fun setProps(ids: Collection<String>, change: (NotebookProps) -> NotebookProps) =
        work { ids.forEach { id -> Library.update(ctx, id) { it.props = change(it.props) } } }

    fun delete(ids: List<String>) {
        val one = ids.singleOrNull()?.let { byId[it]?.title }
        work { ids.forEach { Library.delete(ctx, it) } }
        undo = Undo(if (one != null) "“$one” moved to Recently deleted" else "${ids.size} notebooks moved to Recently deleted") {
            work { ids.forEach { Library.restore(ctx, it) } }
        }
    }

    fun moveToShelf(ids: List<String>, target: String) {
        val before = ids.associateWith { byId[it]?.props?.shelf ?: "" }
        setProps(ids) { it.copy(shelf = target) }
        val what = if (ids.size == 1) "“${byId[ids[0]]?.title}”" else "${ids.size} notebooks"
        undo = Undo(if (target.isEmpty()) "$what taken off the shelf" else "$what moved to $target") {
            work { before.forEach { (id, s) -> Library.update(ctx, id) { it.props = it.props.copy(shelf = s) } } }
        }
    }

    fun togglePin(ids: Collection<String>) {
        val pin = ids.any { byId[it]?.props?.pinned != true }
        setProps(ids) { it.copy(pinned = pin) }
    }

    fun shelfIds(name: String) = metas.filter { it.props.shelf == name }.map { it.id }

    Box(Modifier.fillMaxSize().background(UiLibraryBg)) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 28.dp, end = 28.dp, top = 20.dp)) {
            if (selecting) {
                SelectionBar(
                    count = selected.size,
                    allPinned = selected.isNotEmpty() && selected.all { byId[it]?.props?.pinned == true },
                    onClose = ::endSelection,
                    onSelectAll = { selected = shown.map { it.id }.toSet() },
                    onPin = { togglePin(selected); endSelection() },
                    onMove = { moving = selected.toList() },
                    onDelete = { delete(selected.toList()); endSelection() },
                )
            } else {
                Header(
                    title = if (trashView) "Recently deleted" else "Notebooks",
                    subtitle = when {
                        trashView -> "Notebooks here are deleted for good after $TRASH_DAYS days"
                        query.isNotBlank() -> "${shown.size} of ${metas.size} ${if (metas.size == 1) "notebook" else "notebooks"}"
                        shelf != null -> "${shown.size} ${if (shown.size == 1) "notebook" else "notebooks"} on this shelf"
                        else -> if (metas.size == 1) "1 notebook" else "${metas.size} notebooks"
                    },
                    trashView = trashView,
                    query = query, onQuery = { query = it },
                    canEmpty = trash.isNotEmpty(),
                    onEmpty = { confirmEmpty = true },
                    onSelect = { selecting = true },
                    onSettings = { showSync = true },
                )
                ShelfRow(
                    total = metas.size, shelves = shelves, current = shelf, trashView = trashView, trashCount = trash.size,
                    onPick = { shelf = it; trashView = false },
                    onTrash = { trashView = true },
                    onNewShelf = { newShelf = true },
                    onRenameShelf = { renamingShelf = it },
                    onRemoveShelf = { name ->
                        val ids = shelfIds(name)
                        setProps(ids) { it.copy(shelf = "") }
                        shelf = null
                        undo = Undo("Shelf “$name” removed. Its notebooks are still here.") {
                            setProps(ids) { it.copy(shelf = name) }
                        }
                    },
                )
            }
            if (!trashView && !selecting) {
                UpdateBanner()
                BackupBanner(onChanged = onRefresh)
                if (!CoverPrefs.introSeen && metas.isNotEmpty()) {
                    IntroBanner(
                        onKeep = { CoverPrefs.markIntroSeen(ctx) },
                        onUndo = {
                            CoverPrefs.setNameColours(ctx, false); CoverPrefs.setPatterns(ctx, false); CoverPrefs.markIntroSeen(ctx)
                            undo = Undo("Covers are back to how they were. You can turn this on in Settings.") {
                                CoverPrefs.setNameColours(ctx, true); CoverPrefs.setPatterns(ctx, true)
                            }
                        },
                    )
                }
            }

            if (trashView) {
                TrashGrid(
                    trash,
                    onRestore = { t -> work { Library.restore(ctx, t.meta.id) } },
                    onDeleteForever = { confirmForever = it },
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 170.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
                    contentPadding = PaddingValues(bottom = 96.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (!selecting) item { NewTile { showNew = true } }
                    if (shown.isEmpty() && query.isNotBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                "No notebooks match “${query.trim()}”", color = UiMuted, fontSize = 15.sp,
                                modifier = Modifier.padding(top = 24.dp),
                            )
                        }
                    }
                    items(shown, key = { it.id }) { m ->
                        Cover(
                            m, selecting = selecting, selected = m.id in selected,
                            onClick = {
                                if (selecting) selected = if (m.id in selected) selected - m.id else selected + m.id
                                else onOpen(m.id, null)
                            },
                            onHold = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); previewing = m },
                            onRename = { renaming = m },
                            onStyle = { styling = m },
                            onSymbol = { symbolFor = m },
                            onPin = { togglePin(listOf(m.id)) },
                            onMove = { moving = listOf(m.id) },
                            onDuplicate = { work { Library.duplicate(ctx, m.id, copyTitle(m.title, metas.map { it.title })) } },
                            onSelect = { selecting = true; selected = setOf(m.id) },
                            onDelete = { delete(listOf(m.id)) },
                        )
                    }
                }
            }
        }
        undo?.let { u ->
            UndoBar(u.message, Modifier.align(Alignment.BottomCenter)) { u.action(); undo = null }
        }
    }

    // ---- dialogs ----
    if (showSync) SyncDialog(onChanged = onRefresh) { showSync = false }
    if (showNew) {
        NewNotebookDialog(
            defaultTitle = "Notebook ${metas.size + 1}",
            shelves = shelves.map { it.first },
            initialShelf = shelf ?: "",
            onDismiss = { showNew = false },
            onCreate = { n, sync -> showNew = false; onCreate(n, sync) },
        )
    }
    previewing?.let { m ->
        NotebookPreview(
            m,
            onOpen = { page -> previewing = null; onOpen(m.id, page) },
            onSelect = { previewing = null; selecting = true; selected = selected + m.id },
            onDismiss = { previewing = null },
        )
    }
    styling?.let { m ->
        CoverStyleDialog(
            m.title, m.color, m.props, m.cover,
            onDone = { c, p -> styling = null; work { Library.update(ctx, m.id) { it.color = c; it.props = p } } },
            onDismiss = { styling = null },
        )
    }
    symbolFor?.let { m ->
        CoverIconPicker(
            current = m.cover,
            onPick = { enc -> symbolFor = null; work { Library.update(ctx, m.id) { it.cover = enc } }; CoverIcons.changed() },
            onDismiss = { symbolFor = null },
        )
    }
    renaming?.let { m ->
        var text by remember(m.id) { mutableStateOf(m.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            containerColor = UiSurface,
            title = { Text("Rename notebook") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val t = text.trim().ifEmpty { m.title }
                    renaming = null
                    work { Library.update(ctx, m.id) { it.title = t } }
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
    moving?.let { ids ->
        MoveToShelfDialog(
            count = ids.size,
            shelves = shelves.map { it.first },
            current = ids.map { byId[it]?.props?.shelf ?: "" }.distinct().singleOrNull(),
            onMove = { target -> moving = null; moveToShelf(ids, target); endSelection() },
            onDismiss = { moving = null },
        )
    }
    if (newShelf) {
        NewShelfDialog(
            metas.sortedWith { a, b -> naturalCompare(a.title, b.title) },
            taken = shelves.map { it.first },
            onCreate = { name, ids -> newShelf = false; moveToShelf(ids, name); shelf = name; trashView = false },
            onDismiss = { newShelf = false },
        )
    }
    renamingShelf?.let { old ->
        var text by remember(old) { mutableStateOf(old) }
        AlertDialog(
            onDismissRequest = { renamingShelf = null },
            containerColor = UiSurface,
            title = { Text("Rename shelf") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    renamingShelf = null
                    val new = cleanShelfName(text)
                    if (new.isNotEmpty() && new != old) {
                        val ids = shelfIds(old)
                        setProps(ids) { it.copy(shelf = new) }
                        if (shelf == old) shelf = new
                        undo = Undo("Shelf renamed to “$new”") { setProps(ids) { it.copy(shelf = old) } }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton({ renamingShelf = null }) { Text("Cancel") } },
        )
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            containerColor = UiSurface,
            title = { Text("Empty Recently deleted?") },
            text = { Text("${trash.size} ${if (trash.size == 1) "notebook is" else "notebooks are"} deleted for good. This can't be undone.") },
            confirmButton = { TextButton({ confirmEmpty = false; work { Library.emptyTrash(ctx) } }) { Text("Delete for good", color = UiWarn) } },
            dismissButton = { TextButton({ confirmEmpty = false }) { Text("Cancel") } },
        )
    }
    confirmForever?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmForever = null },
            containerColor = UiSurface,
            title = { Text("Delete “${t.meta.title}” for good?") },
            text = { Text("Its ${t.meta.pages} ${if (t.meta.pages == 1) "page" else "pages"} can't be brought back.") },
            confirmButton = {
                TextButton({ confirmForever = null; work { Library.deleteForever(ctx, t.meta.id) } }) { Text("Delete for good", color = UiWarn) }
            },
            dismissButton = { TextButton({ confirmForever = null }) { Text("Cancel") } },
        )
    }
}

// ---- header and bars ----

@Composable
private fun ToolChip(label: String, icon: Ic?, tint: Color = UiInk, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(UiSubtle).clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) InkIcon(icon, tint, 20.dp)
        Text(label, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun Header(
    title: String, subtitle: String, trashView: Boolean,
    query: String, onQuery: (String) -> Unit,
    canEmpty: Boolean, onEmpty: () -> Unit,
    onSelect: () -> Unit, onSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    var sortMenu by remember { mutableStateOf(false) }
    val titleBlock = @Composable { m: Modifier ->
        Column(m) {
            Text(title, color = UiInk, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(subtitle, color = UiMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val tools = @Composable {
        if (trashView) {
            if (canEmpty) ToolChip("Empty", Ic.TRASH, tint = UiWarn, onClick = onEmpty)
        } else {
            Box {
                ToolChip(LibraryPrefs.sort.label, Ic.SORT) { sortMenu = true }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    for (s in SortOrder.entries) {
                        DropdownMenuItem(
                            text = { Text(s.label, fontWeight = if (s == LibraryPrefs.sort) FontWeight.SemiBold else FontWeight.Normal) },
                            leadingIcon = { if (s == LibraryPrefs.sort) InkIcon(Ic.CHECK, ACCENT, 20.dp) else Spacer(Modifier.size(20.dp)) },
                            onClick = { LibraryPrefs.setSort(ctx, s); sortMenu = false },
                        )
                    }
                }
            }
            ToolChip("Select", Ic.SELECT, onClick = onSelect)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        if (maxWidth >= 760.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                titleBlock(Modifier.weight(1f))
                if (!trashView) SearchField(query, onQuery, Modifier.width(280.dp))
                tools()
                SyncChip(onSettings)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    titleBlock(Modifier.weight(1f))
                    SyncChip(onSettings)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!trashView) SearchField(query, onQuery, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    tools()
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier) {
    val focus = LocalFocusManager.current
    Row(
        modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(UiSubtle).padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InkIcon(Ic.SEARCH, UiMuted, 20.dp)
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) Text("Search notebooks", color = UiMuted, fontSize = 15.sp, maxLines = 1)
            BasicTextField(
                query, onChange, singleLine = true,
                textStyle = TextStyle(color = UiInk, fontSize = 15.sp),
                cursorBrush = SolidColor(ACCENT),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Box(Modifier.size(32.dp).clip(CircleShape).clickable { onChange(""); focus.clearFocus() }, contentAlignment = Alignment.Center) {
                InkIcon(Ic.CLOSE, UiMuted, 18.dp)
            }
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int, allPinned: Boolean,
    onClose: () -> Unit, onSelectAll: () -> Unit, onPin: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 18.dp).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            InkIcon(Ic.CLOSE, UiInk, 24.dp)
        }
        Text(
            if (count == 0) "Tap notebooks to select" else "$count selected",
            color = UiInk, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolChip("Select all", null, onClick = onSelectAll)
            ToolChip(if (allPinned) "Unpin" else "Pin", Ic.PIN, enabled = count > 0, onClick = onPin)
            ToolChip("Move to shelf", Ic.SHELF, enabled = count > 0, onClick = onMove)
            ToolChip("Delete", Ic.TRASH, tint = UiWarn, enabled = count > 0, onClick = onDelete)
        }
    }
}

@Composable
private fun ShelfRow(
    total: Int, shelves: List<Pair<String, Int>>, current: String?, trashView: Boolean, trashCount: Int,
    onPick: (String?) -> Unit, onTrash: () -> Unit, onNewShelf: () -> Unit,
    onRenameShelf: (String) -> Unit, onRemoveShelf: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        ShelfChip("All", total, on = current == null && !trashView) { onPick(null) }
        for ((name, n) in shelves) {
            val on = current == name && !trashView
            var menu by remember(name) { mutableStateOf(false) }
            Box {
                ShelfChip(name, n, on = on, icon = Ic.SHELF, more = on) { if (on) menu = true else onPick(name) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename shelf") }, onClick = { menu = false; onRenameShelf(name) })
                    DropdownMenuItem(text = { Text("Remove shelf") }, onClick = { menu = false; onRemoveShelf(name) })
                }
            }
        }
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).border(BorderStroke(1.5.dp, UiBorder), RoundedCornerShape(12.dp))
                .clickable(onClick = onNewShelf).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            InkIcon(Ic.PLUS, UiMuted, 18.dp)
            Text("New shelf", color = UiMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        if (trashCount > 0 || trashView) {
            Spacer(Modifier.width(8.dp))
            ShelfChip("Recently deleted", trashCount, on = trashView, icon = Ic.TRASH, onClick = onTrash)
        }
    }
}

@Composable
private fun ShelfChip(label: String, count: Int, on: Boolean, icon: Ic? = null, more: Boolean = false, onClick: () -> Unit) {
    val fg = if (on) Color.White else UiInk
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) ACCENT else UiSubtle).clickable(onClick = onClick)
            .padding(start = 12.dp, end = if (more) 8.dp else 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) InkIcon(icon, fg, 18.dp)
        Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text("$count", color = if (on) Color(0xCCFFFFFF) else UiMuted, fontSize = 13.sp)
        if (more) InkIcon(Ic.DOWN, fg, 18.dp)
    }
}

@Composable
private fun UndoBar(message: String, modifier: Modifier, onUndo: () -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp).widthIn(max = 640.dp)
            .shadow(12.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(Color(0xFF2B2B31))
            .padding(start = 18.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f, fill = false).padding(end = 12.dp))
        TextButton(onUndo) { Text("Undo", color = Color(0xFFAAB4F0), fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun IntroBanner(onKeep: () -> Unit, onUndo: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 18.dp)
            .clip(RoundedCornerShape(18.dp)).background(UiSurface)
            .border(BorderStroke(1.5.dp, ACCENT.copy(alpha = 0.5f)), RoundedCornerShape(18.dp))
            .padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 6.dp),
    ) {
        Text("Covers now have colours and patterns", color = UiInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Each notebook gets a colour and pattern from its name. Colours you picked yourself stay. " +
                "Change one from its ⋮ menu → Cover style, or switch this off in Settings.",
            color = UiMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp, end = 8.dp),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onUndo) { Text("Undo") }
            TextButton(onKeep) { Text("Keep", fontWeight = FontWeight.SemiBold) }
        }
    }
}

// ---- covers ----

@Composable
private fun NewTile(onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(16.dp))
            .border(BorderStroke(2.dp, UiBorder), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            InkIcon(Ic.PLUS, UiMuted, 36.dp)
            Text("New notebook", color = UiMuted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Cover(
    m: Meta, selecting: Boolean, selected: Boolean,
    onClick: () -> Unit, onHold: () -> Unit,
    onRename: () -> Unit, onStyle: () -> Unit, onSymbol: () -> Unit, onPin: () -> Unit,
    onMove: () -> Unit, onDuplicate: () -> Unit, onSelect: () -> Unit, onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val symbol = remember(m.cover) { decodeCoverIcon(m.cover) }
    CoverFace(
        m.look, m.title, symbol,
        Modifier.fillMaxWidth().aspectRatio(0.75f)
            .then(if (selected) Modifier.border(3.dp, ACCENT, CoverShape).padding(5.dp) else Modifier)
            .shadow(8.dp, CoverShape),
        footer = { s ->
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("${m.pages} ${if (m.pages == 1) "page" else "pages"}", color = Color(0xDDFFFFFF), fontSize = 13.sp * s)
                    Text(FORMAT_NAMES.getOrElse(m.format) { "" }, color = Color(0xAAFFFFFF), fontSize = 12.sp * s, maxLines = 1)
                }
                if (m.props.pinned) InkIcon(Ic.PIN, Color(0xE6FFFFFF), 18.dp * s)
            }
        },
        overlay = {
            // Inside the cover's clip, so the press ripple follows its shape.
            Box(Modifier.matchParentSize().combinedClickable(onClick = onClick, onLongClick = onHold))
            if (selecting) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).size(28.dp).clip(CircleShape)
                        .background(if (selected) ACCENT else Color(0x55000000))
                        .border(2.dp, Color.White, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { if (selected) InkIcon(Ic.CHECK, Color.White, 18.dp) }
            } else {
                Box(Modifier.align(Alignment.TopEnd)) {
                    Box(
                        Modifier.padding(4.dp).size(40.dp).clip(CircleShape).clickable { menu = true },
                        contentAlignment = Alignment.Center,
                    ) { InkIcon(Ic.MORE, Color.White, 22.dp) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Cover style") }, onClick = { menu = false; onStyle() })
                        DropdownMenuItem(text = { Text("Cover symbol") }, onClick = { menu = false; onSymbol() })
                        DropdownMenuItem(text = { Text(if (m.props.pinned) "Unpin" else "Pin to top") }, onClick = { menu = false; onPin() })
                        DropdownMenuItem(text = { Text("Move to shelf…") }, onClick = { menu = false; onMove() })
                        DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; onDuplicate() })
                        DropdownMenuItem(text = { Text("Select") }, onClick = { menu = false; onSelect() })
                        DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        },
    )
}

@Composable
private fun TrashGrid(items: List<Trashed>, onRestore: (Trashed) -> Unit, onDeleteForever: (Trashed) -> Unit) {
    if (items.isEmpty()) {
        Text("Nothing here. Deleted notebooks wait here for $TRASH_DAYS days.", color = UiMuted, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
        return
    }
    val now = remember(items) { System.currentTimeMillis() }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 170.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items, key = { it.meta.id }) { t ->
            var menu by remember { mutableStateOf(false) }
            val symbol = remember(t.meta.cover) { decodeCoverIcon(t.meta.cover) }
            Box {
                CoverFace(
                    t.meta.look, t.meta.title, symbol,
                    Modifier.fillMaxWidth().aspectRatio(0.75f).alpha(0.7f),
                    footer = { s ->
                        val left = trashDaysLeft(t.deletedAt, now)
                        Text(if (left <= 1) "Deleted for good tomorrow" else "$left days left", color = Color(0xDDFFFFFF), fontSize = 13.sp * s)
                    },
                    overlay = { Box(Modifier.matchParentSize().clickable { menu = true }) },
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Restore") }, onClick = { menu = false; onRestore(t) })
                    DropdownMenuItem(text = { Text("Delete for good") }, onClick = { menu = false; onDeleteForever(t) })
                }
            }
        }
    }
}

// ---- hold to preview ----

/** Shown when a cover is held: the notebook's pages, starting where it opens, to flip through and open at. */
@Composable
private fun NotebookPreview(m: Meta, onOpen: (Int) -> Unit, onSelect: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val nb by produceState<Notebook?>(null, m.id) { value = withContext(Dispatchers.IO) { Store.load(Library.file(ctx, m.id)) } }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(26.dp), color = UiSurface,
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.9f).widthIn(max = 1100.dp),
        ) {
            val loaded = nb
            if (loaded == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Opening…", color = UiMuted) }
            } else {
                PreviewPages(m, loaded, onOpen, onSelect, onDismiss)
            }
        }
    }
}

@Composable
private fun PreviewPages(m: Meta, nb: Notebook, onOpen: (Int) -> Unit, onSelect: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val count = nb.pages.size
    val pager = rememberPagerState(initialPage = nb.current.coerceIn(0, count - 1)) { count }
    val strip = rememberLazyListState()
    val sheet = nb.sheet()
    LaunchedEffect(pager.currentPage) { strip.animateScrollToItem((pager.currentPage - 3).coerceAtLeast(0)) }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverArtBox(m.look, Modifier.width(30.dp).aspectRatio(0.75f), shape = RoundedCornerShape(3.dp, 6.dp, 6.dp, 3.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(m.title, color = UiInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "Page ${pager.currentPage + 1} of $count · edited " +
                        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(m.modifiedAt)),
                    color = UiMuted, fontSize = 13.sp,
                )
            }
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                InkIcon(Ic.CLOSE, UiInk, 24.dp)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 24.dp) { i ->
                Box(Modifier.fillMaxSize().padding(horizontal = 40.dp), contentAlignment = Alignment.Center) {
                    PageCanvas(
                        nb.pages[i], sheet,
                        Modifier.aspectRatio(pageAspect(sheet), matchHeightConstraintsFirst = true)
                            .shadow(6.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp)),
                    )
                }
            }
            if (pager.currentPage > 0) {
                PagerArrow(Ic.LEFT, Modifier.align(Alignment.CenterStart)) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
            }
            if (pager.currentPage < count - 1) {
                PagerArrow(Ic.RIGHT, Modifier.align(Alignment.CenterEnd)) { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }
            }
        }
        if (count > 1) {
            LazyRow(state = strip, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                items(count) { i ->
                    Box(Modifier.width(if (pageAspect(sheet) >= 1f) 96.dp else 60.dp)) {
                        PageThumb(nb.pages[i], i, i == pager.currentPage, sheet) { scope.launch { pager.animateScrollToPage(i) } }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onSelect) { Text("Select") }
            Spacer(Modifier.width(8.dp))
            Button({ onOpen(pager.currentPage) }) { Text(if (count == 1) "Open" else "Open at page ${pager.currentPage + 1}") }
        }
    }
}

@Composable
private fun PagerArrow(icon: Ic, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(40.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(UiSurface).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { InkIcon(icon, UiInk, 22.dp) }
}

// ---- shelf dialogs ----

@Composable
private fun MoveToShelfDialog(count: Int, shelves: List<String>, current: String?, onMove: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = UiSurface,
        title = { Text(if (count == 1) "Move to shelf" else "Move $count notebooks to a shelf") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (s in listOf("") + shelves) {
                    val on = current == s
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) ACCENT.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { onMove(s) }.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        InkIcon(if (s.isEmpty()) Ic.BOOKS else Ic.SHELF, UiMuted, 20.dp)
                        Text(if (s.isEmpty()) "No shelf" else s, color = UiInk, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (on) InkIcon(Ic.CHECK, ACCENT, 20.dp)
                    }
                }
                Text("Or a new shelf", color = UiMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, singleLine = true, placeholder = { Text("e.g. School") }, modifier = Modifier.weight(1f))
                    TextButton({ cleanShelfName(name).takeIf { it.isNotEmpty() }?.let(onMove) }, enabled = cleanShelfName(name).isNotEmpty()) { Text("Move") }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun NewShelfDialog(metas: List<Meta>, taken: List<String>, onCreate: (String, List<String>) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    val clean = cleanShelfName(name)
    val exists = taken.any { it.equals(clean, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = UiSurface,
        title = { Text("New shelf") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                if (exists) Text("There's already a shelf called that. The notebooks you choose will join it.", color = UiMuted, fontSize = 12.sp)
                Text("Put these notebooks on it", color = UiMuted, fontSize = 13.sp)
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    for (m in metas) {
                        val on = m.id in chosen
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { chosen = if (on) chosen - m.id else chosen + m.id }.padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(on, { chosen = if (on) chosen - m.id else chosen + m.id })
                            CoverArtBox(m.look, Modifier.width(22.dp).aspectRatio(0.75f), shape = RoundedCornerShape(2.dp, 4.dp, 4.dp, 2.dp))
                            Text(m.title, color = UiInk, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 10.dp).weight(1f))
                            if (m.props.shelf.isNotEmpty()) Text(m.props.shelf, color = UiMuted, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onCreate(clean, chosen.toList()) }, enabled = clean.isNotEmpty() && chosen.isNotEmpty()) { Text("Create") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

// ---- new notebook ----

@Composable
private fun Choice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(if (selected) ACCENT else UiSubtle)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) Color.White else UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

@Composable
private fun NewNotebookDialog(
    defaultTitle: String, shelves: List<String>, initialShelf: String,
    onDismiss: () -> Unit, onCreate: (Notebook, Boolean) -> Unit,
) {
    var title by remember { mutableStateOf(defaultTitle) }
    var format by remember { mutableStateOf(FORMAT_SCREEN) }
    var pattern by remember { mutableStateOf(Page.PATTERN_LINED) }
    var paper by remember { mutableStateOf(0) }
    var color by remember { mutableStateOf(COVER_COLORS[0]) }
    var props by remember { mutableStateOf(NotebookProps(colorAuto = true, shelf = initialShelf)) }
    var sync by remember { mutableStateOf(systemNewNotebookStart(SystemSync.syncNewByDefault)) }
    var symbol by remember { mutableStateOf("") }
    var pickSymbol by remember { mutableStateOf(false) }
    var pickStyle by remember { mutableStateOf(false) }
    val name = title.trim().ifEmpty { defaultTitle }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(26.dp), color = UiSurface) {
            Column(
                Modifier.padding(22.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("New notebook", color = UiInk, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CoverPreview(name, color, props, symbol, Modifier.width(104.dp).aspectRatio(0.75f).shadow(6.dp, CoverShape))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            title, { title = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Choice("Cover style…", false) { pickStyle = true }
                            Row(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(UiSubtle).clickable { pickSymbol = true }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val ic = decodeCoverIcon(symbol)
                                Text("Symbol", color = UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                if (ic !is CoverIcon.None) CoverIconView(ic, UiInk, 20.dp)
                            }
                        }
                        Text(
                            if (props.colorAuto && props.pattern == PATTERN_AUTO) "The colour and pattern come from the name." else "Your own cover style.",
                            color = UiMuted, fontSize = 12.sp,
                        )
                    }
                }
                if (pickSymbol) CoverIconPicker(symbol, { symbol = it; pickSymbol = false }, { pickSymbol = false })
                if (pickStyle) {
                    CoverStyleDialog(name, color, props, symbol, onDone = { c, p -> color = c; props = p; pickStyle = false }, onDismiss = { pickStyle = false })
                }
                Text("Page size", color = UiMuted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FORMAT_NAMES.forEachIndexed { i, n -> Choice(n, format == i) { format = i } }
                }
                Text(
                    if (format == FORMAT_INFINITE) "An endless canvas on every page."
                    else if (format == FORMAT_SCREEN) "A page the size of this tablet's screen. It opens fitted to the screen."
                    else "A real A4 sheet. 100% zoom is true paper size, and PDFs export as A4.",
                    color = UiMuted, fontSize = 12.sp,
                )
                Text("Ruling", color = UiMuted, fontSize = 13.sp)
                for (row in (0 until PATTERN_NAMES.size).chunked(4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in row) Choice(PATTERN_NAMES[i], pattern == i) { pattern = i }
                    }
                }
                Text("Paper", color = UiMuted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PAPER_NAMES.forEachIndexed { i, n -> Choice(n, paper == i) { paper = i } }
                }
                if (shelves.isNotEmpty()) {
                    Text("Shelf", color = UiMuted, fontSize = 13.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Choice("None", props.shelf.isEmpty()) { props = props.copy(shelf = "") }
                        for (s in shelves) Choice(s, props.shelf == s) { props = props.copy(shelf = s) }
                    }
                }
                if (SystemSync.offersChoice) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sync with system", color = UiInk, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Switch(sync, { sync = it })
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onDismiss) { Text("Cancel") }
                    TextButton({
                        onCreate(
                            Notebook.blank(name, color, format, pattern, paper).also { it.cover = symbol; it.props = props },
                            SystemSync.offersChoice && sync,
                        )
                    }) { Text("Create") }
                }
            }
        }
    }
}
