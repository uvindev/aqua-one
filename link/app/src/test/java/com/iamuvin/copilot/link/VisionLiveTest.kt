package com.iamuvin.copilot.link

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** Pixel Vision Live (VISION-LIVE-PROMPT.md › 7.1, 7.2, 7.5, 7.6): geometry, the tracker, the datagram, the replay. */
class VisionLiveTest {
    // ---- 7.1 geometry: a synthetic pinhole camera, h up, pitched p down, rolled ρ ----

    private class Synth(val cam: Cam, val h: Double, val p: Double, val roll: Double) {
        /** World (x right, y up, Z ahead of the camera's foot) to the rolled frame's pixels. */
        fun project(x: Double, y: Double, z: Double): DoubleArray {
            val ry = y - h
            val depth = -ry * sin(p) + z * cos(p)
            val down = -ry * cos(p) - z * sin(p)
            val u0 = cam.fx * x / depth; val v0 = cam.fy * down / depth
            return doubleArrayOf(cam.cx + u0 * cos(roll) + v0 * sin(roll), cam.cy - u0 * sin(roll) + v0 * cos(roll))
        }

        /** The axis-aligned box of an object's rear face, [w] wide and [ht] tall, standing at (x, Z). */
        fun box(x: Double, z: Double, w: Double, ht: Double): FloatArray {
            val pts = listOf(-1, 1).flatMap { s -> listOf(0.0, ht).map { y -> project(x + s * w / 2, y, z) } }
            return floatArrayOf(pts.minOf { it[0] }.toFloat(), pts.minOf { it[1] }.toFloat(), pts.maxOf { it[0] }.toFloat(), pts.maxOf { it[1] }.toFloat())
        }
    }

    private val cam = Cam(875.0, 875.0, 640.0, 360.0)

    @Test fun distancesWithinOnePercent() {
        for ((p, roll) in listOf(0.0 to 0.0, Math.toRadians(3.0) to 0.0, Math.toRadians(3.0) to Math.toRadians(2.0), Math.toRadians(-1.0) to Math.toRadians(-3.0))) {
            val s = Synth(cam, 1.25, p, roll)
            val g = Geo(cam, p, roll, 1.25)
            for ((x, z) in listOf(0.0 to 8.0, 0.0 to 15.0, 3.5 to 20.0, -3.5 to 30.0, 0.5 to 50.0, 1.5 to 80.0)) {
                val b = s.box(x, z, 1.8, 1.5)
                val r = g.locate("car", b[0], b[1], b[2], b[3])!!
                assertEquals("Z at p=$p roll=$roll ($x, $z)", z, r[1], z * 0.01)
                assertEquals("x at p=$p roll=$roll ($x, $z)", x, r[0], max(abs(x) * 0.01, z * 0.001)) // 1%, or 0.1% of Z on the axis
            }
        }
    }

    @Test fun groundNearWidthFarAndTheBlend() {
        val g = Geo(cam, 0.0, 0.0, 1.25)
        val s = Synth(cam, 1.25, 0.0, 0.0)
        // A bus box with a car's width: near, the ground method alone decides (a = 1 below 20 m).
        val b = s.box(0.0, 12.0, 1.8, 1.5)
        assertEquals(12.0, g.locate("bus", b[0], b[1], b[2], b[3])!![1], 1e-4)
        // Far (Z_w over 40 m): width alone.
        val f = s.box(0.0, 60.0, 1.8, 1.5)
        assertEquals(875 * 2.5 / (f[2] - f[0]), g.locate("bus", f[0], f[1], f[2], f[3])!![1], 1e-4)
        // A box whose bottom is at or above the horizon: no ground angle, width only, never a negative distance.
        val r = g.locate("car", 600f, 300f, 680f, 359f)!!
        assertEquals(875 * 1.8 / 80, r[1], 1e-9)
        assertNull(g.locate("dog", 600f, 300f, 680f, 400f))
        assertNull(g.locate("car", 600f, 300f, 600f, 400f))
        assertEquals(360 - 875 * kotlin.math.tan(Math.toRadians(2.0)), Geo(cam, Math.toRadians(2.0), 0.0, 1.25).horizon(), 1e-9)
    }

    @Test fun intrinsicsDerivedScaledAndTurned() {
        // A 4:3 array, 8 × 6 mm: the 16:9 stream is its full width; 5.469 mm gives an 80° diagonal at 1280x720 (fx ≈ 875).
        val l = Lens(null, 5.469f, 8f, 6f, 4000, 3000, 0, 0, 4000, 3000, 0, 0, 90)
        val c = Intrinsics.of(l, 1280, 720, 0)!!
        assertEquals(875.0, c.fx, 0.5); assertEquals(875.0, c.fy, 0.5); assertEquals(640.0, c.cx, 1e-9); assertEquals(360.0, c.cy, 1e-9)
        val t = Intrinsics.of(l, 720, 1280, 90)!! // turned upright from a portrait display
        assertEquals(c.fx, t.fy, 1e-9); assertEquals(360.0, t.cx, 1e-9); assertEquals(640.0, t.cy, 1e-9)
        // The calibration wins, moved from the pre-correction array to the active array, then cropped and scaled.
        val k = Lens(floatArrayOf(3500f, 3400f, 2010f, 1490f, 0f), 5.469f, 8f, 6f, 4032, 3024, 16, 12, 4000, 3000, 8, 8, 90)
        val kc = Intrinsics.of(k, 1280, 720, 0)!!
        assertEquals(3500 * 0.32, kc.fx, 1e-6); assertEquals(3400 * 0.32, kc.fy, 1e-6)
        assertEquals((2010 + 8 - 16) * 0.32, kc.cx, 1e-4)
        assertEquals((1490 + 8 - 12 - (3000 - 2250) / 2.0) * 0.32, kc.cy, 1e-4)
        assertEquals(0, Intrinsics.rotDeg(90, 1)); assertEquals(90, Intrinsics.rotDeg(90, 0)); assertEquals(180, Intrinsics.rotDeg(90, 3))
        assertNull(Intrinsics.of(Lens(null, 0f, 8f, 6f, 4000, 3000, 0, 0, 4000, 3000, 0, 0, 90), 1280, 720, 0))
    }

    @Test fun mountFromGravity() {
        val p = Math.toRadians(3.0); val r = Math.toRadians(2.0)
        // Landscape, top of the phone to the left (ROTATION_90): up = (cos p cos ρ, cos p sin ρ, sin p) in device axes.
        val u = doubleArrayOf(cos(p) * cos(r), cos(p) * sin(r), sin(p)).map { it * 9.81 }.toDoubleArray()
        assertEquals(1, Mount.rotation(u))
        val (pp, rr) = Mount.pitchRoll(u, 1)
        assertEquals(p, pp, 1e-9); assertEquals(r, rr, 1e-9)
        assertEquals(Math.PI / 2, Mount.pitchRoll(doubleArrayOf(0.0, 0.0, 9.81), 0).first, 1e-9) // flat, face up: looks down
        assertEquals(0, Mount.rotation(doubleArrayOf(0.0, 9.81, 0.0)))
        assertEquals(0.0, Mount.pitchRoll(doubleArrayOf(0.0, 9.81, 0.0), 0).second, 1e-12) // upright portrait: no roll
        assertEquals(3, Mount.rotation(doubleArrayOf(-9.81, 0.5, 0.0)))
        assertEquals(2, Mount.rotation(doubleArrayOf(0.5, -9.81, 0.0)))
        // 1 s low-pass at 50 Hz: a step is about 63% there after 1 s.
        val m = Mount()
        m.feed(0, 0f, 9.81f, 0f)
        for (i in 1..50) m.feed(i * 20_000_000L, 9.81f, 0f, 0f)
        assertEquals(9.81 * (1 - kotlin.math.exp(-1.0)), m.up!![0], 0.05)
    }

    /**
     * End to end, from one physical pose: a phone in landscape (ROTATION_90) pitched and rolled by a rotation of its own
     * camera axes. Gravity and the pixels both come from that pose, so Mount's roll sign must be the one Geo undoes.
     */
    @Test fun rollFromGravityIsTheRollGeoUndoes() {
        for ((pd, rd) in listOf(3.0 to 3.0, 3.0 to -3.0, 1.0 to 5.0)) {
            val p = Math.toRadians(pd); val th = Math.toRadians(rd)
            val fwd = doubleArrayOf(0.0, -sin(p), cos(p)); val down0 = doubleArrayOf(0.0, -cos(p), -sin(p)); val right0 = doubleArrayOf(1.0, 0.0, 0.0)
            val right = DoubleArray(3) { right0[it] * cos(th) + down0[it] * sin(th) }
            val down = DoubleArray(3) { -right0[it] * sin(th) + down0[it] * cos(th) }
            fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
            // ROTATION_90: the frame's right is device −Y, its down device −X, the lens looks along device −Z.
            val up = doubleArrayOf(0.0, 1.0, 0.0)
            val g = doubleArrayOf(-dot(up, down), -dot(up, right), -dot(up, fwd)).map { it * 9.81 }.toDoubleArray()
            val (mp, mr) = Mount.pitchRoll(g, Mount.rotation(g))
            assertEquals(1, Mount.rotation(g))
            val geo = Geo(cam, mp, mr, 1.25)
            fun px(x: Double, y: Double, z: Double): DoubleArray {
                val rel = doubleArrayOf(x, y - 1.25, z)
                val d = dot(rel, fwd)
                return doubleArrayOf(cam.cx + cam.fx * dot(rel, right) / d, cam.cy + cam.fy * dot(rel, down) / d)
            }
            for ((x, z) in listOf(3.5 to 10.0, -3.5 to 12.0, 1.5 to 18.0)) {
                val pts = listOf(-0.9, 0.9).flatMap { s -> listOf(0.0, 1.5).map { y -> px(x + s, y, z) } }
                val r = geo.locate("car", pts.minOf { it[0] }.toFloat(), pts.minOf { it[1] }.toFloat(), pts.maxOf { it[0] }.toFloat(), pts.maxOf { it[1] }.toFloat())!!
                assertEquals("Z pitch $pd roll $rd ($x, $z)", z, r[1], z * 0.01)
                assertEquals("x pitch $pd roll $rd ($x, $z)", x, r[0], abs(x) * 0.01 + z * 0.001)
            }
        }
    }

    // ---- 7.2 tracking ----

    private fun det(x: Double, z: Double, label: String = "car"): LiveTracker.Det {
        val s = Synth(cam, 1.25, 0.0, 0.0)
        val b = s.box(x, z, 1.8, 1.5)
        return LiveTracker.Det(label, b[0], b[1], b[2], b[3], x, z)
    }

    @Test fun kalmanConvergesOnConstantVelocity() {
        val tr = LiveTracker()
        val rnd = Random(7014)
        var out: List<LiveTracker.T> = emptyList()
        for (i in 0..90) { // 3 s at 30 Hz, closing at 5 m/s from 30 m, noisy as σ
            val t = i / 30.0
            val z = 30 - 5 * t
            out = tr.feed((t * 1e9).toLong(), listOf(det(1.0 + rnd.nextGaussian() * 0.1, z + rnd.nextGaussian() * LiveTracker.sigma(z))))
        }
        val o = out.single()
        assertEquals(1, o.id)
        assertEquals(-5.0, o.vz, 0.5)
        assertEquals(15.0, o.z, 0.5)
        assertEquals(0.0, o.vx, 0.3)
        assertEquals(1.0, o.x, 0.2)
    }

    @Test fun coastsThenDropsAfterSixTenths() {
        val tr = LiveTracker()
        val ns = 1_000_000_000L / 30
        for (i in 0..29) tr.feed(i * ns, listOf(det(0.0, 30 - 5 * i / 30.0))) // a second: confirmed, closing at 5 m/s
        val last = 29 * ns
        var t = last
        var seen = 0
        while (t + ns <= last + 600_000_000L) { t += ns; val o = tr.feed(t, emptyList()); assertEquals(1, o.size); seen++ }
        val coast = tr.feed(last + 600_000_000L, emptyList()).single() // exactly 0.6 s: still shown, on its prediction
        assertEquals(30 - 5 * (29 / 30.0 + 0.6), coast.z, 0.3)
        assertTrue(seen >= 17)
        assertTrue(tr.feed(last + 600_000_001L, emptyList()).isEmpty()) // past 0.6 s: gone
        assertEquals(2, tr.feed(last + 700_000_000L, listOf(det(0.0, 25.0))).let { tr.feed(last + 733_000_000L, listOf(det(0.0, 25.0))); tr.feed(last + 766_000_000L, listOf(det(0.0, 25.0))).single().id })
    }

    @Test fun threeOfFiveToShowThenLatched() {
        val tr = LiveTracker()
        val ns = 33_000_000L
        assertTrue(tr.feed(0, listOf(det(0.0, 50.0))).isEmpty())
        assertTrue(tr.feed(ns, emptyList()).isEmpty())
        assertTrue(tr.feed(2 * ns, listOf(det(0.0, 50.0))).isEmpty())
        assertTrue(tr.feed(3 * ns, emptyList()).isEmpty())
        assertEquals(1, tr.feed(4 * ns, listOf(det(0.0, 50.0))).size) // H M H M H: shown
        for (i in 5..20) assertEquals("pass $i", 1, tr.feed(i * ns, if (i % 2 == 0) listOf(det(0.0, 50.0)) else emptyList()).size) // no flicker
    }

    @Test fun matchingIouThenRoadAndClassMode() {
        val tr = LiveTracker()
        val ns = 33_000_000L
        for (i in 0..2) tr.feed(i * ns, listOf(det(0.0, 20.0), det(3.5, 20.0)))
        val two = tr.feed(3 * ns, listOf(det(3.5, 20.0, "truck"), det(0.0, 20.0)))
        assertEquals(listOf(1, 2), two.map { it.id }.sorted())
        assertEquals("car", two.first { it.id == 2 }.k) // one truck label in four: still a car
        // No box overlap, 1.5 m away in road space: the same track (2 m + 0.1·Z).
        val far = tr.feed(4 * ns, listOf(LiveTracker.Det("car", 0f, 0f, 10f, 10f, 0.0, 21.5)))
        assertTrue(far.any { it.id == 1 })
        for (i in 5..14) tr.feed(i * ns, listOf(det(0.0, 20.0, "truck")))
        assertEquals("truck", tr.feed(15 * ns, listOf(det(0.0, 20.0, "truck"))).first { it.id == 1 }.k)
    }

    // ---- 7.5 the wire: LINK.md › Pixel Vision Live vectors, seq and iv ----

    private val secret = ByteArray(32) { 0xa5.toByte() }
    private val nCar = "00".repeat(16)
    private val nPixel = "11".repeat(16)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private val kObjs get() = Wire.sessionKey(secret, nCar, nPixel, Wire.OBJS)

    /** The car's open, written here from LINK.md (not from the Pixel's code): null when it fails. */
    private fun open(key: ByteArray, d: ByteArray): String? = try {
        val seq = d.copyOf(8)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(4) + seq))
        c.updateAAD(seq)
        String(c.doFinal(d, 8, d.size - 8))
    } catch (e: java.security.GeneralSecurityException) { null }

    @Test fun linkMdVectors() {
        assertEquals("ec4232fca05131221a99446262db6873ab8b6e627a23fb82c68ddd8890a1668e", hex(kObjs))
        val plain = Live.plain(1, 123456789000L, "[" + Live.row(7, "car", -0.25, 18.4, 0.0, -2.5) + "]")
        assertEquals("{\"s\":1,\"t\":123456789000,\"o\":[[7,\"car\",-0.25,18.4,0,-2.5]]}", plain)
        val d = Wire.sealObjs(kObjs, 1, plain)
        assertEquals(82, d.size)
        assertEquals("0000000000000001df101b28af498c88a448dd4f013b8043c40dc9762873fc0532ee8fd8517deca265f189cfde209c9e54858585c0ed819a08bc11e4fbc847c7991019b99d6e1d39aa90b3bed441a5432b39", hex(d))
        assertEquals(plain, open(kObjs, d))
    }

    @Test fun seqIsTheIvAndTheAad() {
        val a = Wire.sealObjs(kObjs, 1, "{}")
        val b = Wire.sealObjs(kObjs, 2, "{}")
        assertArrayEquals(ByteBuffer.allocate(8).putLong(2).array(), b.copyOf(8))
        assertFalse(hex(a.copyOfRange(8, a.size)) == hex(b.copyOfRange(8, b.size))) // a new seq, a new iv
        val moved = b.copyOf().also { it[7] = 1 } // seq 2's body under header seq 1: the aad and iv no longer match
        assertNull(open(kObjs, moved))
        assertNull(open(kObjs, b.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() })) // tampered
        assertNull(open(Wire.sessionKey(secret, nCar, "22".repeat(16), Wire.OBJS), b)) // another session's key
        assertFalse(hex(kObjs) == hex(Wire.sessionKey(secret, nCar, nPixel))) // never the 7014 key
        assertFalse(hex(kObjs) == hex(Wire.sessionKey(secret, nCar, nPixel, Wire.VIDEO)))
    }

    @Test fun numbersTwoDecimalsShortest() {
        assertEquals(listOf("0", "0", "18.4", "-0.25", "3", "-2.5", "0.01", "-0.01", "123.46"),
            listOf(0.0, -0.001, 18.40, -0.25, 3.0, -2.5, 0.006, -0.006, 123.456).map(Live::num))
    }

    @Test fun objsCarFrameNearestFirstCapped() {
        val tr = LiveTracker()
        val ns = 33_000_000L
        val dets = (0 until 20).map { det(if (it % 2 == 0) -3.5 else 3.5, 10.0 + it * 5) }
        var out: List<LiveTracker.T> = emptyList()
        for (i in 0..2) out = tr.feed(i * ns, dets)
        assertEquals(20, out.size)
        val o = Live.objs(out, 1.8, 0.1)
        assertEquals(Live.MAX, o.split("],[").size)
        assertTrue(o.startsWith("[[1,\"car\",-3.4,8.2,")) // x + 0.1 offset, Z − 1.8 bumper
        val line = Live.plain(Long.MAX_VALUE, Long.MAX_VALUE, o)
        assertTrue(line.toByteArray().size < 1024)
        assertTrue(Wire.shallow("{\"t\":\"objv\",\"p\":$line}"))
        assertEquals("[]", Live.objs(emptyList(), 1.8, 0.0))
        assertEquals(setOf("car", "bus", "truck", "motorcycle", "bicycle", "person"), Live.LABELS.toSet())
        assertEquals(listOf("car", "bus", "truck", "moto", "bike", "person"), Live.LABELS.map { Live.k(it) })
        assertEquals(2.4, Live.widthM("truck")!!, 1e-9)
    }

    // ---- clocks and rates ----

    @Test fun sensorClockPick() {
        val boot = 50_000_000_000L; val mono = 40_000_000_000L
        assertEquals(SensorClock.BOOT, SensorClock.pick(boot - 30_000_000, boot, mono))
        assertEquals(SensorClock.MONO, SensorClock.pick(mono - 30_000_000, boot, mono))
        assertEquals(SensorClock.NONE, SensorClock.pick(mono - 400_000_000, boot, mono))
        assertEquals(SensorClock.NONE, SensorClock.pick(boot + 1, boot, mono)) // ahead of now: neither
        assertEquals(boot - 30_000_000, SensorClock.boot(SensorClock.MONO, mono - 30_000_000, boot, mono))
        assertEquals(boot, SensorClock.boot(SensorClock.NONE, 7, boot, mono))
    }

    @Test fun rateLadder() {
        val r = LiveRate()
        repeat(30) { assertFalse(r.feed(20)) }
        assertEquals(33L, Thermal.liveGapMs(Thermal.NONE, r.slow))
        var changed = false
        repeat(30) { changed = changed || r.feed(45) }
        assertTrue(changed); assertTrue(r.slow)
        assertEquals(50L, Thermal.liveGapMs(Thermal.LIGHT, r.slow))
        assertEquals(100L, Thermal.liveGapMs(Thermal.MODERATE, r.slow)) // heat on top
        repeat(30) { r.feed(27) }
        assertTrue(r.slow) // between 25 and 30: stays
        repeat(30) { r.feed(20) }
        assertFalse(r.slow)
        assertEquals(66L, Thermal.liveGapMs(Thermal.MODERATE, false))
        assertEquals(10, LiveRate.pct((1..20).toList(), 50))
        assertEquals(19, LiveRate.pct((1..20).toList(), 95))
        assertEquals(0, LiveRate.pct(emptyList(), 95))
    }

    // ---- 7.6 replay: a recorded detection log through the geometry and tracker, smooth ----

    /** What was sent at one pass (the tracker's own objects move on). */
    private class Snap(val id: Int, val k: String, val x: Double, val z: Double, val vx: Double, val vz: Double)

    private fun replay(lines: List<String>): List<Pair<Long, List<Snap>>> {
        val tr = LiveTracker()
        return lines.mapNotNull(VLog::parse).map { p ->
            p.tNs to tr.feed(p.tNs, VLog.dets(p.geo, p.boxes)).map { Snap(it.id, it.k, it.x, it.z, it.vx, it.vz) }
        }
    }

    /**
     * Every log, pass to pass: a shown object steps at most 0.5 m from where its last velocity put it within 40 m (the
     * ground method's range), and at most half its measurement σ beyond (width only: a pixel there is metres).
     */
    private fun assertSmooth(name: String, out: List<Pair<Long, List<Snap>>>) {
        for (i in 1 until out.size) {
            val dt = (out[i].first - out[i - 1].first) / 1e9
            for (o in out[i].second) {
                val prev = out[i - 1].second.firstOrNull { it.id == o.id } ?: continue
                val dz = o.z - (prev.z + prev.vz * dt); val dx = o.x - (prev.x + prev.vx * dt)
                val lim = if (prev.z <= 40) 0.5 else LiveTracker.sigma(prev.z) / 2
                assertTrue("$name pass $i id ${o.id} at ${"%.1f".format(prev.z)} m: step ${"%.2f".format(dz)} m", abs(dz) <= lim && abs(dx) <= 0.5)
            }
        }
    }

    private fun logs(): Map<String, List<String>> {
        val dir = java.io.File(javaClass.classLoader!!.getResource("vlog_synthetic.txt")!!.toURI()).parentFile!!
        return dir.listFiles { f -> f.name.startsWith("vlog_") && f.name.endsWith(".txt") }!!.associate { it.name to it.readLines() }
    }

    @Test fun replayedLogsAreSmooth() {
        val all = logs()
        assertTrue(all.containsKey("vlog_synthetic.txt"))
        for ((name, lines) in all) {
            assertTrue("$name parses", lines.filter { it.isNotBlank() }.all { VLog.parse(it) != null })
            assertSmooth(name, replay(lines))
        }
    }

    @Test fun syntheticReplayFollowsTheTruth() {
        val out = replay(logs()["vlog_synthetic.txt"]!!)
        assertEquals(150, out.size)
        // The lead: 45 m → 20 m at 5 m/s in our lane (x 0.3); only the crop sees it at first. One id, never lost once shown.
        val leadIds = out.flatMap { (_, o) -> o.filter { abs(it.x) < 1.6 } }.map { it.id }.toSet()
        assertEquals(1, leadIds.size)
        val lead = leadIds.single()
        val from = out.indexOfFirst { (_, o) -> o.any { it.id == lead } }
        assertTrue(from in 2..12)
        for (i in from until out.size) assertTrue("pass $i", out[i].second.any { it.id == lead })
        val (t, o) = out.last()
        val l = o.first { it.id == lead }
        val truth = 45 - 5 * ((t - 10_000_000_000L) / 1e9)
        assertEquals(truth, l.z, truth * 0.03)
        assertEquals(-5.0, l.vz, 1.0)
        assertEquals("car", l.k)
        // The truck alongside at 28 m and the far car at 60 → 55 m: three tracks, no more.
        assertEquals(3, o.size)
        assertEquals("truck", o.first { it.x > 2 }.k)
        assertEquals(28.0, o.first { it.x > 2 }.z, 28 * 0.03)
    }

    @Test fun logLineRoundTrips() {
        val g = Geo(cam, 0.03491, -0.01745, 1.25)
        val line = VLog.line(123, 1, g, listOf(Box("car", 1f, 2f, 3.25f, 4f), Box("person", 5f, 6f, 7f, 8f)))
        val p = VLog.parse(line)!!
        assertEquals(123L, p.tNs); assertEquals(1, p.kind); assertEquals(0.03491, p.geo.pitch, 1e-9); assertEquals(-0.01745, p.geo.roll, 1e-9)
        assertEquals(listOf("car", "person"), p.boxes.map { it.label })
        assertEquals(3.3f, p.boxes[0].r, 1e-6f) // one decimal
        assertTrue(VLog.parse(VLog.line(5, 0, g, emptyList()))!!.boxes.isEmpty())
        assertNull(VLog.parse("garbage"))
    }
}
