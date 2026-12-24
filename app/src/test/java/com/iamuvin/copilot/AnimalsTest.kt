package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.1 B3: the two animal lines, once per event, the elephant's minute, the call silence. */
class AnimalsTest {
    private fun o(id: Int, k: String, x: Double, z: Double) = LiveObj(id, k, x, z, 0.0, 0.0)
    private fun texts(c: CaptainAnimals, now: Long, o: List<LiveObj>, kmh: Double = 50.0, inCall: Boolean = false) =
        c.feed(now, o, kmh, inCall).map { it.text }

    @Test fun elephantOncePerTrackAndAtMostOnceAMinute() {
        val c = CaptainAnimals()
        val e1 = o(1, "elephant", 12.0, 79.0) // far to the side still counts: anywhere ahead
        assertEquals(listOf(CaptainAnimals.ELEPHANT), texts(c, 0, listOf(e1)))
        for (t in 1..100) assertTrue(texts(c, t * 100L, listOf(e1)).isEmpty()) // the same elephant: once
        val e2 = o(2, "elephant", 0.0, 40.0)
        assertTrue(texts(c, 30_000, listOf(e1, e2)).isEmpty()) // a new one inside the minute waits, armed
        assertEquals(listOf(CaptainAnimals.ELEPHANT), texts(c, 60_000, listOf(e1, e2)))
        assertTrue(texts(c, 60_100, listOf(e1, e2)).isEmpty())
        assertTrue(texts(c, 200_000, listOf(o(3, "elephant", 0.0, 81.0))).isEmpty()) // past 80 m
        assertTrue(texts(c, 200_100, listOf(o(4, "elephant", 0.0, -1.0))).isEmpty()) // behind the bumper
    }

    @Test fun elephantSpeaksDuringACallAndWhenSlow() {
        assertEquals(listOf(CaptainAnimals.ELEPHANT), texts(CaptainAnimals(), 0, listOf(o(1, "elephant", 0.0, 20.0)), kmh = 0.0, inCall = true))
        assertTrue(CaptainAnimals().feed(0, listOf(o(1, "elephant", 0.0, 20.0)), 0.0, true).single().safety)
    }

    @Test fun dogOrCowInOurLaneOrTheNextOncePerTrack() {
        val c = CaptainAnimals()
        val dog = o(1, "dog", -5.0, 25.0) // the next lane on the left (|x| < 5.25)
        assertEquals(listOf(CaptainAnimals.ANIMAL), texts(c, 0, listOf(dog)))
        for (t in 1..50) assertTrue(texts(c, t * 100L, listOf(dog)).isEmpty())
        assertEquals(listOf(CaptainAnimals.ANIMAL), texts(c, 6_000, listOf(dog, o(2, "cow", 1.0, 10.0)))) // a new animal, a new event
        val q = CaptainAnimals()
        assertTrue(texts(q, 0, listOf(o(1, "dog", 5.3, 10.0))).isEmpty()) // two lanes over
        assertTrue(texts(q, 0, listOf(o(2, "cow", 0.0, 30.5))).isEmpty()) // past 30 m
        assertTrue(texts(q, 0, listOf(o(3, "cow", 0.0, 10.0)), kmh = 20.0).isEmpty()) // not over 20 km/h
        assertEquals(listOf(CaptainAnimals.ANIMAL), texts(q, 100, listOf(o(3, "cow", 0.0, 10.0)), kmh = 20.1))
        assertTrue(texts(q, 0, listOf(o(4, "person", 0.0, 10.0))).isEmpty()) // not an animal rule
    }

    @Test fun animalSilentDuringACallThenSaidIfStillThere() {
        val c = CaptainAnimals()
        val cow = o(7, "cow", 0.0, 20.0)
        assertTrue(texts(c, 0, listOf(cow), inCall = true).isEmpty())
        assertTrue(texts(c, 100, listOf(cow), inCall = true).isEmpty())
        assertEquals(listOf(CaptainAnimals.ANIMAL), texts(c, 200, listOf(cow))) // the call ended, the cow is still there
        assertTrue(texts(c, 300, listOf(cow)).isEmpty())
    }

    @Test fun aHerdIsOneEventAndBothLinesCanCome() {
        val c = CaptainAnimals()
        val all = listOf(o(1, "dog", 0.0, 10.0), o(2, "dog", 1.0, 12.0), o(3, "elephant", 2.0, 50.0))
        assertEquals(listOf(CaptainAnimals.ELEPHANT, CaptainAnimals.ANIMAL), texts(c, 0, all))
        assertTrue(texts(c, 100, all).isEmpty())
    }

    @Test fun aSpentIdIsForgottenAfterTenSecondsUnseen() {
        val c = CaptainAnimals()
        val dog = o(1, "dog", 0.0, 10.0)
        assertEquals(1, texts(c, 0, listOf(dog)).size)
        assertTrue(texts(c, 5_000, emptyList()).isEmpty())
        assertTrue(texts(c, 9_000, listOf(dog)).isEmpty()) // seen again inside 10 s: still spent
        assertTrue(texts(c, 19_100, emptyList()).isEmpty())
        assertEquals(1, texts(c, 19_200, listOf(dog)).size) // unseen for over 10 s: a new event
    }
}
