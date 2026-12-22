package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one voice table: every phrase has one owner, fillers are ignored, and an argument is kept as said. */
class IntentsTest {
    private fun m(text: String, places: Set<String> = emptySet()) = Intents.match(text, places)

    private fun assertMatch(id: String, arg: String?, text: String, places: Set<String> = emptySet()) {
        val r = m(text, places)
        assertEquals(text, id, r?.id)
        assertEquals(text, arg, r?.arg)
    }

    @Test fun everyFixedPhraseHasOneIntent() {
        val owner = HashMap<String, String>()
        for (i in Intents.ALL.filter { !it.arg }) for (p in i.phrases) {
            val n = Intents.normalise(p)
            assertTrue("blank: $p", n.isNotEmpty())
            val prev = owner.put(n, i.id)
            assertTrue("\"$p\" is in both $prev and ${i.id}", prev == null || prev == i.id)
        }
    }

    @Test fun everyFixedPhraseMatchesItsIntent() {
        for (i in Intents.ALL.filter { !it.arg }) for (p in i.phrases) assertMatch(i.id, null, p)
    }

    @Test fun idsAreUnique() {
        assertEquals(Intents.ids().size, Intents.ids().toSet().size)
        assertTrue(Intents.ids().containsAll(listOf("home", "go", "reply", "welcome", "not_now", "cancel", "english")))
    }

    @Test fun onlyScreensAndVideoNeedParked() {
        assertEquals(setOf("settings", "spin", "cinema"), Intents.ALL.filter { it.parked }.map { it.id }.toSet())
    }

    @Test fun normaliseDropsFillersAndPunctuation() {
        assertEquals("take me home", Intents.normalise("Take me home, please!"))
        assertEquals("what's weather", Intents.normalise("Hey Captain, what’s the weather?"))
        assertEquals("take me to galle road", Intents.normalise("could you   take me to galle road"))
        assertEquals("you", Intents.normalise("you"))       // "you" alone is not filler
        assertEquals("", Intents.normalise("please the"))
    }

    @Test fun fillersAroundPhrases() {
        assertMatch("home", null, "take me home please")
        assertMatch("weather", null, "hey captain what's the weather")
        assertMatch("weather", null, "Hey Captain, what’s the weather?")
        assertMatch("time", null, "what time is it")
        assertMatch("parked", null, "where did i park")
        assertMatch("map_close", null, "close the map please")
        assertMatch("unmute", null, "unmute captain")
    }

    @Test fun goKeepsThePlaceAsSaid() {
        assertMatch("go", "galle road", "could you take me to galle road")
        assertMatch("go", "my office", "take me to my office")
        assertMatch("go", "kandy", "Navigate to Kandy.")
        assertMatch("go", "kandy", "directions to kandy")
        assertMatch("go", "home", "drive to home")
    }

    @Test fun argIsNotFillerStripped() {
        assertMatch("welcome", "kasun", "welcome my friend Kasun")
        assertMatch("welcome", "kasun", "say welcome to Kasun")
        assertMatch("welcome", "nimal perera", "welcome aboard Nimal Perera")
        assertMatch("welcome", "kasun", "welcome kasun")
        assertMatch("reply", "on my way", "reply on my way")
        assertMatch("reply", "please call me", "hey captain reply please call me")
    }

    @Test fun prefixAloneIsNoArg() {
        assertNull(m("welcome aboard"))   // never a guest called Aboard
        assertNull(m("welcome my friend"))
        assertNull(m("reply"))
        assertNull(m("take me to the"))
    }

    @Test fun keywords() {
        assertMatch("weather", null, "is the weather good today")
        assertMatch("speed", null, "how fast are we going")
        assertMatch("parked", null, "where is my car parked")
        assertMatch("parked", null, "where can i park")
        assertMatch("where_am_i", null, "where am i now")
        assertMatch("eta", null, "how long to go")
        assertMatch("eta", null, "when do we arrive")
        assertMatch("home", null, "go home now")
        assertMatch("home", null, "drive me home")
        assertMatch("map", null, "map please")
        assertMatch("map_close", null, "close the map now")
        assertMatch("cinema", null, "put on youtube")
        assertMatch("mute", null, "please mute")
        assertMatch("mute", null, "quiet")
        assertMatch("messages", null, "any new messages")
        assertMatch("trip", null, "tell me about the trip")
        assertMatch("briefing", null, "give me a briefing")
        assertNull(m("home sweet home"))       // home alone in a sentence is not a command
        assertNull(m("unmute now"))            // whole words: "mute" is not in "unmute"
        assertNull(m("timer"))
    }

    @Test fun savedPlaces() {
        assertMatch("go", "gym", "gym", setOf("gym", "home"))
        assertMatch("go", "gym", "the gym please", setOf("gym"))
        assertMatch("home", null, "home", setOf("gym", "home"))
        assertNull(m("gym"))
        assertNull(m("tell me a joke", setOf("gym")))
        assertNull(m(""))
        assertNull(m("please"))
    }

    @Test fun grammarHasEveryFormOnce() {
        val g = Intents.grammar(listOf("gym", "office", "home"))
        assertEquals(g.size, g.toSet().size)
        for (p in listOf("gym", "office", "home")) {
            assertTrue(g.containsAll(listOf(p, "navigate to $p", "take me to $p", "go to $p")))
        }
        assertTrue(g.containsAll(listOf("take me home", "what's the weather", "no thank you", "cancel", "where did i park")))
        assertTrue(g.none { it.endsWith(" ") })   // arg prefixes are not grammar phrases
        assertTrue(Intents.grammar(emptyList()).contains("go to home"))
    }

    // Review 2026-12-22: places win over keywords, filler around a place, welcome back, overlapping keywords.
    @Test fun reviewFixes() {
        val places = setOf("cinema city", "gym", "k-zone", "home")
        assertEquals("go", Intents.match("cinema city", places)!!.id)
        assertEquals("cinema city", Intents.match("cinema city", places)!!.arg)
        assertEquals("gym", Intents.match("take me to the gym please", places)!!.arg)
        assertEquals("k-zone", Intents.match("take me to k-zone", places)!!.arg)
        assertEquals("kasun", Intents.match("welcome back Kasun", places)!!.arg)
        assertEquals("eta", Intents.match("what time will we arrive", places)!!.id)
        assertEquals("eta", Intents.match("how long to drive home", places)!!.id)
        assertEquals(null, Intents.match("close youtube", places)?.id?.takeIf { it == "cinema" })
    }
}
