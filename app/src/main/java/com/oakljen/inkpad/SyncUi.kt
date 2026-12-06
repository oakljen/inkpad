package com.oakljen.inkpad

import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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

private val Warn = Color(0xFFB3261E)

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

/** The pill in the library header: shows backup/sync state and opens the dialog. */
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
        CloudSync.folderUri != null -> "Backed up · cloud synced"
        else -> "Backed up on device"
    }
    Row(
        Modifier.clip(RoundedCornerShape(14.dp))
            .background(if (warn) Color(0xFFFDE7E7) else UiSubtle)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        InkIcon(Ic.CLOUD, if (warn) Warn else UiInk, 22.dp)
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

    LaunchedEffect(tick) {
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

    when {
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
    val hasAccess = Backup.hasAccess()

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
                Text("Backup & sync", color = UiInk, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)

                // ---- on this device ----
                Text("On this tablet", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                if (hasAccess) {
                    Text(
                        "Every notebook is saved automatically to Documents/Inkpad. That folder survives uninstalling " +
                            "the app or clearing its data. Notebooks you delete go to Documents/Inkpad/Deleted.",
                        color = UiInk, fontSize = 14.sp,
                    )
                    val extra = listOf(Backup.status, if (Backup.lastAt > 0) "Last saved " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(Backup.lastAt)) else "")
                        .filter { it.isNotEmpty() }.joinToString(" · ")
                    if (extra.isNotEmpty()) Text(extra, color = if (extra.startsWith("Backup failed")) Warn else UiMuted, fontSize = 13.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({
                            scope.launch(Dispatchers.IO) {
                                // Force fresh copies of everything.
                                for (m in Library.list(ctx)) Store.load(Library.file(ctx, m.id))?.let { Backup.onSaved(it, Library.file(ctx, m.id)) }
                            }
                        }) { Text("Back up now") }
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

                // ---- Omni ----
                OmniSection()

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
    val now = UpdateCheck.available
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    val r = last ?: return
    // Slides in when an update is found and out again on "Later".
    AnimatedVisibility(
        visible = now != null,
        enter = fadeIn(tween(250)) + expandVertically(tween(300)),
        exit = fadeOut(tween(150)) + shrinkVertically(tween(220)),
    ) {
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
}

/** Omni notebooks: server address, device token, on/off, and a status line. */
@Composable
private fun OmniSection() {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf(OmniSync.url) }
    var token by remember { mutableStateOf(OmniSync.token) }
    val dirty = url.trim() != OmniSync.url || token.trim() != OmniSync.token
    Text("Omni notebooks", color = UiMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    Text(
        "Upload every notebook to your Omni server. Make a device token in Omni Settings and paste it here.",
        color = UiInk, fontSize = 14.sp,
    )
    OutlinedTextField(
        url, { url = it }, label = { Text("Omni address") }, singleLine = true,
        placeholder = { Text("https://") }, modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        token, { token = it }, label = { Text("Device token") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Sync to Omni", color = UiInk, modifier = Modifier.weight(1f))
        Switch(OmniSync.enabled, {
            if (dirty) OmniSync.configure(ctx, url, token)
            OmniSync.setEnabled(ctx, it)
            if (it) OmniSync.start(ctx)
        })
    }
    val s = OmniSync.status
    val bad = s.startsWith("Sync failed") || s.startsWith("Token rejected") || s.startsWith("Address")
    Text(
        listOf(s, OmniSync.describeLast()).filter { it.isNotEmpty() }.joinToString(" · "),
        color = if (bad) Warn else UiMuted, fontSize = 13.sp,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton({ OmniSync.configure(ctx, url, token) }, enabled = dirty) { Text("Save") }
        TextButton({
            if (dirty) OmniSync.configure(ctx, url, token)
            OmniSync.syncAll(ctx)
        }, enabled = !OmniSync.busy && OmniSync.enabled) { Text("Sync all now") }
    }
}
