package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.assertEquals
import com.sourcepoint.cmplibrary.assertNull
import com.sourcepoint.cmplibrary.model.MessageLanguage
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiLanguageTest {

    // Languages Didomi ships translations for (didomi_master_config.json, "languages.available")
    private val didomiAvailable = setOf(
        "ar", "ar-JO", "az-AZ", "be", "bg", "bn-IN", "bs", "ca", "cs", "cy", "da", "de", "de-AT", "de-CH", "el", "en", "en-CA",
        "en-GB", "en-NZ", "es", "et", "eu", "fi", "fil", "fr", "fr-BE", "fr-CA", "gl", "he", "hi-IN", "hr", "hu", "id", "it",
        "ja", "ka", "ko", "lt", "lv", "mk-MK", "ms", "mt", "nl", "nl-BE", "no", "pl", "pt-BR", "pt-PT", "ro", "ru", "sk", "sl",
        "sq", "sr", "sr-Latn", "sv", "sw", "th", "tl", "tr", "uk", "vi", "zh-CN", "zh-TW",
    )

    @Test
    fun `GIVEN every message language but the default VERIFY it maps to a language Didomi ships`() {
        MessageLanguage.entries.filter { it != MessageLanguage.BROWSER_DEFAULT }.forEach {
            val code = it.toDidomiCode()
            assertTrue("$it mapped to $code", code in didomiAvailable)
        }
    }

    @Test
    fun `GIVEN languages with regional or script variants VERIFY Didomi codes`() {
        MessageLanguage.CHINESE_SIMPLIFIED.toDidomiCode().assertEquals("zh-CN")
        MessageLanguage.CHINESE_TRADITIONAL.toDidomiCode().assertEquals("zh-TW")
        MessageLanguage.PORTUGUESE_BRAZIL.toDidomiCode().assertEquals("pt-BR")
        MessageLanguage.PORTUGUESE_PORTUGAL.toDidomiCode().assertEquals("pt-PT")
        MessageLanguage.SERBIAN_CYRILLIC.toDidomiCode().assertEquals("sr")
        MessageLanguage.SERBIAN_LATIN.toDidomiCode().assertEquals("sr-Latn")
        MessageLanguage.SPANISH.toDidomiCode().assertEquals("es")
    }

    @Test
    fun `GIVEN the browser default VERIFY no language is requested`() {
        MessageLanguage.BROWSER_DEFAULT.toDidomiCode().assertNull()
        resolveDidomiLanguage(null, MessageLanguage.BROWSER_DEFAULT).assertNull()
    }

    @Test
    fun `GIVEN both a Didomi language and a message language VERIFY the Didomi one wins`() {
        resolveDidomiLanguage("fr-CA", MessageLanguage.GERMAN).assertEquals("fr-CA")
    }

    @Test
    fun `GIVEN only a message language VERIFY it is mapped`() {
        resolveDidomiLanguage(null, MessageLanguage.PORTUGUESE_BRAZIL).assertEquals("pt-BR")
    }

    @Test
    fun `GIVEN a blank Didomi language VERIFY it is treated as unset`() {
        resolveDidomiLanguage("  ", MessageLanguage.ITALIAN).assertEquals("it")
        resolveDidomiLanguage("", MessageLanguage.BROWSER_DEFAULT).assertNull()
    }

    @Test
    fun `GIVEN a Didomi language with surrounding spaces VERIFY it is trimmed`() {
        resolveDidomiLanguage(" en ", MessageLanguage.BROWSER_DEFAULT).assertEquals("en")
    }
}

class LanguageUpdateGateTest {

    @Test
    fun `GIVEN a request that is accepted VERIFY the gate waits until it ends`() {
        val gate = LanguageUpdateGate()
        gate.begin { }.assertEquals(true)
        gate.isPending.assertEquals(true)
        gate.end().assertEquals(true)
        gate.isPending.assertEquals(false)
    }

    @Test
    fun `GIVEN a request that throws VERIFY nothing is awaited`() {
        val gate = LanguageUpdateGate()
        gate.begin { error("Didomi is not ready") }.assertEquals(false)
        gate.isPending.assertEquals(false)
        gate.end().assertEquals(false)
    }

    @Test
    fun `GIVEN both the event and the timeout VERIFY only the first one resumes`() {
        val gate = LanguageUpdateGate()
        gate.begin { }
        gate.end().assertEquals(true)
        gate.end().assertEquals(false)
    }

    @Test
    fun `GIVEN no request VERIFY ending is a no-op`() {
        LanguageUpdateGate().end().assertEquals(false)
    }
}
