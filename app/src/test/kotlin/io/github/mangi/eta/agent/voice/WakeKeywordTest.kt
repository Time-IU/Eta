package io.github.mangi.eta.agent.voice

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeKeywordTest {
    private val assets = listOf(File("src/main/assets/eta-wake"), File("app/src/main/assets/eta-wake"))
        .first { it.isDirectory }
    private val tokens = assets.resolve("tokens.txt").readLines()
    private val lexicon = assets.resolve("custom-pinyin.tsv").readLines()
    private val compiler = WakeKeywordCompiler(tokens, lexicon)

    @Test fun compilesActualModelTokensForSimplifiedTraditionalAndPinyin() {
        for (input in listOf("法国", "法國", "  FA\u030c   GUÓ ")) {
            val result = compiler.compile(input) as CustomWakePhrase.Ready
            assertEquals("f ǎ g uó @eta_custom", result.keyword.streamKeywords)
            assertEquals(0L, File(assets.parentFile, result.keyword.asset).length())
            assertTrue(result.keyword.matches("eta_custom"))
            assertFalse(result.keyword.matches("eta"))
            assertFalse(result.keyword.matches(""))
        }
        val explicitlyDisambiguated = compiler.compile("nǐ hǎo") as CustomWakePhrase.Ready
        assertEquals("n ǐ h ǎo @eta_custom", explicitlyDisambiguated.keyword.streamKeywords)
    }

    private fun stream(input: String) = (compiler.compile(input) as CustomWakePhrase.Ready).keyword.streamKeywords

    @Test fun helloAndRepeatedHaveIndependentModelReadings() {
        val inventory = tokens.map { it.substringBefore(' ') }.toSet()
        for (file in listOf("keywords.txt", "repeated.txt")) {
            val lines = assets.resolve(file).readLines()
            val expected = if (file == "keywords.txt") "n ǐ h ǎo āi t ǎ" else "y ī t ǎ y ī t ǎ"
            assertEquals("$expected @eta", lines.first())
            for (line in lines) {
                assertTrue(line.endsWith(" @eta"))
                assertTrue(inventory.containsAll(line.removeSuffix(" @eta").split(' ')))
            }
        }
        for (text in listOf("你好，埃塔", "你好Eta", "你好、eTA！", "nǐ/hǎo ETA", "你好 @eta")) {
            assertEquals("n ǐ h ǎo āi t ǎ @eta_custom", stream(text))
        }
        assertEquals("y ī t ǎ @eta_custom", stream("伊塔"))
        val missing = WakeKeywordCompiler(tokens.filterNot { it.startsWith("āi ") }, lexicon)
        assertTrue(missing.compile("Eta") is CustomWakePhrase.Unsupported)
    }

    @Test fun readsEachDigitAndNeverForwardsNativeModifiers() {
        assertEquals("l íng y ī èr s ān s ì w ǔ l iù q ī b ā j iǔ @eta_custom", stream("0123456789"))
        assertEquals("āi t ǎ l íng èr @eta_custom", stream("Eta #０:2"))
    }

    @Test fun enforcesSyllableAndRawInputLimitsSeparately() {
        assertTrue(compiler.compile("Eta") is CustomWakePhrase.Ready)
        assertTrue(compiler.compile("法".repeat(24)) is CustomWakePhrase.Ready)
        assertTrue(compiler.compile("Eta" + ",".repeat(93)) is CustomWakePhrase.Ready)
        assertEquals(CustomWakePhrase.InvalidLength, compiler.compile("Eta" + ",".repeat(94)))
    }

    @Test fun rejectsUnsupportedInput() {
        for (input in listOf("Hello Eta", "ni3 hao3", "法国🎵", "beta", "法国\n法国")) {
            assertTrue(input, compiler.compile(input) is CustomWakePhrase.Unsupported)
        }
        for (input in listOf("", "法", "，，", "法".repeat(25), " ".repeat(97))) {
            assertEquals(input, CustomWakePhrase.InvalidLength, compiler.compile(input))
        }
    }

    @Test fun checksLexiconOutputAgainstActualTokenInventory() {
        val missing = WakeKeywordCompiler(tokens.filterNot { it.startsWith("uó ") }, lexicon)
        assertTrue(missing.compile("法国") is CustomWakePhrase.Unsupported)
    }
}
