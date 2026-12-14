@file:OptIn(ExperimentalMaterial3Api::class)

package com.pornohax.client.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.Wysiwyg
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ListAlt
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pornohax.client.hax.PornoHax
import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.cheat.value.*
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.roundToInt

enum class HudItem(val label: String) { Watermark("Watermark"), Modules("ArrayList"), Clock("Clock") }

private val RailColor = Color(0xFF1D1C20)
private val ContentColorBg = Color(0xFF474459)
private val CardColor = Color(0xFF5F578F)
private val CardText = Color(0xFFE8E2FF)
private val Lavender = Color(0xFFC8C0FF)
private val Navy = Color(0xFF2F295F)
private val Grey = Color(0xFF928F9B)

private fun strokeIcon(name: String, path: String, width: Float, head: String? = null): ImageVector {
    val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        stroke = SolidColor(Color.White),
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
    if (head != null) {
        builder.addPath(PathParser().parsePathString(head).toNodes(), fill = SolidColor(Color.White))
    }
    return builder.build()
}

/** Espadas cruzadas y corredor con líneas de velocidad (no vienen en Material Icons). */
private val Swords = strokeIcon(
    "Swords",
    "M3 3 L6.5 3 L15.5 12 L12 15.5 L3 6.5 Z M21 3 L17.5 3 L8.5 12 L12 15.5 L21 6.5 Z M13 18.5 L18.5 13 M11 18.5 L5.5 13 M15.8 15.8 L20.5 20.5 M8.2 15.8 L3.5 20.5",
    1.7f,
)
private val Sprint = strokeIcon(
    "Sprint",
    "M9.5 8.2 L13.2 7 L15.2 10.5 L19 12 M13.2 7 L11.2 13 L15 15.8 L14.2 20.5 M11.2 13 L8.8 16.5 L4.5 16.5 M2.5 6.5 L6.5 6.5 M2 9.8 L5.5 9.8 M2.5 13 L6 13",
    2f,
    head = "M14.5 4.2 A2 2 0 1 0 18.5 4.2 A2 2 0 1 0 14.5 4.2 Z",
)

private enum class Tab(val label: String, val icon: ImageVector, val category: CheatCategory? = null) {
    Combat("Combat", Swords, CheatCategory.COMBAT),
    Movement("Movement", Sprint, CheatCategory.MOVEMENT),
    Visual("Visual", Icons.Outlined.ViewInAr, CheatCategory.VISUAL),
    Misc("Misc", Icons.Outlined.ListAlt, CheatCategory.MISC),
    Configs("Configs", Icons.Outlined.Description),
    Hud("HUD", Icons.Outlined.Wysiwyg),
}

@Composable
fun ClickGui(
    modules: List<CheatModule>,
    onToggle: (CheatModule) -> Unit,
    hasShortcut: (CheatModule) -> Boolean,
    onShortcut: (CheatModule, Boolean) -> Unit,
    onClose: () -> Unit,
    hasHud: (HudItem) -> Boolean,
    onHud: (HudItem, Boolean) -> Unit,
    onEditHud: () -> Unit,
) {
    var tab by remember { mutableStateOf(Tab.Combat) }
    var expanded by remember { mutableStateOf<String?>(null) }
    // Los módulos no son estado de Compose: este contador fuerza el redibujado.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500)
            tick++
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .fillMaxWidth(0.8f)
                .fillMaxHeight(0.86f)
                .clip(RoundedCornerShape(16.dp))
                .background(RailColor)
                // Los toques dentro del panel no deben cerrarlo.
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Box(Modifier.width(80.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Tab.values().forEach { RailItem(it, it == tab) { tab = it } }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(ContentColorBg)) {
                val category = tab.category
                if (category != null) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(15.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(
                            modules.filter { it.category == category }.sortedBy { it.name },
                            key = { it.name },
                        ) { module ->
                            ModuleCard(
                                module = module,
                                tick = tick,
                                open = expanded == module.name,
                                shortcut = hasShortcut(module),
                                onOpen = { expanded = if (expanded == module.name) null else module.name },
                                onToggle = { onToggle(module); tick++ },
                                onShortcut = { onShortcut(module, it); tick++ },
                                onChange = { tick++ },
                            )
                        }
                    }
                } else if (tab == Tab.Configs) {
                    ConfigsTab()
                } else {
                    HudTab(tick, hasHud, { item, on -> onHud(item, on); tick++ }, onEditHud)
                }
            }
        }
    }
}

@Composable
private fun RailItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(80.dp).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp, 32.dp).clip(CircleShape)
                .background(if (selected) ContentColorBg else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { Icon(tab.icon, null, tint = CardText) }
        Spacer(Modifier.height(4.dp))
        Text(tab.label, color = CardText, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun PanelSwitch(checked: Boolean, onLavender: Boolean, onChange: () -> Unit) {
    Switch(
        checked = checked,
        onCheckedChange = { onChange() },
        colors = SwitchDefaults.colors(
            checkedThumbColor = Navy,
            checkedTrackColor = Lavender,
            checkedBorderColor = if (onLavender) Navy else Lavender,
            uncheckedThumbColor = Grey,
            uncheckedTrackColor = ContentColorBg,
            uncheckedBorderColor = Grey,
        ),
    )
}

@Composable
private fun ModuleCard(
    module: CheatModule,
    @Suppress("UNUSED_PARAMETER") tick: Int,
    open: Boolean,
    shortcut: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onShortcut: (Boolean) -> Unit,
    onChange: () -> Unit,
) {
    val content = if (open) Navy else CardText
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (open) Lavender else CardColor)
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen).height(55.dp).padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(module.name, Modifier.weight(1f), fontSize = 16.sp,
                    fontWeight = if (open) FontWeight.Bold else FontWeight.Normal)
                PanelSwitch(module.state, open, onToggle)
            }
            if (open) {
                Column(Modifier.padding(start = 13.dp, end = 13.dp, bottom = 8.dp)) {
                    module.visibleValues.forEach { ValueRow(it, tick, onChange) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Shortcut", Modifier.weight(1f))
                        Checkbox(
                            checked = shortcut,
                            onCheckedChange = onShortcut,
                            colors = CheckboxDefaults.colors(
                                checkedColor = Navy, uncheckedColor = Navy, checkmarkColor = Lavender),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumb() = Box(Modifier.size(20.dp).clip(CircleShape).background(Navy))

/** Línea fina con la parte activa en azul oscuro; [from] y [to] van de 0 a 1. */
@Composable
private fun Track(from: Float, to: Float) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Grey)) {
        Box(Modifier.offset(x = maxWidth * from).width(maxWidth * (to - from)).fillMaxHeight().background(Navy))
    }
}

private fun fraction(v: Float, start: Float, end: Float) =
    if (end > start) ((v - start) / (end - start)).coerceIn(0f, 1f) else 0f

@Composable
private fun PanelSlider(value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        modifier = Modifier.height(32.dp),
        thumb = { Thumb() },
        track = { Track(0f, fraction(value, range.start, range.endInclusive)) },
    )
}

@Composable
private fun ValueRow(value: Value<*>, @Suppress("UNUSED_PARAMETER") tick: Int, onChange: () -> Unit) {
    fun apply(text: String) {
        runCatching { value.fromString(text) }
        onChange()
    }
    when (value) {
        is BoolValue -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value.name, Modifier.weight(1f))
            PanelSwitch(value.value, true) { apply((!value.value).toString()) }
        }
        is IntValue -> {
            Labeled(value.name, value.value.toString())
            PanelSlider(value.value.toFloat(), value.range.first.toFloat()..value.range.last.toFloat()) {
                apply(it.roundToInt().toString())
            }
        }
        is FloatValue -> {
            Labeled(value.name, "%.2f".format(value.value))
            PanelSlider(value.value, value.range) { apply(it.toString()) }
        }
        is IntRangeValue -> {
            val start = value.range.first.toFloat()
            val end = value.range.last.toFloat()
            val current = value.value.first.toFloat()..value.value.last.toFloat()
            Labeled(value.name, "${value.value.first}..${value.value.last}")
            RangeSlider(
                value = current,
                onValueChange = { apply("${it.start.roundToInt()}..${it.endInclusive.roundToInt()}") },
                valueRange = start..end,
                modifier = Modifier.height(32.dp),
                startThumb = { Thumb() },
                endThumb = { Thumb() },
                track = {
                    Track(fraction(current.start, start, end), fraction(current.endInclusive, start, end))
                },
            )
        }
        is ListValue<*> -> {
            Text(value.name, Modifier.padding(vertical = 6.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                value.values.forEach { item ->
                    val choice = item as NamedChoice
                    val selected = choice == value.value
                    Box(
                        Modifier.height(30.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (selected) Navy else Grey)
                            .clickable { apply(choice.choiceName) }
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(choice.choiceName, fontSize = 14.sp,
                            color = if (selected) Color.White else Color(0xFFDAD8E0))
                    }
                }
            }
        }
        is StringValue -> OutlinedTextField(
            value = value.value,
            onValueChange = { apply(it) },
            label = { Text(value.name) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        else -> Unit
    }
}

@Composable
private fun Labeled(name: String, shown: String) {
    Row(Modifier.padding(top = 6.dp)) {
        Text(name, Modifier.weight(1f))
        Text(shown)
    }
}

@Composable
private fun BoxScope.CornerButtons(content: @Composable RowScope.() -> Unit) {
    Surface(
        Modifier.align(Alignment.BottomEnd),
        color = Lavender,
        contentColor = Navy,
        shape = RoundedCornerShape(topStart = 16.dp),
    ) { Row(content = content) }
}

@Composable
private fun ConfigsTab() {
    val context = LocalContext.current
    val dir = remember { File(context.filesDir, "configs").apply { mkdirs() } }
    val manager = remember { PornoHax.configManager(dir) }
    var names by remember { mutableStateOf(manager.listConfig().sorted()) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(15.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(names, key = { it }) { name ->
            Row(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp))
                    .background(CardColor).padding(start = 13.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, Modifier.weight(1f), color = CardText, fontSize = 16.sp)
                IconButton(onClick = { runCatching { manager.loadConfig(name) } }) {
                    Icon(Icons.Filled.Upload, "Load", tint = Color.White)
                }
                IconButton(onClick = { manager.saveConfig(name) }) {
                    Icon(Icons.Filled.Save, "Save", tint = Color.White)
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        CornerButtons {
            IconButton(onClick = {
                manager.saveConfig("config-${(10000..99999).random()}")
                names = manager.listConfig().sorted()
            }) { Icon(Icons.Filled.Add, "New config") }
        }
    }
}

@Composable
private fun HudTab(
    @Suppress("UNUSED_PARAMETER") tick: Int,
    hasHud: (HudItem) -> Boolean,
    onHud: (HudItem, Boolean) -> Unit,
    onEdit: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HudItem.values().filter { adding || hasHud(it) }.forEach { item ->
                val on = hasHud(item)
                Row(
                    Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(12.dp))
                        .background(CardColor).padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(item.label, Modifier.weight(1f), color = CardText, fontSize = 16.sp)
                    PanelSwitch(on, false) { onHud(item, !on) }
                }
            }
        }
        CornerButtons {
            IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, "Move HUD") }
            IconButton(onClick = { adding = !adding }) { Icon(Icons.Filled.Add, "Add HUD") }
        }
    }
}
