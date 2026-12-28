package io.github.mangi.eta.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/** Callback runs only from the explicit confirm button; it must enqueue a draft, never execute tools. */
@Composable
internal fun MarkdownFormBlock(
    form: MarkdownForm,
    style: MarkdownStyle,
    onConfirmed: (Map<String, String>) -> Unit,
) {
    val values = remember(form) { mutableStateMapOf<String, String>().apply { putAll(initialMarkdownFormValues(form)) } }
    var attempted by remember(form) { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp)
            .background(colors.surfaceContainer, shape)
            .border(1.dp, style.subtleBorderColor, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(form.title, style = style.body, color = colors.onSurface, fontWeight = FontWeight.SemiBold)
        form.fields.forEach { field ->
            val value = values[field.id].orEmpty()
            val message = if (attempted) markdownFormFieldError(field, value)?.let { formErrorMessage(field, it) } else null
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(field.label + if (field.required) " *" else "", style = style.table,
                    color = colors.onSurface, fontWeight = FontWeight.Medium)
                MarkdownFormControl(form, field, value, style, message) { values[field.id] = it }
                if (message != null) Text(message, style = style.table, color = colors.error)
            }
        }
        Text(
            text = form.submitLabel,
            modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(12.dp))
                .background(colors.primary).clickable(role = Role.Button) {
                    attempted = true
                    val snapshot = values.toMap()
                    if (validateMarkdownFormValues(form, snapshot).isEmpty()) onConfirmed(snapshot)
                }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            style = style.body,
            color = colors.onPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun MarkdownFormControl(
    form: MarkdownForm,
    field: MarkdownFormField,
    value: String,
    style: MarkdownStyle,
    message: String?,
    onChange: (String) -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    when (field.type) {
        MarkdownFormFieldType.Boolean -> FormOption(stringResource(if (value == "true") R.string.markdown_form_yes else R.string.markdown_form_no), value == "true", style,
            Modifier.toggleable(value == "true", role = Role.Checkbox) { onChange(it.toString()) }, checkbox = true)
        MarkdownFormFieldType.Switch -> Switch(
            checked = value == "true",
            onCheckedChange = { onChange(it.toString()) },
            modifier = Modifier.semantics { contentDescription = field.label },
        )
        MarkdownFormFieldType.Choice, MarkdownFormFieldType.Select -> {
            var expanded by remember(form, field.id) { mutableStateOf(false) }
            val select = field.type == MarkdownFormFieldType.Select
            if (select) Text(
                text = (value.ifEmpty { field.placeholder ?: stringResource(R.string.markdown_form_select) }) + if (expanded) " ▴" else " ▾",
                modifier = Modifier.fillMaxWidth().clip(shape).background(colors.surface)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                style = style.body,
                color = if (value.isEmpty()) colors.onSurfaceVariantSummary else colors.onSurface,
            )
            if (!select || expanded) Column(Modifier.selectableGroup()) {
                field.options.forEach { option ->
                    val selected = value == option
                    FormOption(option, selected, style,
                        Modifier.selectable(selected = selected, role = Role.RadioButton) {
                            onChange(option)
                            expanded = false
                        })
                }
                if (select && !field.required && value.isNotEmpty()) Text(
                    stringResource(R.string.markdown_form_clear),
                    modifier = Modifier.clickable(role = Role.Button) { onChange(""); expanded = false }
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    style = style.table, color = colors.primary,
                )
            }
        }
        MarkdownFormFieldType.Segmented -> FlowRow(
            Modifier.fillMaxWidth().selectableGroup().background(colors.surface, shape).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            field.options.forEach { option ->
                val selected = value == option
                Text(option, modifier = Modifier.clip(RoundedCornerShape(9.dp))
                    .background(if (selected) colors.primary else colors.surface)
                    .selectable(selected = selected, role = Role.RadioButton) { onChange(option) }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    style = style.table, color = if (selected) colors.onPrimary else colors.onSurface)
            }
        }
        MarkdownFormFieldType.CheckboxGroup -> {
            val selected = decodeCheckboxValues(value).orEmpty()
            field.options.forEach { option ->
                val checked = option in selected
                FormOption(option, checked, style, Modifier.toggleable(checked, role = Role.Checkbox) {
                    onChange(encodeCheckboxValues(field.options, if (it) selected + option else selected - option))
                }, checkbox = true)
            }
        }
        MarkdownFormFieldType.Slider -> {
            Slider(
                value = field.sliderTick(value).toFloat(),
                onValueChange = { onChange(field.sliderValueAt(it.roundToInt().coerceIn(0, field.sliderIntervals))) },
                valueRange = 0f..field.sliderIntervals.toFloat(),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${field.label}: ${field.withUnit(value)}" },
            )
            Text("${field.withUnit(value)} · ${numberConstraints(field)}", style = style.table,
                color = colors.onSurfaceVariantSummary)
        }
        MarkdownFormFieldType.Text, MarkdownFormFieldType.Textarea, MarkdownFormFieldType.Number -> {
            val textarea = field.type == MarkdownFormFieldType.Textarea
            Row(
                Modifier.fillMaxWidth().background(colors.surface, shape)
                    .border(1.dp, if (message == null) style.subtleBorderColor else colors.error, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { onChange(it.take(MAX_FORM_VALUE_LENGTH)) },
                    singleLine = field.type == MarkdownFormFieldType.Number,
                    minLines = if (textarea) 3 else 1,
                    maxLines = if (textarea) 8 else if (field.type == MarkdownFormFieldType.Text) 4 else 1,
                    cursorBrush = SolidColor(colors.primary),
                    textStyle = style.body.copy(color = colors.onSurface),
                    modifier = Modifier.weight(1f).semantics {
                        contentDescription = field.label
                        if (message != null) error(message)
                    },
                    decorationBox = { inner ->
                        Box {
                            if (value.isEmpty() && field.placeholder != null) {
                                Text(field.placeholder, style = style.body, color = colors.onSurfaceVariantSummary)
                            }
                            inner()
                        }
                    },
                )
                if (field.unit != null) Text(field.unit, style = style.table, color = colors.onSurfaceVariantSummary)
            }
            numberConstraints(field).takeIf { it.isNotEmpty() }?.let {
                Text(it, style = style.table, color = colors.onSurfaceVariantSummary)
            }
        }
    }
}

@Composable
private fun FormOption(text: String, selected: Boolean, style: MarkdownStyle, interaction: Modifier, checkbox: Boolean = false) {
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().then(interaction).heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (checkbox) Checkbox(
            state = if (selected) ToggleableState.On else ToggleableState.Off,
            onClick = null,
            modifier = Modifier.clearAndSetSemantics {},
        ) else Text(if (selected) "◉" else "○",
            modifier = Modifier.clearAndSetSemantics {}, style = style.body, color = colors.primary)
        Text(text, style = style.body, color = colors.onSurface)
    }
}

private fun MarkdownFormField.withUnit(value: String): String = if (unit == null) value else "$value $unit"

@Composable
private fun numberConstraints(field: MarkdownFormField): String = listOfNotNull(
    field.min?.let { "≥ ${field.withUnit(it.displayDecimal())}" },
    field.max?.let { "≤ ${field.withUnit(it.displayDecimal())}" },
    field.step?.let { stringResource(R.string.markdown_form_step, field.withUnit(it.displayDecimal())) },
).joinToString(" · ")

@Composable
private fun formErrorMessage(field: MarkdownFormField, error: MarkdownFormError): String = when (error) {
    MarkdownFormError.Required -> stringResource(if (field.options.isEmpty()) R.string.markdown_form_required else R.string.markdown_form_option_required)
    MarkdownFormError.TooLong -> stringResource(R.string.markdown_form_too_long, MAX_FORM_VALUE_LENGTH)
    MarkdownFormError.Number -> field.unit?.let { stringResource(R.string.markdown_form_number_unit, it) }
        ?: stringResource(R.string.markdown_form_number)
    MarkdownFormError.Range -> listOf(stringResource(R.string.markdown_form_range), numberConstraints(field))
        .filter { it.isNotEmpty() }.joinToString(" ")
    MarkdownFormError.Step -> stringResource(R.string.markdown_form_step_error,
        field.withUnit(field.step!!.displayDecimal()), field.min?.displayDecimal() ?: "0")
    MarkdownFormError.Option -> stringResource(R.string.markdown_form_option)
    MarkdownFormError.Toggle -> stringResource(R.string.markdown_form_toggle)
}
