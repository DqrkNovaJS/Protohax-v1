package com.pornohax.client.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.cheat.value.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private fun iconOf(category: CheatCategory) = when (category) {
    CheatCategory.COMBAT -> Icons.Filled.SportsMma
    CheatCategory.MOVEMENT -> Icons.Filled.DirectionsRun
    CheatCategory.VISUAL -> Icons.Filled.ViewInAr
    CheatCategory.MISC -> Icons.Filled.ListAlt
}

@Composable
fun ModulePanel(
    modules: List<CheatModule>,
    onToggle: (CheatModule) -> Unit,
    hasShortcut: (CheatModule) -> Boolean,
    onShortcut: (CheatModule, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var category by remember { mutableStateOf(CheatCategory.COMBAT) }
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
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .fillMaxHeight(0.86f)
                // Los toques dentro del panel no deben cerrarlo.
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF2B2930),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row {
                NavigationRail(containerColor = Color.Transparent) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Cerrar") }
                    CheatCategory.values().forEach { c ->
                        NavigationRailItem(
                            selected = c == category,
                            onClick = { category = c },
                            icon = { Icon(iconOf(c), null) },
                            label = { Text(c.choiceName) },
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight().background(Color(0xFF46435A)),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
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
            }
        }
    }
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
    val background = if (open) Color(0xFFCBC0FF) else Color(0xFF5F578F)
    val content = if (open) Color(0xFF21005D) else Color(0xFFEADDFF)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(background)
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(module.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(checked = module.state, onCheckedChange = { onToggle() })
            }
            if (open) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                    module.visibleValues.forEach { ValueRow(it, tick, onChange) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Shortcut", Modifier.weight(1f))
                        Checkbox(checked = shortcut, onCheckedChange = onShortcut)
                    }
                }
            }
        }
    }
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
            Switch(checked = value.value, onCheckedChange = { apply(it.toString()) })
        }
        is IntValue -> {
            Labeled(value.name, value.value.toString())
            Slider(
                value = value.value.toFloat(),
                onValueChange = { apply(it.roundToInt().toString()) },
                valueRange = value.range.first.toFloat()..value.range.last.toFloat(),
            )
        }
        is FloatValue -> {
            Labeled(value.name, "%.2f".format(value.value))
            Slider(
                value = value.value,
                onValueChange = { apply(it.toString()) },
                valueRange = value.range,
            )
        }
        is IntRangeValue -> {
            Labeled(value.name, "${value.value.first} - ${value.value.last}")
            RangeSlider(
                value = value.value.first.toFloat()..value.value.last.toFloat(),
                onValueChange = { apply("${it.start.roundToInt()}..${it.endInclusive.roundToInt()}") },
                valueRange = value.range.first.toFloat()..value.range.last.toFloat(),
            )
        }
        is ListValue<*> -> {
            Text(value.name)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                value.values.forEach { item ->
                    val choice = item as NamedChoice
                    FilterChip(
                        selected = choice == value.value,
                        onClick = { apply(choice.choiceName) },
                        label = { Text(choice.choiceName) },
                    )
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
    Row {
        Text(name, Modifier.weight(1f))
        Text(shown)
    }
}
