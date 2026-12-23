package com.iamuvin.copilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun placeFromSavePlace() {
        assertEquals("6.9271,79.8612" to "home", MainActivity.placeFrom("6.92710,79.86120,Home")) // the Pixel's Home (R3)
        assertEquals("6.9271,79.8612" to "gym", MainActivity.placeFrom("6.92710,79.86120,Gym"))
        assertEquals("-6.9,179.9" to "a b", MainActivity.placeFrom("-6.9,179.9,A, B")) // the name may hold a comma: placeName drops it
        assertNull(MainActivity.placeFrom("91.0,79.8,Gym"))                  // no such latitude
        assertNull(MainActivity.placeFrom("6.9,181.0,Gym"))
        assertNull(MainActivity.placeFrom("6.9,79.8,"))                      // no name
        assertNull(MainActivity.placeFrom("6.9,79.8,!!"))                    // nothing left of the name
        assertNull(MainActivity.placeFrom("Gym"))
        assertEquals("a".repeat(24), MainActivity.placeFrom("6.9,79.8," + "A".repeat(30))!!.second) // 24 code points
    }

    @Test fun removeRules() {
        val saved = setOf("gym", "office")
        assertNull(MainActivity.keepWhy("gym", saved))
        assertEquals("Home can't be removed. Save a new Home to move it.", MainActivity.keepWhy("home", saved + "home"))
        assertEquals("\"pool\" isn't a saved place on the car.", MainActivity.keepWhy("pool", saved))
        assertEquals("Send the name of a saved place.", MainActivity.keepWhy("", saved))
        assertNull(MainActivity.keepWhy(MainActivity.placeName(" Gym "), saved)) // dp's q goes through placeName first
        assertTrue("dp" in Acts.PARKED)
        assertFalse(Acts.allowed("dp", "gym", true, saved)); assertTrue(Acts.allowed("dp", "gym", false, saved))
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

    // Car sync (docs/LINK.md 0.8.3): the worst-case places and snap lines stay under the 4 KB line cap once sealed,
    // and under the 32-bracket parse limit, which counts brackets inside strings too.
    @Test fun carSyncSize() {
        val k = ByteArray(32) { 3 }
        fun sealedSize(body: String) = PixelLink.seal(k, PixelLink.TO_PIXEL, 1, body).toByteArray().size + 1 // + the newline
        fun brackets(body: String) = body.count { it == '[' || it == '{' }
        fun fits(body: String) {
            assertTrue("sealed ${sealedSize(body)} bytes", sealedSize(body) < 4096)
            assertTrue("brackets", brackets(body) < 32)
        }
        fun count(line: String) = Regex("\\{\"n\"").findAll(line).count()
        // Bytes: 40 Sinhala letters (3 UTF-8 bytes each), all different names; more than 18 places, long coordinates.
        val saved = (0 until 25).map { "ශ".repeat(39) + (0x0D9A + it).toChar() to "-89.123456789012345,-179.123456789012345" }
        val places = PixelLink.placesLine("-89.123456789,-179.123456789", saved)
        assertEquals(18, count(places))                                      // Home + 17
        assertTrue(places.startsWith("{\"t\":\"places\",\"p\":[{\"n\":\"home\",\"la\":-89.12346,\"lo\":-179.12346}"))
        fits(places)
        val noHome = PixelLink.placesLine(null, saved).also { assertEquals(18, count(it)); fits(it) } // 18 Sinhala names
        // Why 18: a 19th such place goes over 4 KB sealed.
        val more = noHome.dropLast(2) + ",{\"n\":\"${"ශ".repeat(40)}\",\"la\":-89.12346,\"lo\":-179.12346}]}"
        assertTrue("19 places: ${sealedSize(more)} bytes", sealedSize(more) >= 4096)
        // Brackets: 25 names of 50 characters, all brackets: cut to 40, every bracket becomes ( or ), so the body
        // holds only its own { and [ (one per place, plus two).
        val bracketed = (0 until 25).map { "[{]}".repeat(12) + "[" + (0x0D9A + it).toChar() to "6.9,79.8" }
        PixelLink.placesLine("6.9,79.8", bracketed).also {
            assertEquals(18, count(it)); fits(it); assertEquals(18 + 2, brackets(it))
            assertTrue(it.contains("\"n\":\"${"(())".repeat(10)}\""))        // 40 code points, the tail cut
        }
        assertEquals("{\"t\":\"places\",\"p\":[{\"n\":\"a(b)(c)\",\"la\":1.0,\"lo\":2.0}]}", PixelLink.placesLine(null, listOf("a[b]{c}" to "1,2")))
        val n16 = "ශ".repeat(16); val n24 = "ශ".repeat(24); val s80 = "ශ".repeat(80)
        val snap = "{\"t\":\"snap\",\"snap\":{\"v\":1,\"t\":1766200000,\"c\":\"$n24\",\"n\":\"$n24\",\"p\":\"$n24\",\"s\":\"driving\"," +
            "\"k\":150,\"h\":359.9,\"la\":-89.12345,\"lo\":-179.12345,\"w\":\"$s80\",\"tk\":12345.6,\"td\":86400,\"g\":true," +
            "\"ss\":\"headunit\",\"gs\":\"${s80.take(60)}\",\"tf\":999,\"d\":\"$s80\",\"nav\":\"$s80\"," +
            "\"tr\":[123456,1440,180,180,1440,999,999,1766200000],\"pt\":1766200000,\"fu\":[9999,9999]," +
            "\"rm\":\"${s80.take(40)}\",\"rk\":\"$n24\"," +
            "\"pl\":[" + (1..8).joinToString(",") { "\"$n16\"" } + "],\"sl\":150,\"vo\":false,\"ob\":\"none\",\"rd\":\"${s80.take(40)}\",\"lm\":150}}"
        fits(snap)
        assertEquals("{\"t\":\"places\",\"p\":[]}", PixelLink.placesLine(null, listOf("gym" to "x,y", "bad" to "1", "far" to "91,0"))) // skipped
        assertEquals("{\"t\":\"places\",\"p\":[{\"n\":\"a\\\"b\",\"la\":6.84,\"lo\":79.87}]}", PixelLink.placesLine(null, listOf("a\"b" to "6.84, 79.87", "home" to "1,1")))
    }

    // Free text in a snap (destination, road name, Maps turn, saved names) can be all brackets: PixelLink.send maps
    // those inside strings, so the line keeps only its own 5 and still parses on the Pixel.
    @Test fun snapBrackets() {
        val k = ByteArray(32) { 3 }
        fun br(s: String) = s.count { it == '[' || it == '{' }
        fun b(n: Int) = "[{]}".repeat(n / 4 + 1).take(n)
        val raw = "{\"t\":\"snap\",\"snap\":{\"v\":1,\"c\":\"${b(24)}\",\"n\":\"${b(24)}\",\"p\":\"${b(24)}\",\"s\":\"parked\"," +
            "\"w\":\"${b(80)}\",\"gs\":\"${b(60)}\",\"d\":\"${b(60)}\",\"nav\":\"${b(80)}\",\"tr\":[1,2,3],\"fu\":[9,9]," +
            "\"rm\":\"${b(40)}\",\"rk\":\"${b(24)}\",\"pl\":[" + (1..8).joinToString(",") { "\"${b(16)}\"" } + "]," +
            "\"esc\":\"a\\\\\",\"q\":\"x\\\"[y\\/{\",\"rd\":\"${b(40)}\",\"sl\":150}}"
        assertTrue(br(raw) > 32)
        val line = PixelLink.unbracket(raw)
        assertEquals(5, br(line))                                            // snap {, tr [, fu [, pl [, the line's {
        assertEquals(raw.length, line.length)
        assertTrue(line.contains("\"tr\":[1,2,3]") && line.contains("\"pl\":[\"(())"))
        assertTrue(line.contains("\"esc\":\"a\\\\\",\"q\":\"x\\\"(y\\/(\"")) // an escaped backslash ends the string; \" doesn't
        assertTrue(PixelLink.seal(k, PixelLink.TO_PIXEL, 1, line).toByteArray().size + 1 < 4096)
        val places = PixelLink.placesLine(null, listOf("a[b]{c}" to "1,2"))
        assertEquals(places, PixelLink.unbracket(places))                    // places is already clean
        assertEquals("{\"t\":\"acted\",\"why\":\"Sent: ((((\",\"ok\":true}", PixelLink.unbracket("{\"t\":\"acted\",\"why\":\"Sent: [[{{\",\"ok\":true}"))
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

    /** Start log (0.8.3): the HQ line names only what came up, in a fixed order; starts.log lists everything by time. */
    @Test fun startLog() {
        val marks = linkedMapOf("phone" to 12_400L, "cockpit" to 40L, "fix" to 6_100L, "link" to 4_200L, "online" to 7_949L)
        assertEquals("Start: link 4.2 s, fix 6.1 s, online 7.9 s, phone 12.4 s", MainActivity.startLine(marks))
        assertEquals("Start: link 0.6 s", MainActivity.startLine(mapOf("link" to 640L, "tts" to 0L)))
        assertEquals("Start: no link, fix, internet or phone in 90 s", MainActivity.startLine(mapOf("tts" to 0L)))
        assertEquals("wake, off 31.0 s, same flight · cockpit 0.0 s · link 4.2 s · fix 6.1 s · online 7.9 s · phone 12.4 s",
            MainActivity.startEntry("wake, off 31.0 s, same flight", marks))
    }
}
