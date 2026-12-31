package uk.co.aaronburt.nowthen.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import uk.co.aaronburt.nowthen.model.clock

private val rounded = RoundedCornerShape(8.dp)
val cardShape = RoundedCornerShape(12.dp)

@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = palette.muted, style: TextStyle = Type.note) =
    Text(text, modifier, color = color, style = style)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.section, color: Color = palette.ink) =
    Text(text, modifier.semantics { heading() }, color = color, style = style)

@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, modifier.heightIn(min = 44.dp), enabled = enabled, shape = rounded) { Text(text, style = Type.button.copy(fontSize = Type.small.fontSize * 1.07f)) }

@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) =
    OutlinedButton(onClick, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled, shape = rounded, border = BorderStroke(1.dp, palette.line)) {
        if (icon != null) {
            Icon(icon, null, tint = palette.ink)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Type.button, color = palette.ink)
    }

@Composable
fun TextAction(text: String, modifier: Modifier = Modifier, color: Color = palette.ink, onClick: () -> Unit) =
    TextButton(onClick, modifier, shape = rounded) { Text(text, style = Type.button.copy(fontSize = Type.small.fontSize * 1.07f), color = color) }

@Composable
fun IconAction(icon: ImageVector, label: String, tint: Color = palette.ink, onClick: () -> Unit) =
    IconButton(onClick, Modifier.size(48.dp)) { Icon(icon, label, tint = tint) }

@Composable
fun Toggle(on: Boolean, label: String, onChange: (Boolean) -> Unit) = Switch(
    checked = on, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label },
    colors = SwitchDefaults.colors(
        checkedTrackColor = palette.primary, checkedThumbColor = palette.onPrimary,
        uncheckedTrackColor = palette.line, uncheckedThumbColor = palette.onPrimary, uncheckedBorderColor = palette.line,
    ),
)

@Composable
fun Card(modifier: Modifier = Modifier, gap: Dp = 0.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(cardShape).background(palette.card).padding(16.dp), Arrangement.spacedBy(gap), content = content,
)

@Composable
fun Notice(title: String, text: String) = Column(Modifier.fillMaxWidth().clip(cardShape).background(palette.chip).padding(16.dp, 14.dp)) {
    Text(title, style = Type.button.copy(fontSize = Type.small.fontSize * 1.07f), color = palette.ink)
    Text(text, style = Type.small.copy(fontSize = Type.small.fontSize * 1.07f, lineHeight = Type.body.lineHeight), color = palette.ink)
}

@Composable
private fun Labelled(label: String, modifier: Modifier, note: String?, content: @Composable () -> Unit) = Column(modifier) {
    if (label.isNotEmpty()) Text(label, Modifier.padding(bottom = 6.dp), color = palette.muted, style = Type.small.copy(fontWeight = FontWeight.Medium))
    content()
    if (note != null) Note(note, Modifier.padding(top = 6.dp))
}

private val fieldPadding = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)

@Composable
private fun fieldStyle(mono: Boolean) = (if (mono) Type.mono.copy(fontSize = Type.small.fontSize) else Type.body).copy(color = palette.ink)

@Composable
private fun Modifier.box() = this.fillMaxWidth().clip(rounded).background(palette.page).border(1.dp, palette.line, rounded)

@Composable
fun Field(
    label: String, value: String, modifier: Modifier = Modifier, note: String? = null, hint: String = "",
    keyboard: KeyboardType = KeyboardType.Text, secret: Boolean = false, onChange: (String) -> Unit,
) = Labelled(label, modifier, note) {
    BasicTextField(
        value, onChange, Modifier.box().semantics { contentDescription = label },
        textStyle = fieldStyle(false), singleLine = true, cursorBrush = SolidColor(palette.ink),
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard, autoCorrectEnabled = false),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        decorationBox = { inner -> Box(fieldPadding) { if (value.isEmpty()) Text(hint, style = Type.body, color = palette.muted); inner() } },
    )
}

@Composable
fun AreaField(label: String, value: TextFieldValue, modifier: Modifier = Modifier, lines: Int = 1, mono: Boolean = false, onChange: (TextFieldValue) -> Unit) =
    Labelled(label, modifier, null) {
        BasicTextField(
            value, onChange, Modifier.box().semantics { contentDescription = label },
            textStyle = fieldStyle(mono), minLines = lines, cursorBrush = SolidColor(palette.ink),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = !mono),
            decorationBox = { inner -> Box(fieldPadding) { inner() } },
        )
    }

/** A whole number. An empty box counts as 0, which the editor then asks about. */
@Composable
fun NumberField(label: String, value: Int, modifier: Modifier = Modifier, unit: String = "", note: String? = null, max: Int = 1_000_000, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf(value.toString()) }
    if ((text.toIntOrNull() ?: 0) != value) text = value.toString()
    Labelled(label, modifier, note) {
        BasicTextField(
            text,
            { t ->
                val digits = t.filter { it in '0'..'9' }.take(7)
                val number = (digits.toIntOrNull() ?: 0).coerceAtMost(max)
                text = if (digits.isEmpty()) "" else number.toString()
                onChange(number)
            },
            Modifier.box().semantics { contentDescription = label }, textStyle = fieldStyle(false), singleLine = true,
            cursorBrush = SolidColor(palette.ink), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            decorationBox = { inner ->
                Row(fieldPadding) {
                    Box(Modifier.weight(1f)) { inner() }
                    if (unit.isNotEmpty()) Text(unit, style = Type.body, color = palette.muted)
                }
            },
        )
    }
}

@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, label: String = "", onPick: (T) -> Unit) = Labelled(label, Modifier.fillMaxWidth(), null) {
    Row(Modifier.fillMaxWidth().height(44.dp).clip(rounded).border(1.dp, palette.line, rounded)) {
        options.forEachIndexed { i, (value, name) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(palette.line))
            val on = value == selected
            Box(
                Modifier.weight(1f).fillMaxHeight().background(if (on) palette.primary else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onPick(value) },
                Alignment.Center,
            ) {
                Text(name, style = Type.small.copy(fontWeight = FontWeight.Medium), color = if (on) palette.onPrimary else palette.ink, maxLines = 1)
            }
        }
    }
}

@Composable
fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) = Labelled(label, modifier, null) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.box().clickable(role = Role.DropdownList) { open = true }.semantics { contentDescription = label }.then(Modifier.padding(start = 14.dp, end = 8.dp, top = 11.dp, bottom = 11.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(options.find { it.first == selected }?.second.orEmpty(), Modifier.weight(1f), style = Type.body, color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.down, null, tint = palette.muted)
        }
        DropdownMenu(open, { open = false }, containerColor = palette.page) {
            options.forEach { (value, name) ->
                DropdownMenuItem({ Text(name, style = Type.body) }, { open = false; onPick(value) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, minute: Int, modifier: Modifier = Modifier, note: String? = null, onChange: (Int) -> Unit) = Labelled(label, modifier, note) {
    var open by remember { mutableStateOf(false) }
    Text(
        clock(minute),
        Modifier.box().clickable(role = Role.Button) { open = true }.semantics { contentDescription = "$label ${clock(minute)}" }.then(fieldPadding),
        style = Type.body, color = palette.ink,
    )
    if (open) {
        val state = rememberTimePickerState(minute / 60, minute % 60, true)
        AlertDialog(
            { open = false },
            confirmButton = { TextAction("Set time") { open = false; onChange(state.hour * 60 + state.minute) } },
            dismissButton = { TextAction("Cancel") { open = false } },
            text = { TimePicker(state) },
        )
    }
}

@Composable
fun DayPicker(days: Set<Int>, onChange: (Set<Int>) -> Unit) = Labelled("Days", Modifier.fillMaxWidth(), null) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday").forEachIndexed { i, name ->
            val on = i + 1 in days
            Box(
                Modifier.weight(1f).height(44.dp).clip(rounded).background(if (on) palette.primary else palette.page).border(1.dp, if (on) palette.primary else palette.line, rounded)
                    .toggleable(on, role = Role.Checkbox) { onChange(if (on) days - (i + 1) else days + (i + 1)) }
                    .semantics { contentDescription = name },
                Alignment.Center,
            ) { Text(name.take(1), style = Type.button, color = if (on) palette.onPrimary else palette.ink) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ValueChips(names: List<String>, onPick: (String) -> Unit) = Column {
    Note("Tap to insert a live value")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEach { name ->
            Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { onPick("{{$name}}") }, Alignment.Center) {
                Text(
                    name.replace('_', ' '), Modifier.clip(rounded).background(palette.chip).padding(12.dp, 8.dp),
                    style = Type.small.copy(fontWeight = FontWeight.Medium), color = palette.ink,
                )
            }
        }
    }
}

/** The logo's cord, running from the trigger to each action. */
@Composable
fun Hop(trigger: String, conditions: List<String>, actions: List<String>, modifier: Modifier = Modifier) {
    val p = palette
    val rows = 24 * conditions.size
    Box(modifier.fillMaxWidth()) {
        Canvas(Modifier.width(40.dp).height((62 + rows + 34 * (actions.size - 1).coerceAtLeast(0)).dp)) {
            fun d(v: Float) = v.dp.toPx()
            val cord = Stroke(d(3.5f))
            if (actions.isNotEmpty()) {
                drawPath(
                    Path().apply {
                        moveTo(d(9f), d(14f))
                        if (rows > 0) lineTo(d(9f), d(14f + rows))
                        cubicTo(d(9f), d(38f + rows), d(10f), d(48f + rows), d(21f), d(48f + rows))
                    },
                    p.cord, style = cord,
                )
            }
            for (i in 1 until actions.size) {
                val y = 48f + rows + 34f * (i - 1)
                drawPath(
                    Path().apply {
                        moveTo(d(22f), d(y + 6))
                        cubicTo(d(10f), d(y + 12), d(10f), d(y + 28), d(21f), d(y + 34))
                    },
                    p.cord, style = cord,
                )
            }
            drawCircle(p.ink, d(6.5f), Offset(d(9f), d(14f)))
            actions.indices.forEach { i ->
                val at = Offset(d(28f), d(48f + rows + 34f * i))
                drawCircle(p.card, d(5.5f), at)
                drawCircle(p.ink, d(5.5f), at, style = Stroke(d(3f)))
            }
        }
        Column {
            Line(trigger, 28.dp, 28.dp, Type.item, p.ink)
            conditions.forEach { Line("Only if: ${it.replaceFirstChar(Char::lowercase)}", 24.dp, 28.dp, Type.small, p.muted) }
            Spacer(Modifier.height(3.dp))
            actions.forEach { Line(it, 34.dp, 46.dp, Type.body, p.ink) }
        }
    }
}

@Composable
private fun Line(text: String, height: Dp, start: Dp, style: TextStyle, color: Color) = Box(Modifier.height(height).padding(start = start), Alignment.CenterStart) {
    Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Dot(filled: Boolean) {
    val ink = palette.ink
    Canvas(Modifier.size(18.dp)) {
        if (filled) drawCircle(ink, 7.dp.toPx()) else drawCircle(ink, 6.dp.toPx(), style = Stroke(3.5.dp.toPx()))
    }
}

@Composable
fun TopBar(title: String, onBack: () -> Unit, end: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.back, "Back", onClick = onBack)
        Heading(title, Modifier.weight(1f).padding(start = 4.dp), Type.bar)
        end()
    }

@Composable
fun Centered(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.fillMaxWidth().padding(32.dp), style = Type.body, color = palette.muted, textAlign = TextAlign.Center)
