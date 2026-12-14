package com.pornohax.client.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.pornohax.client.R
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Description as DescriptionOutlined
import androidx.compose.material.icons.outlined.Home as HomeOutlined
import androidx.compose.material.icons.outlined.People as PeopleOutlined
import androidx.compose.material.icons.outlined.Settings as SettingsOutlined
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.launch
import java.io.File
import kotlin.concurrent.thread

// TODO: pon aquí tus enlaces reales.
private const val GITHUB_URL = "https://github.com/DqrkNovaJS/Protohax-v1"
private const val DISCORD_URL = "https://discord.com"
private const val LICENSE_URL = "https://www.gnu.org/licenses/agpl-3.0.html"

private const val APP_NAME = "PornoHax"
private const val PREFS = "pornohax"

private enum class Dest(val label: String, val off: ImageVector, val on: ImageVector) {
    Dashboard("Dashboard", Icons.Outlined.HomeOutlined, Icons.Filled.Home),
    Configs("Configs", Icons.Outlined.DescriptionOutlined, Icons.Filled.Description),
    Accounts("Accounts", Icons.Outlined.PeopleOutlined, Icons.Filled.People),
    Settings("Settings", Icons.Outlined.SettingsOutlined, Icons.Filled.Settings),
}

// ───────────────────────── Estructura general ─────────────────────────

@Composable
fun PornoHaxApp(host: UiHost) {
    var dest by rememberSaveable { mutableStateOf(Dest.Dashboard) }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val select: (Dest) -> Unit = { d ->
        dest = d
        scope.launch { drawerState.close() }
    }
    val onMenu: (() -> Unit)? = null

    val content: @Composable () -> Unit = {
        when (dest) {
            Dest.Dashboard -> DashboardScreen(host, onMenu) { dest = Dest.Accounts }
            Dest.Configs -> ConfigsScreen(onMenu)
            Dest.Accounts -> AccountsScreen(host, onMenu)
            Dest.Settings -> SettingsScreen(onMenu)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                ModalDrawerSheet(drawerContainerColor = DrawerColor) { DrawerBody(dest, select) }
            },
        ) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(containerColor = DrawerColor, modifier = Modifier.fillMaxHeight()) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Icon(Icons.Filled.Menu, contentDescription = "Menu")
                    }
                    Column(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    ) {
                        Dest.values().forEach { d ->
                            NavigationRailItem(
                                selected = d == dest,
                                onClick = { select(d) },
                                icon = { Icon(if (d == dest) d.on else d.off, contentDescription = d.label) },
                                label = { Text(d.label) },
                                alwaysShowLabel = false,
                            )
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        }
    }
}

@Composable
private fun DrawerBody(current: Dest, onSelect: (Dest) -> Unit) {
    Column(Modifier.fillMaxHeight().padding(horizontal = 4.dp)) {
        Text(
            APP_NAME,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 28.dp, top = 24.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column {
                Dest.values().forEach { d ->
                    NavigationDrawerItem(
                        label = { Text(d.label) },
                        selected = d == current,
                        onClick = { onSelect(d) },
                        icon = { Icon(if (d == current) d.on else d.off, contentDescription = d.label) },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                    )
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    title: String,
    onMenu: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onMenu != null) {
            IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
private fun InfoCard(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Box(Modifier.padding(16.dp)) { content() }
    }
}

// ───────────────────────── Dashboard ─────────────────────────

@Composable
private fun DashboardScreen(host: UiHost, onMenu: (() -> Unit)?, goAccounts: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    var pkg by remember { mutableStateOf(prefs.getString("app_pkg", null)) }
    var menuOpen by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(APP_NAME, onMenu) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("About", fontWeight = FontWeight.Medium) },
                            onClick = { menuOpen = false; showAbout = true },
                        )
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (!host.hasAccount) {
                    InfoCard(onClick = goAccounts) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(12.dp))
                            Text("Sign in a Microsoft account to connect Xbox authenticated servers")
                        }
                    }
                }
                InfoCard(onClick = { showPicker = true }) {
                    Column {
                        Text("Select an Application", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            pkg?.let { appLabel(ctx, it) ?: it } ?: "No application selected",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Spacer(Modifier.height(88.dp))
            }
        }

        ExtendedFloatingActionButton(
            onClick = {
                if (host.connected) {
                    host.disconnect()
                } else {
                    val selected = pkg
                    if (selected == null) {
                        Toast.makeText(ctx, "Select an application first", Toast.LENGTH_SHORT).show()
                    } else {
                        host.connect(selected)
                    }
                }
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Icon(Icons.Filled.Router, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Text(if (host.connected) "Disconnect" else "Connect")
        }
    }

    if (showAbout) AboutDialog { showAbout = false }
    if (showPicker) {
        AppPickerDialog(
            onPick = { picked ->
                pkg = picked
                prefs.edit().putString("app_pkg", picked).apply()
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

private data class AppEntry(val label: String, val pkg: String)

private fun loadLaunchableApps(ctx: Context): List<AppEntry> {
    val pm = ctx.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .filter { it.pkg != ctx.packageName }
        .distinctBy { it.pkg }
        .sortedWith(compareByDescending<AppEntry> { it.pkg.startsWith("com.mojang") }.thenBy { it.label.lowercase() })
}

private fun appLabel(ctx: Context, pkg: String): String? = runCatching {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrNull()

@Composable
private fun AppPickerDialog(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val apps = remember { loadLaunchableApps(ctx) }
    var query by remember { mutableStateOf("") }
    val shown = apps.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.ArrowBack, "Back") }
                    Text("Select an Application", style = MaterialTheme.typography.titleLarge)
                }
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search for applications") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(shown, key = { it.pkg }) { app ->
                        val icon = remember(app.pkg) {
                            runCatching {
                                ctx.packageManager.getApplicationIcon(app.pkg).toBitmap(96, 96).asImageBitmap()
                            }.getOrNull()
                        }
                        ListItem(
                            leadingContent = {
                                if (icon != null) Image(icon, null, Modifier.size(42.dp))
                                else Spacer(Modifier.size(42.dp))
                            },
                            headlineContent = { Text(app.label) },
                            supportingContent = { Text(app.pkg) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable { onPick(app.pkg) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember {
        runCatching {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${info.versionName} (${PackageInfoCompat.getLongVersionCode(info)})"
        }.getOrDefault("")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Image(painterResource(R.drawable.icon), APP_NAME, Modifier.size(88.dp))
        },
        title = { Text(APP_NAME, textAlign = TextAlign.Center) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(version, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp))
                LinkLine("Licensed under ", "AGPLv3", LICENSE_URL)
                LinkLine("View our source code on ", "GitHub", GITHUB_URL)
                LinkLine("Join our ", "Discord", DISCORD_URL)
                Spacer(Modifier.height(16.dp))
                Text("ProtoHax open source code by Hax0r", textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium)
                Text("Revived by DqrkNovaJS", textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium)
            }
        },
    )
}

@Composable
private fun LinkLine(prefix: String, link: String, url: String) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.Center) {
        Text(prefix, style = MaterialTheme.typography.bodyMedium)
        Text(
            link,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            textDecoration = TextDecoration.Underline,
            modifier = Modifier.clickable {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            },
        )
    }
}

// ───────────────────────── Configs ─────────────────────────

private fun listConfigs(dir: File): List<String> =
    (dir.listFiles() ?: emptyArray())
        .filter { it.isFile && it.name.endsWith(".json") }
        .map { it.name.removeSuffix(".json") }
        .sorted()

private fun safeName(raw: String): String = raw.trim().replace(Regex("[^A-Za-z0-9._ -]"), "_")

private fun importConfig(ctx: Context, dir: File, uri: Uri) {
    runCatching {
        val shown = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
        } ?: "imported"
        val name = safeName(shown.removeSuffix(".json")).ifEmpty { "imported" }
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
        File(dir, "$name.json").writeBytes(bytes)
    }.onFailure { Toast.makeText(ctx, "Could not import: ${it.message}", Toast.LENGTH_LONG).show() }
}

@Composable
private fun ConfigsScreen(onMenu: (() -> Unit)?) {
    val ctx = LocalContext.current
    val dir = remember { File(ctx.filesDir, "configs").apply { mkdirs() } }
    var names by remember { mutableStateOf(listConfigs(dir)) }
    var showNew by remember { mutableStateOf(false) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importConfig(ctx, dir, uri)
            names = listConfigs(dir)
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Configs", onMenu) {
            IconButton(onClick = { importer.launch(arrayOf("*/*")) }) {
                Icon(Icons.Filled.FileOpen, contentDescription = "Import")
            }
            IconButton(onClick = { showNew = true }) {
                Icon(Icons.Filled.Add, contentDescription = "New config")
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(names) { n ->
                ListItem(
                    headlineContent = { Text(n) },
                    trailingContent = {
                        IconButton(onClick = {
                            File(dir, "$n.json").delete()
                            names = listConfigs(dir)
                        }) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }

    if (showNew) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNew = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("New config") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = safeName(name)
                    if (n.isNotEmpty()) {
                        val f = File(dir, "$n.json")
                        if (!f.exists()) f.writeText("{}")
                        names = listConfigs(dir)
                    }
                    showNew = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── Accounts ─────────────────────────

@Composable
private fun AccountsScreen(host: UiHost, onMenu: (() -> Unit)?) {
    Column(Modifier.fillMaxSize()) {
        TopBar("Accounts", onMenu) {
            IconButton(onClick = { host.login() }) {
                Icon(Icons.Filled.Add, contentDescription = "Add account")
            }
        }
        if (host.hasAccount) {
            ListItem(
                headlineContent = { Text("Microsoft account") },
                supportingContent = { Text("Signed in") },
                trailingContent = {
                    IconButton(onClick = { host.logout() }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Sign out")
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
}

// ───────────────────────── Settings ─────────────────────────

@Composable
private fun rememberPref(prefs: SharedPreferences, key: String, default: Boolean): Pair<Boolean, (Boolean) -> Unit> {
    var v by remember { mutableStateOf(prefs.getBoolean(key, default)) }
    return v to { n: Boolean ->
        v = n
        prefs.edit().putBoolean(key, n).apply()
    }
}

@Composable
private fun rememberPref(prefs: SharedPreferences, key: String, default: String): Pair<String, (String) -> Unit> {
    var v by remember { mutableStateOf(prefs.getString(key, default) ?: default) }
    return v to { n: String ->
        v = n
        prefs.edit().putString(key, n).apply()
    }
}

@Composable
private fun SettingsScreen(onMenu: (() -> Unit)?) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    val (offline, setOffline) = rememberPref(prefs, "offline_override", false)
    val (commands, setCommands) = rememberPref(prefs, "commands", true)
    val (rak, setRak) = rememberPref(prefs, "rak_reliability", true)
    val (trust, setTrust) = rememberPref(prefs, "trust_clicks", false)
    val (ipv6, setIpv6) = rememberPref(prefs, "ipv6", "Auto")
    val (shortcut, setShortcut) = rememberPref(prefs, "shortcut", "Long")
    var showLogs by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        TopBar("Settings", onMenu)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            SwitchRow("Offline Session Override", "Allows encryption for offline mode", offline, setOffline)
            SwitchRow("Commands", "Allows use commands to control $APP_NAME in-game", commands, setCommands)
            SwitchRow(
                "RakReliability",
                "Toggle off to disable HoL blocking of RakNet, causing packet disorder but improves latency",
                rak, setRak,
            )
            SwitchRow(
                "Trust clicks",
                "Execute `adb shell settings put global block_untrusted_touches 0` to trust clicks through overlay",
                trust, setTrust,
            )
            DropdownRow("IPv6", ipv6, listOf("Auto", "Enabled", "Disabled", "IPv6 Only"), setIpv6)
            DropdownRow("Shortcut", shortcut, listOf("Long", "Short"), setShortcut)
            ClickRow("Logs", "Show Logs") { showLogs = true }
        }
    }
    if (showLogs) LogsDialog { showLogs = false }
}

@Composable
private fun RowText(title: String, summary: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(
            summary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowText(title, summary, Modifier.weight(1f).padding(end = 16.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun DropdownRow(title: String, value: String, options: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RowText(
            title, value,
            Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, offset = DpOffset(16.dp, 0.dp)) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(opt, fontWeight = FontWeight.Medium) },
                    onClick = { onPick(opt); open = false },
                )
            }
        }
    }
}

@Composable
private fun ClickRow(title: String, summary: String, onClick: () -> Unit) {
    RowText(
        title, summary,
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun LogsDialog(onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("Loading...") }
    LaunchedEffect(Unit) {
        thread {
            text = runCatching {
                val p = Runtime.getRuntime().exec(
                    arrayOf("logcat", "-d", "-t", "400", "--pid=${android.os.Process.myPid()}")
                )
                p.inputStream.bufferedReader().readText().ifBlank { "No logs yet." }
            }.getOrElse { "Could not read logs: ${it.message}" }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Logs") },
        text = {
            Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
