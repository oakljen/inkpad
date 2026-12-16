package com.oakljen.inkpad

import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val Warn get() = UiWarn

private fun installed(ctx: Context, pkg: String) =
    runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

/** Which cloud apps are on this tablet, e.g. "OneDrive and Google Drive". Empty if neither. */
private fun cloudAppsText(ctx: Context): String {
    val names = buildList {
        if (installed(ctx, "com.microsoft.skydrive")) add("OneDrive")
        if (installed(ctx, "com.google.android.apps.docs")) add("Google Drive")
    }
    return names.joinToString(" and ")
}

/** Increments every time the app comes back to the foreground (e.g. returning from a Settings page). */
@Composable
private fun resumeTick(): Int {
    val activity = LocalContext.current as? ComponentActivity
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        activity?.lifecycle?.addObserver(obs)
        onDispose { activity?.lifecycle?.removeObserver(obs) }
    }
    return tick
}

/** The Settings pill in the library header: flags backup/sync problems, otherwise just says "Settings". */
@Composable
fun SyncChip(onClick: () -> Unit) {
    resumeTick()
    val hasAccess = Backup.hasAccess()
    val cloudFail = CloudSync.status.startsWith("Sync failed")
    val backupFail = Backup.status.startsWith("Backup failed")
    val warn = !hasAccess || cloudFail || backupFail
    val label = when {
        !hasAccess -> "Back up notes"
        backupFail -> "Backup problem"
        cloudFail -> "Sync problem"
        CloudSync.busy -> "Syncing…"
        else -> "Settings"
    }
    Row(
        Modifier.clip(RoundedCornerShape(14.dp))
            .background(if (warn) UiWarnBg else UiSubtle)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        InkIcon(if (warn) Ic.CLOUD else Ic.TUNE, if (warn) Warn else UiInk, 22.dp)
        Text(label, color = if (warn) Warn else UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun BannerCard(title: String, body: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 18.dp)
            .clip(RoundedCornerShape(18.dp)).background(UiSurface)
            .border(BorderStroke(1.5.dp, ACCENT.copy(alpha = 0.5f)), RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            InkIcon(Ic.CLOUD, ACCENT, 24.dp)
            Text(title, color = UiInk, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(body, color = UiMuted, fontSize = 14.sp)
        content()
    }
}

/**
 * First-run prompts at the top of the library, one at a time:
 * 1. allow the on-device backup folder, 2. restore notebooks found there, 3. offer a cloud copy.
 */
@Composable
fun BackupBanner(onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = resumeTick()
    var access by remember { mutableStateOf(Backup.hasAccess()) }
    var restorable by remember { mutableStateOf(emptyList<Restorable>()) }
    var hideAccess by remember { mutableStateOf(false) }
    var hideRestore by remember { mutableStateOf(false) }
    var picked by remember { mutableIntStateOf(0) }

    LaunchedEffect(tick, picked) {
        access = Backup.hasAccess()
        if (access) {
            withContext(Dispatchers.IO) {
                Backup.backupAll(ctx) // makes sure every notebook has a current copy in Documents/Inkpad
                restorable = Backup.restorable(ctx)
            }
        } else restorable = emptyList()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { CloudSync.setFolder(ctx, uri); CloudSync.syncAll(ctx) }
    }
    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && Backup.setFolder(uri)) picked++
    }

    when {
        !access && !hideAccess && Backup.picksFolder -> BannerCard(
            "Protect your notes",
            "Inkpad can keep a copy of every notebook in a folder on this tablet, such as Documents/Inkpad. It " +
                "survives uninstalling the app or clearing its data. Tap Choose folder, open or make the folder, " +
                "then tap Use this folder.",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton({ hideAccess = true }) { Text("Not now") }
                TextButton({ backupPicker.launch(Backup.pickerStart) }) { Text("Choose folder") }
            }
        }

        !access && !hideAccess -> BannerCard(
            "Protect your notes",
            "Inkpad can keep a copy of every notebook in Documents/Inkpad on this tablet. It survives uninstalling " +
                "the app or clearing its data. Android needs you to switch on “Allow access to manage all files” " +
                "for Inkpad: tap Allow, flip the switch, then come back.",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton({ hideAccess = true }) { Text("Not now") }
                TextButton({ ctx.startActivity(Backup.accessIntent(ctx)) }) { Text("Allow") }
            }
        }

        access && restorable.isNotEmpty() && !hideRestore -> BannerCard(
            "Found ${restorable.size} ${if (restorable.size == 1) "notebook" else "notebooks"} in your backup",
            restorable.take(4).joinToString(", ") { it.title } + (if (restorable.size > 4) "…" else "") +
                ". These aren't in the app right now. Restore them?",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton({ hideRestore = true }) { Text("Ignore") }
                TextButton({
                    val items = restorable
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { Backup.restore(ctx, items) }
                        Toast.makeText(ctx, "Restored $n ${if (n == 1) "notebook" else "notebooks"}", Toast.LENGTH_SHORT).show()
                        restorable = emptyList()
                        onChanged()
                    }
                }) { Text("Restore") }
            }
        }

        access && CloudSync.folderUri == null && !CloudSync.promptDismissed -> {
            val apps = cloudAppsText(ctx)
            BannerCard(
                "Also keep a copy in the cloud?",
                "Your notes are saved on this tablet. Sync that backup to a cloud folder as well, so it's safe if the " +
                    "tablet is lost and shows up on your computer." +
                    (if (apps.isNotEmpty()) " $apps ${if (apps.contains(" and ")) "are" else "is"} on this tablet." else "") +
                    " In the picker, open the ☰ menu to choose where.",
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton({ CloudSync.dismissPrompt(ctx) }) { Text("Not now") }
                    TextButton({ picker.launch(null) }) { Text("Choose cloud folder") }
                }
            }
        }
    }
}

@Composable
fun SyncDialog(onChanged: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    resumeTick()
    val hasAccess = Backup.hasAccess() // the chosen folder is Compose state, so this updates once one is picked

    val backupPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && Backup.setFolder(uri)) scope.launch(Dispatchers.IO) { Backup.backupAll(ctx) }
    }
    val cloudPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) { CloudSync.setFolder(ctx, uri); CloudSync.syncAll(ctx) }
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            val n = withContext(Dispatchers.IO) { Backup.restoreFromTree(ctx, uri) }
            Toast.makeText(
                ctx, if (n > 0) "Restored $n ${if (n == 1) "notebook" else "notebooks"}" else "No new notebooks found in that folder",
                Toast.LENGTH_LONG,
            ).show()
            onChanged()
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(26.dp), color = UiSurface, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(
                Modifier.padding(22.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Settings", color = UiInk, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)

                // ---- appearance ----
                Text("Appearance", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    THEME_NAMES.forEachIndexed { i, n ->
                        val on = AppTheme.mode == i
                        Box(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(if (on) ACCENT else UiSubtle)
                                .clickable { AppTheme.setMode(ctx, i) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        ) { Text(n, color = if (on) Color.White else UiInk, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                    }
                }

                // ---- covers ----
                var coverNote by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Cover colours from names", color = UiInk)
                        Text("For notebooks whose colour you haven't picked yourself", color = UiMuted, fontSize = 12.sp)
                    }
                    Switch(CoverPrefs.nameColours, { on ->
                        CoverPrefs.setNameColours(ctx, on); CoverPrefs.markIntroSeen(ctx)
                        coverNote = (if (on) "Covers take their colour from their name." else "Covers show their own colours again.") to
                            { CoverPrefs.setNameColours(ctx, !on) }
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Patterns on covers", color = UiInk, modifier = Modifier.weight(1f))
                    Switch(CoverPrefs.patterns, { on ->
                        CoverPrefs.setPatterns(ctx, on); CoverPrefs.markIntroSeen(ctx)
                        coverNote = (if (on) "Covers show patterns." else "Covers are plain.") to { CoverPrefs.setPatterns(ctx, !on) }
                    })
                }
                coverNote?.let { (msg, undo) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(UiSubtle).padding(start = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(msg, color = UiInk, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        TextButton({ undo(); coverNote = null }) { Text("Undo", fontWeight = FontWeight.Medium) }
                    }
                }

                HorizontalDivider(color = UiOutline)

                // ---- notebooks ----
                Text("Notebooks", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Export button sends the whole notebook", color = UiInk, modifier = Modifier.weight(1f))
                    Switch(ExportWhole.enabled, { ExportWhole.setEnabled(ctx, it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("New page each day", color = UiInk, modifier = Modifier.weight(1f))
                    Switch(DailyPage.enabled, { DailyPage.setEnabled(ctx, it) })
                }

                HorizontalDivider(color = UiOutline)

                // ---- on this device ----
                Text("On this tablet", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (hasAccess) {
                    Text(
                        "Every notebook is saved automatically to ${Backup.where}. That folder survives uninstalling " +
                            "the app or clearing its data. Notebooks you delete stay in Recently deleted for 30 days, and " +
                            "their copies move to ${Backup.where}/Deleted.",
                        color = UiInk, fontSize = 14.sp,
                    )
                    val extra = listOf(Backup.status, if (Backup.lastAt > 0) "Last saved " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(Backup.lastAt)) else "")
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    if (extra.isNotEmpty()) Text(extra, color = if (extra.startsWith("Backup failed")) Warn else UiMuted, fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (Backup.picksFolder) TextButton({ backupPicker.launch(Backup.pickerStart) }) { Text("Change folder") }
                        TextButton({
                            scope.launch(Dispatchers.IO) {
                                // Force fresh copies of everything.
                                for (m in Library.list(ctx)) Store.load(Library.file(ctx, m.id))?.let { Backup.onSaved(it, Library.file(ctx, m.id)) }
                            }
                        }) { Text("Back up now") }
                    }
                } else if (Backup.picksFolder) {
                    Text(
                        "Not backed up yet. Choose a folder on this tablet, such as Documents/Inkpad, and Inkpad keeps " +
                            "a copy of every notebook there.",
                        color = Warn, fontSize = 14.sp,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ backupPicker.launch(Backup.pickerStart) }) { Text("Choose folder") }
                    }
                } else {
                    Text(
                        "Not backed up yet. Allow Inkpad to keep a copy in Documents/Inkpad: tap Allow, switch on " +
                            "“Allow access to manage all files”, then come back.",
                        color = Warn, fontSize = 14.sp,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ ctx.startActivity(Backup.accessIntent(ctx)) }) { Text("Allow") }
                    }
                }

                HorizontalDivider(color = UiOutline)

                // ---- cloud copy ----
                Text("Cloud copy", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (CloudSync.folderUri == null) {
                    val apps = cloudAppsText(ctx)
                    Text(
                        "Sync to a cloud folder (OneDrive, Google Drive, …). Each notebook goes there as a PDF to read on " +
                            "your computer, plus a restorable copy in a “Backup” subfolder." +
                            (if (apps.isNotEmpty()) " Found on this tablet: $apps." else "") +
                            " In the picker, open the ☰ menu to choose where.",
                        color = UiInk, fontSize = 14.sp,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ cloudPicker.launch(null) }) { Text("Choose cloud folder") }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        InkIcon(Ic.CLOUD, UiInk, 22.dp)
                        Text(CloudSync.folderName ?: "Selected folder", color = UiInk, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sync automatically", color = UiInk, modifier = Modifier.weight(1f))
                        Switch(CloudSync.enabled, { CloudSync.setEnabled(ctx, it) })
                    }
                    val s = CloudSync.status
                    Text(
                        listOf(s, CloudSync.describeLast()).filter { it.isNotEmpty() }.joinToString(" · "),
                        color = if (s.startsWith("Sync failed")) Warn else UiMuted, fontSize = 13.sp,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ CloudSync.stop(ctx) }) { Text("Stop") }
                        TextButton({ cloudPicker.launch(null) }) { Text("Change folder") }
                        TextButton({ CloudSync.syncAll(ctx) }, enabled = !CloudSync.busy) { Text("Sync now") }
                    }
                }

                HorizontalDivider(color = UiOutline)

                // ---- your own system ----
                SystemSection()

                HorizontalDivider(color = UiOutline)

                // ---- restore ----
                Text("Restore", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Bring back notebooks from any folder with Inkpad backup files, such as the cloud folder’s “Backup” " +
                        "subfolder. Notebooks already in the app are left alone.",
                    color = UiInk, fontSize = 14.sp,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton({ restorePicker.launch(null) }) { Text("Restore from a folder…") }
                    TextButton(onDismiss) { Text("Done") }
                }
            }
        }
    }
}

/** "Update found": points to the GitHub release page; no auto-install. */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val r = UpdateCheck.available ?: return
    BannerCard(
        "Update found: ${r.tag}",
        "A newer Inkpad is on GitHub (you have ${UpdateCheck.installedVersion(ctx)}). Open the release page to download it.",
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton({ UpdateCheck.dismiss() }) { Text("Later") }
            TextButton({ UpdateCheck.open(ctx, r) }) { Text("Open GitHub") }
        }
    }
}

/** Sync with system URL: server address, device token, on/off, and a status line. */
@Composable
private fun SystemSection() {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf(SystemSync.url) }
    var token by remember { mutableStateOf(SystemSync.token) }
    val dirty = url.trim() != SystemSync.url || token.trim() != SystemSync.token
    Text("Sync with system URL", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    Text(
        "Upload your notebooks to your own server. Paste its web address and a device token from its settings. You choose which notebooks sync.",
        color = UiInk, fontSize = 14.sp,
    )
    OutlinedTextField(
        url, { url = it }, label = { Text("System URL") }, singleLine = true,
        placeholder = { Text("https://") }, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        token, { token = it }, label = { Text("Device token") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Sync with system URL", color = UiInk, modifier = Modifier.weight(1f))
        Switch(SystemSync.enabled, {
            if (dirty) SystemSync.configure(ctx, url, token)
            SystemSync.setEnabled(ctx, it)
            if (it) SystemSync.start(ctx)
        })
    }
    if (SystemSync.enabled) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Turn on for new notebooks", color = UiInk, modifier = Modifier.weight(1f))
            Switch(SystemSync.syncNewByDefault, { SystemSync.setSyncNewByDefault(ctx, it) })
        }
    }
    val s = SystemSync.status
    val bad = s.startsWith("Sync failed") || s.startsWith("Token rejected") || s.startsWith("Address")
    Text(
        listOf(s, SystemSync.describeLast()).filter { it.isNotEmpty() }.joinToString(" · "),
        color = if (bad) Warn else UiMuted, fontSize = 13.sp,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton({ SystemSync.configure(ctx, url, token) }, enabled = dirty) { Text("Save") }
        TextButton({
            if (dirty) SystemSync.configure(ctx, url, token)
            SystemSync.syncAll(ctx)
        }, enabled = !SystemSync.busy && SystemSync.enabled) { Text("Sync all now") }
    }
}
