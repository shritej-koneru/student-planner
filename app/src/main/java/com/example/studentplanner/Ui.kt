@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.studentplanner

import kotlin.math.roundToInt
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.AnnotatedString

// ---- Theme ----

val themes = listOf(
    "Default" to 0xFF0B57D0, "Indigo" to 0xFF3F51B5, "Pink" to 0xFFC2185B, "Red" to 0xFFC62828,
    "Amber" to 0xFF8D6200, "Lime" to 0xFF5E7000, "Teal" to 0xFF00796B,
)

@Composable
fun PlannerTheme(settings: Settings, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val seed = Color(themes.getOrElse(settings.theme) { themes[0] }.second)
    val colors = if (settings.systemColors && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) {
        val container = lerp(seed, Color.Black, 0.45f)
        val background = Color(0xFF121318)
        val card = Color(0xFF1E1F25)
        darkColorScheme(
            primary = lerp(seed, Color.White, 0.55f), onPrimary = Color.Black,
            primaryContainer = container, onPrimaryContainer = Color.White,
            secondaryContainer = container, onSecondaryContainer = Color.White,
            background = background, surface = background, surfaceContainerLowest = card, surfaceContainerLow = card,
            surfaceContainer = card, surfaceContainerHigh = card, surfaceContainerHighest = Color(0xFF2A2B32),
        )
    } else {
        val container = lerp(seed, Color.White, 0.86f)
        val onContainer = lerp(seed, Color.Black, 0.6f)
        val background = lerp(seed, Color.White, 0.94f)
        lightColorScheme(
            primary = seed, primaryContainer = container, onPrimaryContainer = onContainer,
            secondaryContainer = container, onSecondaryContainer = onContainer,
            background = background, surface = background, surfaceContainerLowest = Color.White,
            surfaceContainerLow = background, surfaceContainer = background, surfaceContainerHigh = background,
            surfaceContainerHighest = container,
        )
    }
    MaterialTheme(colorScheme = colors, content = content)
}

val muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

// ---- Dates ----

private val longDate = DateTimeFormatter.ofPattern("EEE, d MMMM yyyy")
private val monthDay = DateTimeFormatter.ofPattern("MMM d")

fun formatDate(date: LocalDate): String = date.format(longDate)
fun shortDate(date: LocalDate): String = date.format(monthDay)
fun dayName(day: Int, style: TextStyle = TextStyle.SHORT): String = DayOfWeek.of(day).getDisplayName(style, Locale.getDefault())

/** "Today • Friday • Dec 11", as the reference app writes day headers. */
fun dayHeader(date: LocalDate): String {
    val relative = when (date) {
        LocalDate.now() -> "Today"
        LocalDate.now().plusDays(1) -> "Tomorrow"
        else -> null
    }
    return listOfNotNull(relative, dayName(date.dayOfWeek.value, TextStyle.FULL), shortDate(date)).joinToString(" • ")
}

// ---- Layout pieces ----

/** Screen content with the floating action button over its bottom-right corner. */
@Composable
fun WithFab(fab: @Composable () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        content()
        Box(Modifier.align(Alignment.BottomEnd).padding(16.dp)) { fab() }
    }
}

@Composable
fun AddFab(icon: ImageVector = Icons.Default.Add, label: String = "Add", onClick: () -> Unit) {
    FloatingActionButton(onClick, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Icon(icon, label)
    }
}

class DialItem(val label: String, val icon: ImageVector, val onClick: () -> Unit)

@Composable
fun SpeedDial(items: List<DialItem>) {
    var open by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (open) items.forEach { item ->
            ExtendedFloatingActionButton(
                text = { Text(item.label) },
                // The button clears the text's semantics, so the icon carries the name.
                icon = { Icon(item.icon, item.label) },
                onClick = {
                    open = false
                    item.onClick()
                },
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            )
        }
        AddFab(if (open) Icons.Default.Close else Icons.Default.Add, if (open) "Close" else "Add") { open = !open }
    }
}

val listPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp)

@Composable
fun Section(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(vertical = 6.dp),
        content = content,
    )
}

@Composable
fun Label(text: String) = Text(
    text, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp),
    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
)

@Composable
fun Dot(color: Long?, size: Int = 12) =
    Box(Modifier.size(size.dp).clip(CircleShape).background(color?.let { Color(it) } ?: MaterialTheme.colorScheme.outline))

@Composable
fun Empty(icon: ImageVector, title: String, hint: String = "") {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(120.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) }
        Text(title, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
        if (hint.isNotEmpty()) Text(hint, Modifier.padding(top = 4.dp), color = muted, textAlign = TextAlign.Center)
    }
}

/** One row of a card: leading icon or dot, title, optional detail, optional trailing content. */
@Composable
fun Entry(
    title: String,
    detail: String = "",
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    struck: Boolean = false,
    placeholder: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 16.dp), tint = muted)
        if (leading != null) Box(Modifier.padding(end = 16.dp)) { leading() }
        Column(Modifier.weight(1f)) {
            Text(
                title, color = if (placeholder) muted else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (struck) TextDecoration.LineThrough else null,
            )
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = muted)
        }
        trailing()
    }
}

@Composable
fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = muted)

@Composable
fun Toggle(title: String, checked: Boolean, detail: String = "", change: (Boolean) -> Unit) =
    Entry(title, detail, onClick = { change(!checked) }) { Switch(checked, change) }

/** Borderless text field with a leading icon, as the reference forms use. */
@Composable
fun Input(
    value: String,
    hint: String,
    icon: ImageVector? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    lines: Int = 1,
    change: (String) -> Unit,
) {
    TextField(
        value, change,
        placeholder = { Text(hint) },
        leadingIcon = icon?.let { { Icon(it, null) } },
        singleLine = lines == 1,
        minLines = lines,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, keyboardType = keyboard),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
    )
}

/** Full-screen form: back arrow, optional delete, Save button. */
@Composable
fun Form(
    title: String,
    close: () -> Unit,
    valid: Boolean,
    delete: (() -> Unit)?,
    save: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (delete != null) IconButton({ confirm = true }) { Icon(Icons.Default.Delete, "Delete") }
                    Button(save, enabled = valid, modifier = Modifier.padding(end = 8.dp)) { Text("Save") }
                },
            )
        },
    ) { inner ->
        Column(
            Modifier.padding(inner).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 32.dp),
            content = content,
        )
    }
    if (confirm) Confirm("Delete this item?", "This cannot be undone.", "Delete", { confirm = false }) { delete?.invoke() }
}

@Composable
fun Confirm(title: String, text: String, action: String, dismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton({
                dismiss()
                onConfirm()
            }) { Text(action) }
        },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}

/** Single-choice list in a bottom sheet. */
@Composable
fun <T> Choose(title: String, options: List<T>, selected: T?, label: (T) -> String, dismiss: () -> Unit, pick: (T) -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss) {
        Text(title, Modifier.padding(start = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleLarge)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            options.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        pick(option)
                        dismiss()
                    }.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(option == selected, null, Modifier.padding(8.dp))
                    Text(label(option), Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** A form row that opens a [Choose] dialog. */
@Composable
fun <T> Pick(
    title: String,
    icon: ImageVector?,
    options: List<T>,
    selected: T?,
    label: (T) -> String,
    placeholder: String = title,
    named: Boolean = false,
    pick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val chosen = selected?.takeIf { it in options }
    val value = chosen?.let(label)
    // Settings rows keep their name and show the value underneath; form rows show only the value.
    Entry(
        if (named) title else value ?: placeholder, if (named) value.orEmpty() else "",
        icon = icon, placeholder = !named && value == null, onClick = { open = true },
    ) { Chevron() }
    if (open) Choose(title, options, selected, label, { open = false }, pick)
}

/** Small text prompt used for names and numbers. */
@Composable
fun Prompt(title: String, initial: String, dismiss: () -> Unit, keyboard: KeyboardType = KeyboardType.Text, save: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = keyboard))
        },
        confirmButton = {
            TextButton({
                save(text.trim())
                dismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}

@Composable
fun DateEntry(title: String, date: LocalDate?, icon: ImageVector? = Icons.Default.CalendarMonth, change: (LocalDate) -> Unit) {
    val context = LocalContext.current
    Entry(
        title, icon = icon,
        onClick = {
            val start = date ?: LocalDate.now()
            // The platform picker counts months from 0.
            DatePickerDialog(context, { _, y, m, d -> change(LocalDate.of(y, m + 1, d)) }, start.year, start.monthValue - 1, start.dayOfMonth).show()
        },
    ) { Text(date?.let(::formatDate) ?: "Not set", color = muted) }
}

@Composable
fun TimeEntry(title: String, minutes: Int?, icon: ImageVector? = Icons.Default.Schedule, change: (Int) -> Unit) {
    val context = LocalContext.current
    Entry(
        title, icon = icon,
        onClick = {
            val start = minutes ?: (9 * 60)
            TimePickerDialog(context, { _, h, m -> change(h * 60 + m) }, start / 60, start % 60, true).show()
        },
    ) { Text(minutes?.let(::formatTime) ?: "Not set", color = muted) }
}

// ---- Colours ----

private fun Color.toLong() = toArgb().toLong() and 0xFFFFFFFFL

/** The reference app's colour packs: each row holds a light, normal and dark shade. */
val colorPacks: Map<String, List<List<Long>>> = mapOf(
    "Classic" to listOf(
        listOf(0xFFFF795B, 0xFFF44336, 0xFFB90005),
        listOf(0xFFFF6090, 0xFFE91E63, 0xFFB0003A),
        listOf(0xFFD05CE3, 0xFF9C27B0, 0xFF6A0080),
        listOf(0xFF9A67EA, 0xFF673AB7, 0xFF320B86),
        listOf(0xFF757DE8, 0xFF3F51B5, 0xFF002984),
        listOf(0xFF6EC6FF, 0xFF2196F3, 0xFF0069C0),
        listOf(0xFF67DAFF, 0xFF03A9F4, 0xFF007AC1),
        listOf(0xFF62EFFF, 0xFF00BCD4, 0xFF008BA3),
        listOf(0xFF52C7B8, 0xFF009688, 0xFF00675B),
        listOf(0xFF80E27E, 0xFF4CAF50, 0xFF087F23),
        listOf(0xFFBEF67A, 0xFF8BC34A, 0xFF5A9216),
        listOf(0xFFFFFF6E, 0xFFCDDC39, 0xFF99AA00),
        listOf(0xFFFFFF72, 0xFFFFEB3B, 0xFFC8B900),
        listOf(0xFFFFF350, 0xFFFFC107, 0xFFC79100),
        listOf(0xFFFFC947, 0xFFFF9800, 0xFFC66900),
        listOf(0xFFFF8A50, 0xFFFF5722, 0xFFC41C00),
        listOf(0xFFA98274, 0xFF795548, 0xFF4B2C20),
        listOf(0xFFCFCFCF, 0xFF9E9E9E, 0xFF707070),
        listOf(0xFF8EACBB, 0xFF607D8B, 0xFF34515E),
    ),
    "Greyscale" to listOf(
        listOf(0xFFDADADA, 0xFFCECECE, 0xFFC3C3C3),
        listOf(0xFFB8B8B8, 0xFFADADAD, 0xFFA2A2A2),
        listOf(0xFF979797, 0xFF8C8C8C, 0xFF818181),
        listOf(0xFF777777, 0xFF6D6D6D, 0xFF636363),
        listOf(0xFF595959, 0xFF4F4F4F, 0xFF464646),
    ),
    "Pro" to listOf(
        listOf(0xFFF6CA56, 0xFFF3B744, 0xFFDAA137),
        listOf(0xFFF3A952, 0xFFEF9440, 0xFFD77F2D),
        listOf(0xFFED7E4E, 0xFFEB6C40, 0xFFD2562C),
        listOf(0xFFEC705C, 0xFFEB5C4A, 0xFFD34638),
        listOf(0xFFEA5A81, 0xFFE2456E, 0xFFCA2B5A),
        listOf(0xFFAF55CA, 0xFF993FB4, 0xFF84289E),
        listOf(0xFF815DD2, 0xFF6A49BB, 0xFF5435A6),
        listOf(0xFF646FCE, 0xFF4C5BB9, 0xFF3549A3),
        listOf(0xFF6DB5F6, 0xFF549FF6, 0xFF398ADF),
        listOf(0xFF71C7FA, 0xFF56B2F7, 0xFF439DE0),
        listOf(0xFF76D9F2, 0xFF5FC4DA, 0xFF4EADC5),
        listOf(0xFF60B4A6, 0xFF4A9D92, 0xFF3C897D),
        listOf(0xFF86CD78, 0xFF71B665, 0xFF5CA150),
        listOf(0xFFB7E17A, 0xFFA0CA65, 0xFF8BB551),
    ),
    "Sunset" to listOf(
        listOf(0xFFF5CD77, 0xFFF4BC5F, 0xFFF1A848),
        listOf(0xFFF3BB77, 0xFFF2A961, 0xFFEF9548),
        listOf(0xFFF1AB77, 0xFFEF9761, 0xFFED814A),
        listOf(0xFFF09B76, 0xFFEC8663, 0xFFEB7150),
        listOf(0xFFEF8B77, 0xFFEC7565, 0xFFEA6054),
        listOf(0xFFEC7B77, 0xFFEA6467, 0xFFE84E5A),
    ),
    "Ocean" to listOf(
        listOf(0xFFA9DAF6, 0xFF87C3F5, 0xFF68ACF5),
        listOf(0xFFB0DBE0, 0xFF8EC5DF, 0xFF6DAEDA),
        listOf(0xFFB7DCC9, 0xFF94C7C6, 0xFF74B1C1),
        listOf(0xFFBCDDB4, 0xFF9CC9B0, 0xFF7CB4A9),
        listOf(0xFFC3DD9F, 0xFFA2C999, 0xFF83B890),
        listOf(0xFFC9DE8B, 0xFFA9CC83, 0xFF88BA7A),
    ),
    "Pastel" to listOf(
        listOf(0xFFF0BFC8, 0xFFEAA8A6, 0xFFE39285),
        listOf(0xFFF2D6BD, 0xFFF3C4A6, 0xFFF1B38C),
        listOf(0xFFF8E2AC, 0xFFF6D79A, 0xFFF0CC8B),
        listOf(0xFFC8DEB7, 0xFFBEDAC2, 0xFFB3D6CE),
        listOf(0xFFCFDDF8, 0xFFBFD5F8, 0xFFAECDF8),
        listOf(0xFFDBC8DA, 0xFFD5BFDA, 0xFFD1B4D8),
        listOf(0xFFD8D7D9, 0xFFCACBD3, 0xFFBEBECC),
    ),
)

val colorPack: List<List<Long>> = colorPacks.getValue("Classic")

/** Packs beyond Classic and Greyscale are Pro in the reference app; here they are free. */
private val packNames = colorPacks.keys.toList()

@Composable
fun ColorEntry(color: Long?, change: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Entry("Pick a color", icon = Icons.Default.Palette, onClick = { open = true }) {
        Dot(color, 24)
        Chevron()
    }
    if (open) ColorSheet(color, { open = false }, change)
}

@Composable
private fun ColorSheet(color: Long?, dismiss: () -> Unit, change: (Long) -> Unit) {
    var pack by remember { mutableStateOf("Classic") }
    var choosePack by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding()) {
            Row(Modifier.padding(start = if (custom) 8.dp else 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (custom) IconButton({ custom = false }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Text("Pick a color", style = MaterialTheme.typography.titleLarge)
            }
            if (custom) CustomColor(color ?: 0xFF2196F3, change) else {
                Entry("Color Pack", onClick = { choosePack = true }) {
                    Text(pack, color = muted)
                    Chevron()
                }
                Entry("Custom", onClick = { custom = true }) { Chevron() }
                colorPacks.getValue(pack).forEachIndexed { hue, base ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 3.dp).clip(RoundedCornerShape(10.dp))) {
                        base.forEachIndexed { shade, option ->
                            Box(
                                Modifier.weight(1f).height(44.dp).background(Color(option))
                                    .border(if (option == color) 3.dp else 0.dp, if (option == color) MaterialTheme.colorScheme.onSurface else Color.Transparent)
                                    .clickable {
                                        change(option)
                                        dismiss()
                                    }
                                    .semantics { contentDescription = "Colour ${hue + 1}.${shade + 1}" }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (choosePack) Choose("Color Pack", packNames, pack, { it }, { choosePack = false }) { pack = it }
}

/** Preview, hex code and one slider per channel. The colour applies as it changes. */
@Composable
private fun CustomColor(initial: Long, change: (Long) -> Unit) {
    var rgb by remember { mutableIntStateOf((initial and 0xFFFFFF).toInt()) }
    var hex by remember { mutableStateOf("%06X".format(rgb)) }
    fun set(value: Int, fromHex: Boolean = false) {
        rgb = value
        if (!fromHex) hex = "%06X".format(value)
        change(0xFF000000L or value.toLong())
    }
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Box(Modifier.size(88.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF000000L or rgb.toLong())))
            Spacer(Modifier.weight(1f))
            Text("Hex Color", Modifier.align(Alignment.CenterVertically).padding(top = 32.dp, end = 12.dp))
            ValueBox(hex, "Hex color", Modifier.width(96.dp), KeyboardType.Ascii) { typed ->
                hex = typed.filter { it.digitToIntOrNull(16) != null }.take(6)
                if (hex.length == 6) set(hex.toInt(16), fromHex = true)
            }
        }
        listOf(Triple("Red", 16, Color(0xFFF44336)), Triple("Green", 8, Color(0xFF4CAF50)), Triple("Blue", 0, Color(0xFF3F51B5)))
            .forEach { (name, shift, tint) ->
                val channel = (rgb shr shift) and 0xFF
                fun put(v: Int) = set((rgb and (0xFF shl shift).inv()) or (v.coerceIn(0, 255) shl shift))
                Text(name, Modifier.padding(top = 20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Slider(
                        channel.toFloat(), { put(it.roundToInt()) },
                        Modifier.weight(1f).padding(end = 16.dp).semantics { contentDescription = name },
                        valueRange = 0f..255f,
                        colors = SliderDefaults.colors(thumbColor = muted, activeTrackColor = tint, inactiveTrackColor = tint.copy(alpha = 0.3f)),
                    )
                    ValueBox("$channel", "$name value", Modifier.width(80.dp), KeyboardType.Number) { typed ->
                        put(typed.filter { it.isDigit() }.take(3).toIntOrNull() ?: 0)
                    }
                }
            }
    }
}

@Composable
private fun ValueBox(text: String, label: String, modifier: Modifier, keyboard: KeyboardType, change: (String) -> Unit) = BasicTextField(
    text, change,
    modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .padding(vertical = 10.dp).semantics { contentDescription = label },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    // Uppercase the display only: rewriting the value itself loses fast keystrokes.
    visualTransformation = { TransformedText(AnnotatedString(it.text.uppercase()), OffsetMapping.Identity) },
    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center),
    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
)

// ---- Card headers ----

/** Card title with a filled round icon, as on the overview. */
@Composable
fun CardHeader(icon: ImageVector, title: String, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
        Text(title, Modifier.padding(start = 12.dp).weight(1f), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium, fontSize = 18.sp)
        trailing()
    }
}

/** A pill with a count in a circle, then a label, as the calendar groups its events. */
@Composable
fun CountHeader(count: Int, label: String, trailing: String = "") {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text("$count", color = MaterialTheme.colorScheme.onPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Text(label, Modifier.padding(horizontal = 14.dp))
            }
        }
        Spacer(Modifier.weight(1f))
        Text(trailing, color = muted, fontSize = 13.sp)
    }
}
