package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechLangTest {
    @Test fun picksAnInstalledLanguage() {
        assertEquals("en-GB", LinkService.speechLang("en-LK", listOf("en-US", "en-GB"))) // the phone's own has no pack
        assertEquals("en-LK", LinkService.speechLang("en-LK", listOf("en-us", "en-LK")))
        assertEquals("en-US", LinkService.speechLang("si-LK", listOf("de-DE", "en-US")))
        assertEquals("en-AU", LinkService.speechLang("en-LK", listOf("en-AU")))
        assertNull(LinkService.speechLang("en-LK", listOf("de-DE")))
    }
}
