package io.github.mangi.eta.agent.voice

import java.text.Normalizer
import java.util.Locale

internal data class WakeKeyword(
    val asset: String,
    val result: String = "eta",
    val streamKeywords: String = "",
) {
    fun matches(keyword: String) = keyword == result
}

internal sealed interface CustomWakePhrase {
    data class Ready(val text: String, val keyword: WakeKeyword) : CustomWakePhrase
    data class Unsupported(val segment: String) : CustomWakePhrase
    data object InvalidLength : CustomWakePhrase
}

/** This model uses partial pinyin (initial + toned final), not character tokens. */
internal class WakeKeywordCompiler(tokens: List<String>, lexicon: List<String>) {
    private val modelTokens = tokens.map { it.substringBefore(' ') }.filterNot { it.startsWith('<') }.toSet()
    private val syllables = mutableMapOf<String, List<String>>()
    private val readings = mutableMapOf<Char, String>()

    init {
        lexicon.forEach { line ->
            val key = line.substringBefore('\t')
            val value = line.substringAfter('\t')
            if (key.length == 1 && key[0] in HAN) readings[key[0]] = value
            else syllables[key] = value.split(' ')
        }
    }

    fun compile(input: String): CustomWakePhrase {
        if (input.length > MAX_INPUT || input.isBlank()) return CustomWakePhrase.InvalidLength
        if (input.any { it.isISOControl() }) return CustomWakePhrase.Unsupported("↵")
        val text = Normalizer.normalize(input.trim().lowercase(Locale.ROOT), Normalizer.Form.NFC)
            .replace(Regex(" +"), " ")
        val encoded = mutableListOf<String>()
        var spokenSyllables = 0
        // Keep display text separate: only validated lexicon tokens reach the native parser.
        for (match in SEGMENT.findAll(text)) {
            val segment = match.value
            val first = segment.first()
            val han = when {
                first.isWhitespace() || PUNCTUATION.matches(segment) -> continue
                first.isDigit() -> DIGITS[first.digitToInt()].toString()
                first in HAN -> segment
                segment == "eta" -> "埃塔"
                else -> null
            }
            val parts = han?.map { readings[it] ?: return CustomWakePhrase.Unsupported(it.toString()) }
                ?: listOf(segment)
            for (part in parts) {
                val phonemes = syllables[part]?.takeIf { modelTokens.containsAll(it) }
                    ?: return CustomWakePhrase.Unsupported(segment)
                encoded += phonemes
                spokenSyllables++
            }
        }
        if (spokenSyllables !in 2..24) return CustomWakePhrase.InvalidLength
        return CustomWakePhrase.Ready(
            text, WakeKeyword(
                asset = "eta-wake/custom-base.txt",
                result = "eta_custom",
                streamKeywords = encoded.joinToString(" ") + " @eta_custom",
            ),
        )
    }

    companion object {
        const val MAX_INPUT = 96
        private const val DIGITS = "零一二三四五六七八九"
        private val PUNCTUATION = Regex("""\p{P}""")
        private val SEGMENT = Regex("""\p{IsLatin}+|[\s\S]""")
        private val HAN = '\u4e00'..'\u9fff'
    }
}
