package com.oakljen.inkpad

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog


@Composable
fun LibraryScreen(
    metas: List<Meta>,
    onOpen: (String) -> Unit,
    onCreate: (Notebook, Boolean) -> Unit,
    onRename: (String, String) -> Unit,
    onRecolor: (String, Int) -> Unit,
    onCoverIcon: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    var showNew by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Meta?>(null) }
    var recoloring by remember { mutableStateOf<Meta?>(null) }
    var symbolFor by remember { mutableStateOf<Meta?>(null) }
    var deleting by remember { mutableStateOf<Meta?>(null) }

    var showSync by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(UiLibraryBg).safeDrawingPadding().padding(horizontal = 28.dp, vertical = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text("Notebooks", color = UiInk, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (metas.size == 1) "1 notebook" else "${metas.size} notebooks",
                    color = UiMuted, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp, bottom = 18.dp),
                )
            }
            SyncChip { showSync = true }
        }
        UpdateBanner()
        BackupBanner(onChanged = onRefresh)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 170.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(16.dp))
                        .border(BorderStroke(2.dp, UiBorder), RoundedCornerShape(16.dp))
                        .clickable { showNew = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        InkIcon(Ic.PLUS, UiMuted, 36.dp)
                        Text("New notebook", color = UiMuted, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            items(metas, key = { it.id }) { m ->
                Cover(
                    m, onOpen = { onOpen(m.id) },
                    onRename = { renaming = m }, onRecolor = { recoloring = m }, onSymbol = { symbolFor = m }, onDelete = { deleting = m },
                )
            }
        }
    }

    if (showSync) SyncDialog(onChanged = onRefresh) { showSync = false }
    if (showNew) {
        NewNotebookDialog(
            defaultTitle = "Notebook ${metas.size + 1}",
            onDismiss = { showNew = false },
            onCreate = { n, sync -> showNew = false; onCreate(n, sync) },
        )
    }
    symbolFor?.let { m ->
        val file = Library.file(LocalContext.current, m.id)
        CoverIconPicker(
            current = readCoverFromFile(file),
            onPick = { onCoverIcon(m.id, it); symbolFor = null },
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
                TextButton({ onRename(m.id, text.trim().ifEmpty { m.title }); renaming = null }) { Text("Save") }
            },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
    recoloring?.let { m ->
        AlertDialog(
            onDismissRequest = { recoloring = null },
            containerColor = UiSurface,
            title = { Text("Cover colour") },
            text = { ColorRow(m.color) { onRecolor(m.id, it); recoloring = null } },
            confirmButton = { TextButton({ recoloring = null }) { Text("Close") } },
        )
    }
    deleting?.let { m ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = UiSurface,
            title = { Text("Delete “${m.title}”?") },
            text = { Text("This permanently deletes the notebook and its ${m.pages} page(s). It can't be undone.") },
            confirmButton = { TextButton({ onDelete(m.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Cover(m: Meta, onOpen: () -> Unit, onRename: () -> Unit, onRecolor: () -> Unit, onSymbol: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val symbol = remember(m.id, m.modifiedAt, CoverIcons.rev) { decodeCoverIcon(readCoverFromFile(Library.file(ctx, m.id))) }
    val base = Color(m.color)
    Box(
        Modifier.fillMaxWidth().aspectRatio(0.75f)
            .shadow(8.dp, RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 6.dp))
            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 6.dp))
            .background(base)
            .clickable(onClick = onOpen),
    ) {
        Box(Modifier.width(16.dp).fillMaxHeight().background(Color(0x2E000000)))
        Column(Modifier.fillMaxSize().padding(start = 30.dp, end = 14.dp, top = 18.dp, bottom = 16.dp)) {
            Text(
                m.title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.weight(1f))
            if (symbol !is CoverIcon.None) {
                Box(Modifier.fillMaxWidth().weight(2f), contentAlignment = Alignment.Center) {
                    CoverIconView(symbol, Color(0xEEFFFFFF), 72.dp)
                }
                Spacer(Modifier.weight(1f))
            }
            Text(
                "${m.pages} ${if (m.pages == 1) "page" else "pages"}",
                color = Color(0xDDFFFFFF), fontSize = 13.sp,
            )
            Text(FORMAT_NAMES.getOrElse(m.format) { "" }, color = Color(0xAAFFFFFF), fontSize = 12.sp)
        }
        Box(Modifier.align(Alignment.TopEnd)) {
            Box(
                Modifier.padding(4.dp).size(40.dp).clip(CircleShape).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) { InkIcon(Ic.MORE, Color.White, 22.dp) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                DropdownMenuItem(text = { Text("Cover symbol") }, onClick = { menu = false; onSymbol() })
                DropdownMenuItem(text = { Text("Cover colour") }, onClick = { menu = false; onRecolor() })
                DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun ColorRow(selected: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (c in COVER_COLORS) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                    .border(
                        if (c == selected) BorderStroke(3.dp, UiInk) else BorderStroke(1.dp, UiOutline), CircleShape,
                    )
                    .clickable { onPick(c) },
            )
        }
    }
}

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
private fun NewNotebookDialog(defaultTitle: String, onDismiss: () -> Unit, onCreate: (Notebook, Boolean) -> Unit) {
    var title by remember { mutableStateOf(defaultTitle) }
    var format by remember { mutableStateOf(FORMAT_SCREEN) }
    var pattern by remember { mutableStateOf(Page.PATTERN_LINED) }
    var paper by remember { mutableStateOf(0) }
    var color by remember { mutableStateOf(COVER_COLORS[0]) }
    var sync by remember { mutableStateOf(systemNewNotebookStart(SystemSync.syncNewByDefault)) }
    var symbol by remember { mutableStateOf("") }
    var pickSymbol by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(26.dp), color = UiSurface) {
            Column(
                Modifier.padding(22.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("New notebook", color = UiInk, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    title, { title = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth(),
                )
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
                Text("Cover", color = UiMuted, fontSize = 13.sp)
                ColorRow(color) { color = it }
                Text("Symbol", color = UiMuted, fontSize = 13.sp)
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(UiSubtle).clickable { pickSymbol = true }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val ic = decodeCoverIcon(symbol)
                    if (ic is CoverIcon.None) Text("None", color = UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    else CoverIconView(ic, UiInk, 26.dp)
                    Text("Choose…", color = UiMuted, fontSize = 14.sp)
                }
                if (pickSymbol) CoverIconPicker(symbol, { symbol = it; pickSymbol = false }, { pickSymbol = false })
                if (SystemSync.offersChoice) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sync with system", color = UiInk, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Switch(sync, { sync = it })
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onDismiss) { Text("Cancel") }
                    TextButton({
                        onCreate(Notebook.blank(title.trim().ifEmpty { defaultTitle }, color, format, pattern, paper).also { it.cover = symbol }, SystemSync.offersChoice && sync)
                    }) { Text("Create") }
                }
            }
        }
    }
}
