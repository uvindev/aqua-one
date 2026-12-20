package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The numbers the driver reads: speed colour, road limits, road matching, NMEA speed. */
class LogicTest {
    private fun level(cur: Int, kmh: Int) = MainActivity.speedLevel(cur, kmh, 70)

    @Test fun colourThresholds() {
        assertEquals(0, level(0, 70))   // at the limit: champagne
        assertEquals(1, level(0, 71))   // limit+1: amber
        assertEquals(1, level(0, 79))   // limit+9: amber
        assertEquals(2, level(0, 80))   // limit+10: red
        assertEquals(2, level(1, 95))   // rising is immediate
    }

    @Test fun colourHysteresis() {
        assertEquals(2, level(2, 77))   // red holds until 3 under 80
        assertEquals(1, level(2, 76))
        assertEquals(1, level(1, 68))   // amber holds until 3 under 71
        assertEquals(0, level(1, 67))
        assertEquals(0, level(2, 50))   // a big drop goes straight to champagne
    }

    @Test fun maxspeed() {
        assertEquals(50, Roads.parseMaxspeed("50"))
        assertEquals(48, Roads.parseMaxspeed("30 mph"))
        assertEquals(60, Roads.parseMaxspeed("60;80"))
        assertNull(Roads.parseMaxspeed("LK:urban"))
        assertNull(Roads.parseMaxspeed(""))
    }

    @Test fun distanceToRoad() {
        // A road running east along latitude 6.9 (Colombo); the car 10 m north of it.
        val road = listOf(6.9 to 79.85, 6.9 to 79.86)
        val d = Roads.distanceToLine(6.9 + 10 / 110_540.0, 79.855, road)
        assertTrue("10 m expected, got $d", d in 9.5..10.5)
        assertTrue(Roads.distanceToLine(6.9, 79.87, road) > 1000) // past the end: distance to the end point
    }

    @Test fun nmeaSpeed() {
        assertEquals(37.04f, MainActivity.rmcKmh("\$GNRMC,123519,A,0654.000,N,07951.000,E,20.0,084.4,011226,,,A*6A")!!, 0.01f)
        assertNull(MainActivity.rmcKmh("\$GNRMC,123519,V,,,,,,,011226,,,N*00")) // no fix
        assertNull(MainActivity.rmcKmh("\$GPGGA,123519,0654.000,N,07951.000,E,1,08,0.9,545.4,M,46.9,M,,*47"))
    }

    @Test fun placeNames() {
        assertEquals("home 2", MainActivity.placeName("Home 2"))          // the digit stays: "Home 2" never becomes Home
        assertEquals("ගෙදර", MainActivity.placeName("ගෙදර"))              // Sinhala vowel signs stay
        assertEquals("gym", MainActivity.placeName("  Gym!! "))
        assertEquals("km²", MainActivity.placeName("km²"))                 // other numbers stay, like the Mini App's \p{N}
    }

    @Test fun cleanText() {
        assertEquals("ab", MainActivity.clean("a\u2028b"))                  // line separator: no fake lines in a Confirm
        assertEquals("ab", MainActivity.clean("a\u202Eb"))                  // bidi override
        assertEquals("ab", MainActivity.clean("a" + String(Character.toChars(0xE0041)) + "b")) // tag character (surrogate pair)
        assertEquals("go to office", MainActivity.clean("go to office"))
        val emoji = String(Character.toChars(0x1F697)).repeat(201)          // never cut inside a surrogate pair
        assertEquals(200, MainActivity.clean(emoji).let { it.codePointCount(0, it.length) })
    }

    @Test fun obdSpeed() {
        assertEquals(60, CarSpeed.obdSpeed("41 0D 3C\r"))
        assertEquals(60, CarSpeed.obdSpeed("410D3C"))
        assertEquals(0, CarSpeed.obdSpeed("SEARCHING...\r41 0D 00"))
        assertNull(CarSpeed.obdSpeed("NO DATA"))
        assertNull(CarSpeed.obdSpeed("41 0C 1A F8")) // RPM, not speed
    }

    // The iPhone's speed from Telegram live location points (whole-second stamps).
    @Test fun phoneSpeed() {
        val la = 6.9271
        val deg = 1 / 111_195.0 // ~1 m of latitude
        // 50 km/h = 13.89 m/s, a point every 2 s for 12 s: span 8+ s back from the newest
        val pts = (0..6).map { i -> Triple(1000L + 2 * i, la + 13.89 * 2 * i * deg, 79.86) }
        assertEquals(50f, MainActivity.phoneSpeed(pts)!! * 3.6f, 1f)
        // one point: unknown, never a made-up 0
        assertNull(MainActivity.phoneSpeed(pts.take(1)))
        // two points 1 s apart: too coarse
        assertNull(MainActivity.phoneSpeed(listOf(Triple(1L, la, 79.86), Triple(2L, la + 10 * deg, 79.86))))
        // standing still: 0
        assertEquals(0f, MainActivity.phoneSpeed(listOf(Triple(1L, la, 79.86), Triple(11L, la, 79.86)))!!, 0.01f)
        // haversine: 1 km of latitude
        assertEquals(1000.0, MainActivity.metres(la, 79.86, la + 1000 * deg, 79.86), 2.0)
    }

    // Live Mini App: AES-256-GCM with the channel id bound in; anything tampered or keyed wrong never opens.
    @Test fun liveSeal() {
        val key = ByteArray(32) { it.toByte() }
        val msg = """{"v":1,"t":1764650000,"k":48}""".toByteArray()
        val sealed = Live.seal(key, "chanA", msg)
        assertEquals(String(msg), String(Live.open(key, "chanA", sealed)))
        assertTrue(Live.seal(key, "chanA", msg) != sealed) // a fresh IV every time
        fun fails(f: () -> Unit) = try { f(); false } catch (e: Exception) { true }
        assertTrue(fails { Live.open(key, "chanB", sealed) }) // another channel
        assertTrue(fails { Live.open(ByteArray(32), "chanA", sealed) }) // another key
        val bad = java.util.Base64.getUrlDecoder().decode(sealed).also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertTrue(fails { Live.open(key, "chanA", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bad)) })
    }

    // Boarding pass codes: first letter, then the next two consonants (vowels only to fill).
    @Test fun airportCodes() {
        assertEquals("DHW", MainActivity.code("Dehiwala"))
        assertEquals("CLM", MainActivity.code("Colombo 03"))
        assertEquals("HMO", MainActivity.code("Home"))
        assertEquals("OFC", MainActivity.code("office"))
        assertEquals("—", MainActivity.code("123"))
        assertEquals("AI", MainActivity.code("Ai"))
    }

    // Aqua One Link v3: the test vectors in docs/LINK.md (the Pixel's tests check the same ones).
    @Test fun linkVectors() {
        val secret = ByteArray(32) { 0xa5.toByte() }; val nCar = ByteArray(16); val nPixel = ByteArray(16) { 0x11 }
        assertEquals("FC8B64", PixelLink.fingerprint(secret))
        assertEquals(null, PixelLink.parse("[".repeat(4000))) // refused before org.json can recurse
        assertEquals(null, PixelLink.parse("{\"a\":".repeat(33) + "1" + "}".repeat(33)))
        assertEquals("aquaone-link://pair?k=paWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaWlpaU",
            PixelLink.deepLink(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(secret)))
        assertEquals("6af054763ffb47d079392191bfe4587cd4697ef1e83ae4cab3de8de075cb9d72", PixelLink.proof(secret, "pixel", nCar, nPixel))
        assertEquals("a88df52bf0a48410ae66fb2ee1a40af176c549076dd4841305a8a32cfc810eaa", PixelLink.proof(secret, "player", nCar, nPixel))
        val k = PixelLink.sessionKey(secret, nCar, nPixel)
        assertEquals("0de620b96fc2330224486297726bd57370f750c59babe5383b1402191dc25af7", PixelLink.hex(k))
        val iv = ByteArray(12) { 0x22 }
        assertEquals("IiIiIiIiIiIiIiIiIQ9ZtiuHYyv5CxnmiDKr4I29sosdzHre5TD7xA==", PixelLink.seal(k, PixelLink.FROM_PIXEL, 1, "{\"t\":\"ping\"}", iv))
        assertEquals("IiIiIiIiIiIiIiIiIQ9ZtiuHYyv5Cxnmh6s2sOcBX2dDTOA1Oz+qOQ==", PixelLink.seal(k, PixelLink.TO_PIXEL, 1, "{\"t\":\"ping\"}", iv))
        val line = PixelLink.seal(k, PixelLink.FROM_PIXEL, 7, "{\"t\":\"bat\"}")
        assertEquals("{\"t\":\"bat\"}", PixelLink.open(k, PixelLink.FROM_PIXEL, 7, line))
        fun fails(f: () -> Unit) = try { f(); false } catch (e: Exception) { true }
        assertTrue(fails { PixelLink.open(k, PixelLink.FROM_PIXEL, 8, line) }) // replayed or reordered: wrong counter
        assertTrue(fails { PixelLink.open(k, PixelLink.TO_PIXEL, 7, line) })   // reflected: wrong direction
        val bad = java.util.Base64.getDecoder().decode(line).also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertTrue(fails { PixelLink.open(k, PixelLink.FROM_PIXEL, 7, java.util.Base64.getEncoder().encodeToString(bad)) })
        assertTrue(fails { PixelLink.readLine(java.io.ByteArrayInputStream(ByteArray(5000) { 'a'.code.toByte() })) }) // 4 KB cap
    }

    // Vault's wrapped form with a software AES key standing in for the Keystore one: IV + ciphertext + tag, name as AAD.
    @Test fun vaultWrap() {
        val k = javax.crypto.spec.SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val a = Vault.seal(k, "tg_token", "123456789:secret")
        val b = Vault.seal(k, "tg_token", "123456789:secret")
        assertTrue(a != b)                                                   // a fresh IV per value
        assertEquals(12 + 16 + 16, java.util.Base64.getDecoder().decode(a).size) // 12-byte IV, 16-byte value, 16-byte tag
        assertEquals("123456789:secret", Vault.open(k, "tg_token", a))
        fun fails(f: () -> Unit) = try { f(); false } catch (e: Exception) { true }
        assertTrue(fails { Vault.open(k, "google_key", a) })                 // moved to another name
        val bad = java.util.Base64.getDecoder().decode(a).also { it[14] = (it[14].toInt() xor 1).toByte() }
        assertTrue(fails { Vault.open(k, "tg_token", java.util.Base64.getEncoder().encodeToString(bad)) })
        assertTrue(fails { Vault.open(k, "tg_token", "AAAA") })              // too short to hold IV and tag
    }
}
