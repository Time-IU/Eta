package io.github.mangi.eta.ui.markdown

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive

/** Small schema-driven reader: no duplicate (including escaped) keys or coercion. */
internal class MarkdownGalleryDocJson(private val source: String) {
    private var index = 0

    private fun take(char: Char): Boolean {
        while (source.getOrNull(index) in listOf(' ', '\t', '\r', '\n')) index++
        if (source.getOrNull(index) != char) return false
        index++
        return true
    }

    fun fields(read: (String) -> Unit) {
        require(take('{'))
        if (take('}')) return
        val seen = mutableSetOf<String>()
        do {
            val key = string()
            require(seen.add(key) && take(':'))
            read(key)
        } while (take(','))
        require(take('}'))
    }

    fun <T> array(max: Int, read: () -> T): List<T> {
        require(take('['))
        if (take(']')) return emptyList()
        val result = mutableListOf<T>()
        do {
            require(result.size < max)
            result += read()
        } while (take(','))
        require(take(']'))
        return result
    }

    fun version() { require(take('1')) }

    fun string(): String {
        require(take('"'))
        val start = index - 1
        while (index < source.length) {
            when (val char = source[index++]) {
                '"' -> return (Json.parseToJsonElement(source.substring(start, index)) as JsonPrimitive).content
                '\\' -> {
                    require(index < source.length)
                    index++
                }
                else -> require(char >= ' ')
            }
        }
        error("Unterminated JSON string")
    }

    fun end() { require(source.substring(index).all { it == ' ' || it == '\t' || it == '\r' || it == '\n' }) }
}
