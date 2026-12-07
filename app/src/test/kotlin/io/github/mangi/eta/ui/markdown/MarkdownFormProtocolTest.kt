package io.github.mangi.eta.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class MarkdownFormProtocolTest {
    @Test fun parsesBoundedSchemaAndChoiceOptions() {
        val form = parseMarkdownForm("""{"version":1,"title":"Setup","submitLabel":"Confirm","fields":[{"id":"name","label":"Name","type":"text","required":true},{"id":"mode","label":"Mode","type":"choice","required":false,"options":["A","B"]}]}""")!!
        assertEquals(2, form.fields.size)
        assertEquals(listOf("A", "B"), form.fields[1].options)
    }

    @Test fun omittedRequiredMeansOptional() {
        val form = parseMarkdownForm("""{"version":1,"title":"T","submitLabel":"Go","fields":[{"id":"name","label":"Name","type":"text"}]}""")!!
        assertFalse(form.fields.single().required)
        assertTrue(validateMarkdownFormValues(form, emptyMap()).isEmpty())
    }

    @Test fun rejectsDuplicateIdsUnknownPropertiesAndOversizedInput() {
        val duplicate = """{"version":1,"title":"T","submitLabel":"Go","fields":[{"id":"x","label":"A","type":"text","required":false},{"id":"x","label":"B","type":"text","required":false}]}"""
        assertNull(parseMarkdownForm(duplicate))
        assertNull(parseMarkdownForm(duplicate.replace("\"submitLabel\":\"Go\"", "\"submitLabel\":\"Go\",\"tool\":\"run\"")))
        assertNull(parseMarkdownForm(" ".repeat(16_385)))
    }

    @Test fun validatesRequiredNumberChoiceAndBooleanValues() {
        val form = parseMarkdownForm("""{"version":1,"title":"T","submitLabel":"Go","fields":[{"id":"n","label":"Number","type":"number","required":true},{"id":"c","label":"Choice","type":"choice","required":true,"options":["a","b"]},{"id":"b","label":"Flag","type":"boolean","required":false}]}""")!!
        assertEquals(setOf("n", "c"), validateMarkdownFormValues(form, mapOf("b" to "false")))
        assertEquals(emptySet<String>(), validateMarkdownFormValues(form, mapOf("n" to "12.5", "c" to "a", "b" to "true")))
        assertEquals(setOf("n", "c"), validateMarkdownFormValues(form, mapOf("n" to "NaN", "c" to "other", "b" to "false")))
    }
    @Test fun parsesRichControlsAndValidatesTypedDefaults() {
        val form = parseMarkdownForm(schema(
            field("segmented", "a", """, "options":["A","B"], "default":"B""""),
            field("slider", "b", """, "min":0.1, "max":0.9, "step":0.2, "unit":"kg", "default":0.7"""),
            field("checkbox", "c", """, "options":["a,b","B"], "default":["B","a,b"]"""),
            field("switch", "d", """, "default":true"""),
            field("select", "e", """, "options":["A","B"], "placeholder":"Pick""""),
            field("textarea", "f", """, "default":"first\nsecond""""),
            field("boolean", "g"),
        ))!!
        assertEquals(listOf(MarkdownFormFieldType.Segmented, MarkdownFormFieldType.Slider,
            MarkdownFormFieldType.CheckboxGroup, MarkdownFormFieldType.Switch, MarkdownFormFieldType.Select,
            MarkdownFormFieldType.Textarea, MarkdownFormFieldType.Boolean), form.fields.map { it.type })
        val initial = initialMarkdownFormValues(form)
        assertEquals(mapOf("a" to "B", "b" to "0.7", "c" to """["a,b","B"]""", "d" to "true", "f" to "first\nsecond",
            "g" to "false"), initial)
        assertTrue(validateMarkdownFormValues(form, initial).isEmpty())
    }

    @Test fun numberErrorsDistinguishFormatRangeAndStep() {
        val numeric = parseMarkdownForm(schema(field("number", extra = """, "min":-0.3, "max":0.7, "step":0.2, "unit":" kg """")))!!.fields.single()
        assertEquals("kg", numeric.unit)
        assertNull(markdownFormFieldError(numeric, "-0.3"))
        assertNull(markdownFormFieldError(numeric, "0.7"))
        assertNull(markdownFormFieldError(numeric, "3e-1"))
        assertNull(markdownFormFieldError(numeric, ""))
        assertEquals(MarkdownFormError.Required, markdownFormFieldError(numeric.copy(required = true), ""))
        assertEquals(MarkdownFormError.Number, markdownFormFieldError(numeric, "0.3 kg"))
        assertEquals(MarkdownFormError.Range, markdownFormFieldError(numeric, "-0.4"))
        assertEquals(MarkdownFormError.Range, markdownFormFieldError(numeric, "1e-2147483647"))
        assertEquals(MarkdownFormError.Step, markdownFormFieldError(numeric, "0.2"))
        assertEquals(MarkdownFormError.TooLong, markdownFormFieldError(numeric, "1".repeat(501)))
        val fromZero = parseMarkdownForm(schema(field("number", extra = """, "step":0.5""")))!!.fields.single()
        assertNull(markdownFormFieldError(fromZero, "-1.5"))
        assertEquals(MarkdownFormError.Step, markdownFormFieldError(fromZero, "-1.2"))
    }

    @Test fun sliderTicksAreExactForSmallIntervalsAndLargeOffsets() {
        val form = parseMarkdownForm(schema(
            field("slider", "tiny", """, "min":0, "max":1e-18"""),
            field("slider", "large", """, "min":999999999999.1, "max":999999999999.9, "step":0.2"""),
        ))!!
        assertEquals(mapOf("tiny" to "0", "large" to "999999999999.1"), initialMarkdownFormValues(form))
        form.fields.forEach { slider ->
            for (tick in 0..slider.sliderIntervals) {
                val value = slider.sliderValueAt(tick)
                assertNull(markdownFormFieldError(slider, value))
                assertEquals(tick, slider.sliderTick(value))
            }
        }
        assertEquals("999999999999.9", form.fields[1].sliderValueAt(4))
    }

    @Test fun checkboxEncodingIsStableAndValidationFailsClosed() {
        val form = parseMarkdownForm(schema(field("checkbox_group", extra = """, "options":["a,b","\"quoted\"","Z"]""", required = true)))!!
        val field = form.fields.single()
        val options = field.options
        val encoded = encodeCheckboxValues(options, options.reversed())
        assertEquals(encodeCheckboxValues(options, options), encoded)
        assertEquals(options, decodeCheckboxValues(encoded))
        assertNull(markdownFormFieldError(field, encoded))
        assertEquals(MarkdownFormError.Required, markdownFormFieldError(field, "[]"))
        assertNull(markdownFormFieldError(field.copy(required = false), "[]"))
        listOf("not JSON", "[1]", """["a,b","no"]""", """["Z","Z"]""", """["Z","a,b"]""", encoded + " x").forEach {
            assertEquals(it, MarkdownFormError.Option, markdownFormFieldError(field, it))
        }
    }

    @Test fun rejectsUnsupportedSchemaKeysTypesAndBounds() {
        val rejected = listOf(
            field("button"), field("text", extra = """, "action":"run""""), field("text", extra = """, "min":1"""),
            field("text", extra = """, "default":null"""), field("text", extra = """, "default":true"""),
            field("number", extra = """, "min":"1""""), field("number", extra = """, "min":2, "max":1"""),
            field("number", extra = """, "step":0"""), field("number", extra = """, "step":-1"""),
            field("number", extra = """, "max":1e13"""), field("number", extra = """, "step":1e-1000000"""),
            field("number", extra = """, "unit":"\n""""), field("number", extra = """, "unit":"${"x".repeat(25)}""""),
            field("number", extra = """, "max":4, "default":5"""), field("slider", extra = """, "min":1"""),
            field("slider", extra = """, "min":1, "max":1"""),
            field("slider", extra = """, "min":0, "max":1, "step":0.3"""),
            field("slider", extra = """, "min":0, "max":1001, "step":1"""),
            field("segmented"), field("select", extra = """, "options":["A","A"]"""),
            field("select", extra = """, "options":["A"], "default":"B""""),
            field("select", extra = """, "options":[23]"""),
            field("select", extra = ", \"options\":${(1..21).joinToString(prefix = "[", postfix = "]") { "\"$it\"" }}"),
            field("checkbox", extra = """, "options":["a"], "default":["a","a"]"""),
            field("checkbox", extra = ", \"options\":${(1..7).joinToString(prefix = "[", postfix = "]") { "\"${"x".repeat(78)}$it\"" }}"),
            field("switch", extra = """, "default":"true""""),
            field("textarea", extra = """, "default":"${"x".repeat(501)}""""),
        )
        rejected.forEach { assertNull(it, parseMarkdownForm(schema(it))) }
        assertNull(parseMarkdownForm(schema(field("text")) + "{}"))
        assertNull(parseMarkdownForm(schema(field("text")).replace("\"required\":false", "\"required\":\"false\"")))
    }

    @Test fun confirmedFormUsesReadableLabelsUnitsAndChoices() {
        val form = parseMarkdownForm(schema(
            field("slider", "length", extra = """, "min":4, "max":128, "step":1, "unit":"K"""")
                .replace("Field length", "上下文长度"),
            field("checkbox", "caps", extra = """, "options":["日程整理","文件查找"]""", required = true)
                .replace("Field caps", "常用能力"),
            field("text", "nickname"),
        ))!!
        val selected = encodeCheckboxValues(form.fields[1].options, listOf("文件查找", "日程整理"))
        val values = mapOf("length" to "32", "caps" to selected, "nickname" to " ", "tool" to "run")
        assertNull(formatConfirmedMarkdownForm(form, values + ("caps" to "[]")))
        val result = formatConfirmedMarkdownForm(form, values)!!
        assertEquals("上下文长度：32 K\n常用能力：日程整理、文件查找", result)
        val merged = "existing draft  \n\n$result"
        assertEquals(merged, mergeConfirmedFormIntoDraft("existing draft  ", result))
        assertEquals(merged, mergeConfirmedFormIntoDraft(merged, result))
    }

    @Test fun emptyOptionalCheckboxDoesNotCreateDraftAndTextareaKeepsLineBreaks() {
        val form = parseMarkdownForm(schema(
            field("checkbox", "options", extra = """, "options":["A","B"]"""),
            field("textarea", "note"),
        ))!!
        assertNull(formatConfirmedMarkdownForm(form, mapOf("options" to "[]")))
        assertEquals("Field note：alpha\n  beta", formatConfirmedMarkdownForm(form, mapOf("note" to "alpha\nbeta")))
    }

    private fun schema(vararg fields: String) =
        """{"version":1,"title":"T","submitLabel":"Go","fields":[${fields.joinToString()}]}"""

    private fun field(type: String, id: String = "x", extra: String = "", required: Boolean = false) =
        """{"id":"$id","label":"Field $id","type":"$type","required":$required$extra}"""
}
