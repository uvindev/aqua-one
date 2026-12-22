package com.iamuvin.copilot.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.0 Part I: messages read aloud. Parsing each app's notifications, speakable names, the per-sender gap and ids. */
class MsgTest {
    private fun p(pkg: String, title: String?, text: String?, conv: String? = null, summary: Boolean = false,
                  group: Boolean = false, self: String? = null) = Msg.parse(pkg, title, text, conv, summary, group, self)

    @Test fun whatsappOneToOne() {
        val m = p("com.whatsapp", "Amma", "  Where are you now?  ")!!
        assertEquals("WhatsApp", m.app)
        assertEquals("Amma", m.from)
        assertEquals("Where are you now?", m.text)
        assertFalse(m.group)
        assertNull(p("com.whatsapp.w4b", "Lanka Tyres", "Your tyres are ready")) // Business: not in Msg.APPS
    }

    @Test fun whatsappGroupTitleForm() {
        val m = p("com.whatsapp", "Family: Nimal", "Dinner at 8", group = true)!!
        assertEquals("Nimal in Family", m.from)
        assertTrue(m.group)
        assertEquals("Nimal in Family", p("com.whatsapp", "Family (3 messages): Nimal", "Dinner at 8", group = true)!!.from)
    }

    @Test fun whatsappGroupConversationTitleForm() {
        val m = p("com.whatsapp", "Nimal", "Dinner at 8", conv = "Family")!!
        assertEquals("Nimal in Family", m.from)
        assertTrue(m.group)
        assertEquals("Nimal in Family", p("com.whatsapp", "Family: Nimal", "Dinner at 8", conv = "Family")!!.from)
        assertEquals("Nimal in Family", p("com.whatsapp", "Nimal", "Dinner at 8", conv = "Family (5 messages)")!!.from)
    }

    @Test fun atForm() {
        assertEquals("Kasun in Office", p("org.telegram.messenger", "Kasun @ Office", "Standup moved", group = true)!!.from)
    }

    @Test fun conversationTitleSameAsSenderIsOneName() {
        val m = p("com.google.android.apps.messaging", "Dialog", "Your bill is due", conv = "Dialog")!!
        assertEquals("Dialog", m.from)
        assertEquals("Messages", m.app)
    }

    @Test fun messagesAndTelegramOneToOne() {
        assertEquals("+94 77 123 4567", p("com.google.android.apps.messaging", "+94 77 123 4567", "Call me")!!.from)
        val t = p("org.telegram.messenger", "Ishara", "On my way")!!
        assertEquals("Telegram", t.app)
        assertEquals("Ishara", t.from)
        assertNull(p("org.telegram.messenger.web", "Ishara", "On my way")) // the web build: not in Msg.APPS
    }

    @Test fun onlyThreeApps() {
        assertEquals(setOf("com.whatsapp", "com.google.android.apps.messaging", "org.telegram.messenger"), Msg.APPS.keys)
    }

    @Test fun unknownSummaryBlankAndSelfAreNull() {
        assertNull(p("com.facebook.orca", "Amma", "Hi"))
        assertNull(p("com.whatsapp", "WhatsApp", "2 new messages", summary = true))
        assertNull(p("com.whatsapp", "Amma", null))
        assertNull(p("com.whatsapp", "Amma", "   "))
        assertNull(p("com.whatsapp", "Family: Uvin", "I'll bring it", group = true, self = "uvin"))
        assertNotNull(p("com.whatsapp", "Family: Nimal", "OK", group = true, self = "Uvin"))
    }

    @Test fun statusNotesAreNull() {
        for (s in listOf("Checking for new messages", "WhatsApp Web is currently active", "Backup in progress",
                "Backup in progress (45%)", "5 new messages", "1 new message", "3 messages from 2 chats")) {
            assertNull(s, p("com.whatsapp", "WhatsApp", s))
        }
        for (s in listOf("Updating…", "Updating...", "Waiting for network", "Waiting for network…")) {
            assertNull(s, p("org.telegram.messenger", "Telegram", s))
        }
        assertNotNull(p("com.whatsapp", "Amma", "Updating you on the plan: 5 new messages soon"))
    }

    @Test fun longTextCutAt300() {
        val m = p("com.whatsapp", "Amma", "a".repeat(500))!!
        assertEquals(Msg.MAX, m.text.length)
        assertEquals(300, Msg.MAX)
        assertEquals("x".repeat(300), p("com.whatsapp", "Amma", "x".repeat(300))!!.text)
    }

    @Test fun cutNeverSplitsASurrogatePair() {
        val m = p("com.whatsapp", "Amma", "a".repeat(299) + "😀😀")!! // the emoji straddles char 300
        assertEquals("a".repeat(299), m.text)
        assertFalse(Character.isHighSurrogate(m.text.last()))
    }

    @Test fun sinhalaKeptWhole() {
        val si = "ඔයා කොහෙද ඉන්නේ? ශ්‍රී ලංකා"
        assertEquals(si, p("com.whatsapp", "අම්මා", si)!!.text)
        val in6 = "ශ්‍රී ".repeat(60) // 6 chars each, the cut lands on the 50th's trailing space
        assertEquals(in6.take(300).trimEnd(), p("com.whatsapp", "අම්මා", in6)!!.text)
    }

    @Test fun fromCappedAt40() {
        val m = p("com.whatsapp", "Nimal", "Hi", conv = "The Very Long Name Of Our Extended Family Group")!!
        assertEquals(40, m.from.length)
        assertTrue(m.from.startsWith("Nimal in The Very Long"))
    }

    @Test fun speakableStripsEmojiAndSymbols() {
        assertEquals("Amma", Msg.speakable("Amma ❤️"))
        assertEquals("Nimal Perera", Msg.speakable("🚗 Nimal   Perera 🇱🇰"))
        assertEquals("Mom Dad", Msg.speakable("Mom❤️Dad"))
        assertEquals("O'Brien Jean-Luc", Msg.speakable("O'Brien  Jean-Luc!!"))
        assertEquals("94 77 123 4567", Msg.speakable("+94 77 123 4567"))
        assertEquals("Kasun in Office", Msg.speakable("Kasun in Office ☕"))
        assertEquals("Family", Msg.speakable("👨‍👩‍👧 Family"))
    }

    @Test fun speakableKeepsSinhala() {
        assertEquals("අම්මා", Msg.speakable("අම්මා 💕"))
        assertEquals("ශ්‍රී", Msg.speakable("ශ්‍රී"))
    }

    @Test fun speakableFallsBackToSomeone() {
        assertEquals("someone", Msg.speakable("❤️🔥"))
        assertEquals("someone", Msg.speakable("  "))
        assertEquals("someone", Msg.speakable("- '"))
        assertEquals("someone", Msg.speakable(""))
    }

    @Test fun announceGap() {
        val a = Msg.Announce()
        assertTrue(a.allow("Amma", 0))
        assertFalse(a.allow("Amma", 119_900))
        assertTrue(a.allow("Amma", 120_000))
        assertFalse(a.allow("AMMA", 120_001))
    }

    @Test fun announceDeniedDoesNotExtendGap() {
        val a = Msg.Announce()
        assertTrue(a.allow("Amma", 0))
        assertFalse(a.allow("Amma", 100_000))
        assertTrue(a.allow("Amma", 120_000))
    }

    @Test fun announcePerSender() {
        val a = Msg.Announce()
        assertTrue(a.allow("Amma", 0))
        assertTrue(a.allow("Nimal in Family", 1_000))
        assertFalse(a.allow("amma", 2_000))
        assertFalse(a.allow("Nimal in Family", 60_000))
        assertTrue(a.allow("Nimal in Family", 121_000))
        val b = Msg.Announce(gapMs = 10_000)
        assertTrue(b.allow("Amma", 0))
        assertTrue(b.allow("Amma", 10_000))
    }

    @Test fun idShortAndStable() {
        val i = Msg.id("com.whatsapp", "0|com.whatsapp|1|abc|10123")
        assertEquals("788ae2c6839b", i) // shasum -a 256 of "com.whatsapp|0|com.whatsapp|1|abc|10123"
        assertEquals(i, Msg.id("com.whatsapp", "0|com.whatsapp|1|abc|10123"))
        assertNotEquals(i, Msg.id("com.whatsapp.w4b", "0|com.whatsapp|1|abc|10123"))
    }

    // Review 2026-12-22.
    @Test fun reviewFixes() {
        assertEquals("Updating...", Msg.parse("com.whatsapp", "Amma", "Updating...", null, false, false, null)?.text)
        assertEquals(null, Msg.parse("org.telegram.messenger", "Telegram", "Updating…", null, false, false, null))
        assertEquals("hi", Msg.parse("com.whatsapp", "Kasun", "hi", null, false, false, "")?.text)
        assertEquals("𝐍𝐢𝐦𝐚𝐥", Msg.speakable("𝐍𝐢𝐦𝐚𝐥"))
    }
}
