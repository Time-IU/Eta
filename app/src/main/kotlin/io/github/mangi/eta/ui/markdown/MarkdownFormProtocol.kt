package io.github.mangi.eta.ui.markdown

import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal enum class MarkdownFormFieldType {
    Text, Number, Choice, Boolean, Segmented, Slider, CheckboxGroup, Switch, Select, Textarea,
}

internal data class MarkdownFormField(
    val id: String,
    val label: String,
    val type: MarkdownFormFieldType,
    val required: Boolean,
    val options: List<String> = emptyList(),
    val placeholder: String? = null,
    val min: BigDecimal? = null,
    val max: BigDecimal? = null,
    val step: BigDecimal? = null,
    val unit: String? = null,
    val defaultValue: String? = null,
    val sliderIntervals: Int = 0,
) {
    // The slider UI moves over integer ticks, never Float representations of the actual decimals.
    fun sliderValueAt(tick: Int): String = min!!.add(step!!.multiply(tick.toBigDecimal())).displayDecimal()
    fun sliderTick(value: String?): Int = value?.toBigDecimalOrNull()?.subtract(min!!)?.divide(step!!)?.toInt() ?: 0
}

internal data class MarkdownForm(
    val title: String,
    val fields: List<MarkdownFormField>,
    val submitLabel: String,
)

/** eta-ui describes a user-filled form only. It is never an action/tool invocation. */
internal fun parseMarkdownForm(source: String): MarkdownForm? = runCatching {
    require(source.length <= 16_384)
    val root = Json.parseToJsonElement(source) as JsonObject
    require(root.keys == setOf("version", "title", "fields", "submitLabel"))
    require(root.getValue("version").literal() == "1")
    val title = root.getValue("title").string().trim().also { require(it.isNotEmpty() && it.length <= 96) }
    val submit = root.getValue("submitLabel").string().trim().also { require(it.isNotEmpty() && it.length <= 40) }
    val array = root.getValue("fields") as JsonArray
    require(array.size in 1..20)
    val ids = hashSetOf<String>()
    val fields = array.map { element ->
        val obj = element as JsonObject
        require(obj.keys.all { it in FIELD_KEYS })
        val id = obj.getValue("id").string()
        require(ID_PATTERN.matches(id) && ids.add(id))
        val label = obj.getValue("label").string().trim().also { require(it.isNotEmpty() && it.length <= 120) }
        val type = when (obj.getValue("type").string()) {
            "text" -> MarkdownFormFieldType.Text
            "number" -> MarkdownFormFieldType.Number
            "choice" -> MarkdownFormFieldType.Choice
            "boolean" -> MarkdownFormFieldType.Boolean
            "segmented" -> MarkdownFormFieldType.Segmented
            "slider" -> MarkdownFormFieldType.Slider
            "checkbox", "checkbox_group" -> MarkdownFormFieldType.CheckboxGroup
            "switch" -> MarkdownFormFieldType.Switch
            "select" -> MarkdownFormFieldType.Select
            "textarea" -> MarkdownFormFieldType.Textarea
            else -> error("unsupported field type")
        }
        val required = obj["required"]?.literal()?.toBooleanStrict() ?: false
        val options = obj["options"]?.let {
            require(type in OPTION_TYPES)
            val values = it as JsonArray
            require(values.size in 1..20)
            values.map { value -> value.string().also { require(it.isNotBlank() && it.length <= 80) } }
                .also { require(it.distinct().size == it.size) }
        }.orEmpty()
        require((type in OPTION_TYPES) == options.isNotEmpty())
        if (type == MarkdownFormFieldType.CheckboxGroup) {
            // Draft transport limits each value to 500 characters, including JSON escaping.
            require(encodeCheckboxValues(options, options).length <= MAX_FORM_VALUE_LENGTH)
        }
        val placeholder = obj["placeholder"]?.string()?.also { require(it.length <= 120) }
        val numeric = type == MarkdownFormFieldType.Number || type == MarkdownFormFieldType.Slider
        require(numeric || obj.keys.none { it in NUMERIC_KEYS })
        val min = obj.number("min")
        val max = obj.number("max")
        var step = obj.number("step")
        val unit = obj["unit"]?.string()?.trim()?.also {
            require(it.isNotEmpty() && it.length <= 24 && it.none(Char::isISOControl))
        }
        require(min == null || max == null || min <= max)
        require(step == null || step.signum() > 0)
        val intervals = if (type == MarkdownFormFieldType.Slider) {
            require(min != null && max != null && min < max)
            val span = max.subtract(min)
            val stride = step ?: span.movePointLeft(2)
            step = stride
            span.divide(stride).intValueExact().also { require(it in 1..1000) }
        } else 0
        val field = MarkdownFormField(id, label, type, required, options, placeholder, min, max, step, unit,
            sliderIntervals = intervals)
        val default = obj["default"]?.let { value ->
            when (type) {
                MarkdownFormFieldType.CheckboxGroup -> {
                    val choices = (value as JsonArray).map { it.string() }
                    require(choices.size <= options.size && choices.distinct().size == choices.size && choices.all { it in options })
                    encodeCheckboxValues(options, choices)
                }
                MarkdownFormFieldType.Boolean, MarkdownFormFieldType.Switch -> value.literal().toBooleanStrict().toString()
                MarkdownFormFieldType.Number, MarkdownFormFieldType.Slider -> value.schemaNumber().displayDecimal()
                else -> value.string().also { if (type in OPTION_TYPES) require(it in options) }
            }.also { require(markdownFormFieldError(field, it) == null) }
        }
        field.copy(defaultValue = default)
    }
    MarkdownForm(title, fields, submit)
}.getOrNull()

/** Compact JSON string array, always in schema order, independent of tap/default order. */
internal fun encodeCheckboxValues(options: List<String>, selected: Collection<String>): String =
    JsonArray(options.filter { it in selected }.map(::JsonPrimitive)).toString()

internal fun decodeCheckboxValues(value: String): List<String>? = runCatching {
    require(value.length <= MAX_FORM_VALUE_LENGTH)
    (Json.parseToJsonElement(value) as JsonArray).map { it.string() }
}.getOrNull()

internal fun initialMarkdownFormValues(form: MarkdownForm): Map<String, String> = buildMap {
    for (field in form.fields) {
        val initial = field.defaultValue ?: when (field.type) {
            MarkdownFormFieldType.Boolean, MarkdownFormFieldType.Switch -> "false"
            MarkdownFormFieldType.Slider -> field.sliderValueAt(0)
            else -> null
        }
        if (initial != null) put(field.id, initial)
    }
}

internal enum class MarkdownFormError { Required, TooLong, Number, Range, Step, Option, Toggle }

internal fun markdownFormFieldError(field: MarkdownFormField, value: String?): MarkdownFormError? {
    val text = value.orEmpty()
    if (text.length > MAX_FORM_VALUE_LENGTH) return MarkdownFormError.TooLong
    if (field.type == MarkdownFormFieldType.Boolean || field.type == MarkdownFormFieldType.Switch) {
        return if (text == "true" || text == "false") null else MarkdownFormError.Toggle
    }
    if (text.isBlank()) return if (field.required || field.type == MarkdownFormFieldType.Slider) MarkdownFormError.Required else null
    when (field.type) {
        MarkdownFormFieldType.Number, MarkdownFormFieldType.Slider -> {
            val number = text.toBigDecimalOrNull() ?: return MarkdownFormError.Number
            // Legacy unconstrained numbers need no decimal arithmetic; preserve their input syntax.
            if (field.min != null || field.max != null || field.step != null || field.unit != null) {
                if (!number.isBounded() || field.min?.let { number < it } == true || field.max?.let { number > it } == true)
                    return MarkdownFormError.Range
                if (field.step != null && number.subtract(field.min ?: BigDecimal.ZERO).remainder(field.step).signum() != 0)
                    return MarkdownFormError.Step
            }
        }
        MarkdownFormFieldType.Choice, MarkdownFormFieldType.Segmented, MarkdownFormFieldType.Select ->
            if (text !in field.options) return MarkdownFormError.Option
        MarkdownFormFieldType.CheckboxGroup -> {
            val selected = decodeCheckboxValues(text) ?: return MarkdownFormError.Option
            if (encodeCheckboxValues(field.options, selected) != text) return MarkdownFormError.Option
            if (field.required && selected.isEmpty()) return MarkdownFormError.Required
        }
        else -> Unit
    }
    return null
}

internal fun validateMarkdownFormValues(form: MarkdownForm, values: Map<String, String>): Set<String> =
    form.fields.filter { markdownFormFieldError(it, values[it.id]) != null }.mapTo(linkedSetOf()) { it.id }

private fun JsonElement.string(): String = (this as JsonPrimitive).also { require(it.isString) }.content
private fun JsonElement.literal(): String = (this as JsonPrimitive).also { require(!it.isString) }.content
private fun JsonObject.number(key: String): BigDecimal? = this[key]?.schemaNumber()
private fun JsonElement.schemaNumber(): BigDecimal = literal().also { require(JSON_NUMBER.matches(it)) }
    .toBigDecimal().also { require(it.isBounded() && it.scale() <= 18) }
private fun BigDecimal.isBounded(): Boolean = scale() in -12..20 && abs() <= MAX_FORM_NUMERIC_ABS
internal fun BigDecimal.displayDecimal(): String = stripTrailingZeros().toPlainString()

internal const val MAX_FORM_VALUE_LENGTH = 500
internal val MAX_FORM_NUMERIC_ABS = BigDecimal("1000000000000")
private val ID_PATTERN = Regex("[A-Za-z][A-Za-z0-9_-]{0,39}")
private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
private val NUMERIC_KEYS = setOf("min", "max", "step", "unit")
private val FIELD_KEYS = setOf("id", "label", "type", "required", "options", "placeholder", "default") + NUMERIC_KEYS
private val OPTION_TYPES = setOf(MarkdownFormFieldType.Choice, MarkdownFormFieldType.Segmented,
    MarkdownFormFieldType.CheckboxGroup, MarkdownFormFieldType.Select)
