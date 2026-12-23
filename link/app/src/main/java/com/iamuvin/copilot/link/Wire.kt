package com.iamuvin.copilot.link

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** docs/LINK.md on the wire (v3: handshake, sealed session, pairing link). Pure JVM, no org.json (a stub in unit tests), so all of it is tested. */
object Wire {
    const val MAX_LINE = 4096

    /** One line without its newline, or null at end of stream. Past 4 KB it throws: the caller drops the player. */
    fun readLine(inp: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = inp.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            if (b == '\n'.code) return buf.toString(Charsets.UTF_8.name()).removeSuffix("\r")
            if (buf.size() == MAX_LINE) throw IOException("line over 4 KB")
            buf.write(b)
        }
    }

    /** One JSON object line, newline included. Values: String, Number, Boolean or null. */
    fun line(vararg kv: Pair<String, Any?>): String =
        kv.joinToString(",", "{", "}\n") { (k, v) -> quote(k) + ":" + value(v) }

    private fun value(v: Any?): String = when (v) {
        null -> "null"
        // Both sides refuse a line with more than 32 [ or {, strings included: free text (a Gemini answer) maps them to ( ).
        is String -> quote(v.replace('[', '(').replace('{', '(').replace(']', ')').replace('}', ')'))
        is Boolean -> v.toString()
        is Double -> if (v.isFinite()) v.toString() else "null"
        is Float -> if (v.isFinite()) v.toString() else "null"
        is Number -> v.toString()
        else -> quote(v.toString())
    }

    fun quote(s: String): String {
        val b = StringBuilder(s.length + 2).append('"')
        for (c in s) when {
            c == '"' -> b.append("\\\"")
            c == '\\' -> b.append("\\\\")
            c == '\n' -> b.append("\\n")
            c == '\r' -> b.append("\\r")
            c == '\t' -> b.append("\\t")
            c < ' ' || c == ' ' || c == ' ' -> b.append(String.format("\\u%04x", c.code))
            else -> b.append(c)
        }
        return b.append('"').toString()
    }

    /** A handshake proof: HMAC-SHA256(key = the raw 32-byte secret, "role:nCar:nPixel") as lowercase hex. */
    fun mac(secret: ByteArray, role: String, nCar: String, nPixel: String) =
        hex(hmac(secret, "$role:$nCar:$nPixel".toByteArray()))

    /** Session key labels: 7014's line link and 7016's live camera view, so the two sockets never share a key. */
    const val LINK = "aqua-link-v3"
    const val VIDEO = "aqua-video-v1"
    /** Pixel Vision Live's datagrams on UDP 7017 (LINK.md › Pixel Vision Live): K_objs, from the 7014 session's nonces. */
    const val OBJS = "aqua-objs-v1"

    /** The session key, one for both ways: HMAC-SHA256(secret, [label] ‖ nCar's 16 bytes ‖ nPixel's 16 bytes). */
    fun sessionKey(secret: ByteArray, nCar: String, nPixel: String, label: String = LINK) =
        hmac(secret, label.toByteArray() + unhex(nCar) + unhex(nPixel))

    private fun hmac(key: ByteArray, msg: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(msg)
    }

    /** Constant-time, so the reply time doesn't leak how much of a proof matched. */
    fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    /** The car code under the QR: SHA-256 of the raw 32-byte secret, first 6 hex characters, uppercase. */
    fun fingerprint(secret: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(secret)).take(6).uppercase()

    /** At most 32 '[' or '{' in a line (even inside strings): org.json recurses, so deeper input could overflow the stack. */
    fun shallow(line: String) = line.count { it == '[' || it == '{' } <= 32

    /** 16 random bytes as 32 hex characters. */
    fun nonce() = hex(random(16))

    fun nonceOk(n: String) = Regex("^[0-9a-f]{32}$").matches(n)

    fun random(n: Int) = ByteArray(n).also(SecureRandom()::nextBytes)

    /** AAD direction bytes. */
    const val TO_CAR: Byte = 1
    const val FROM_CAR: Byte = 2

    /**
     * One sealed line, without its newline: base64(iv ‖ AES-256-GCM(json)), AAD = direction ‖ 8-byte big-endian
     * counter. The counter isn't on the wire: a dropped, replayed or reordered line fails the receiver's tag.
     */
    fun seal(key: ByteArray, dir: Byte, ctr: Long, json: String, iv: ByteArray = random(12)): String =
        Base64.getEncoder().encodeToString(iv + gcm(Cipher.ENCRYPT_MODE, key, iv, dir, ctr).doFinal(json.toByteArray()))

    /** The JSON in a sealed line, or null on bad base64, a short line or a failed tag: the caller closes. */
    fun open(key: ByteArray, dir: Byte, ctr: Long, line: String): String? = try {
        val b = Base64.getDecoder().decode(line)
        if (b.size < 12 + 16) null
        else String(gcm(Cipher.DECRYPT_MODE, key, b.copyOf(12), dir, ctr).doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    } catch (e: IllegalArgumentException) { null } catch (e: GeneralSecurityException) { null }

    /**
     * One Vision Live datagram: seq (8 bytes, big-endian) ‖ AES-256-GCM(K_objs, iv = 4 zero bytes ‖ seq, aad = the 8 seq
     * bytes, plaintext). The iv is the sequence number, so a seq must never repeat under one key (one per pass, from 1).
     */
    fun sealObjs(key: ByteArray, seq: Long, plain: String): ByteArray {
        val s = ByteBuffer.allocate(8).putLong(seq).array()
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(4) + s))
            updateAAD(s)
        }
        return s + c.doFinal(plain.toByteArray())
    }

    /** Live view (7016) frame types: codec config (SPS/PPS), an H.264 access unit, a keyframe request (car → Pixel). */
    const val CONFIG = 1
    const val UNIT = 2
    const val KEY_REQUEST = 3
    /** A frame's length field (iv ‖ ciphertext ‖ tag) above this closes the socket. */
    const val MAX_FRAME = 512 * 1024
    private const val MIN_FRAME = 12 + 9 + 16 // iv, type + pts, tag

    class Frame(val type: Int, val ptsUs: Long, val payload: ByteArray)

    /**
     * One live-view frame: 4-byte big-endian length ‖ iv ‖ AES-256-GCM(type ‖ 8-byte big-endian pts µs ‖ payload), AAD as
     * a sealed line's (direction ‖ counter). Null when it would be over [MAX_FRAME]: the car would close on it.
     */
    fun sealFrame(key: ByteArray, dir: Byte, ctr: Long, type: Int, ptsUs: Long, payload: ByteArray, iv: ByteArray = random(12)): ByteArray? {
        val n = 12 + 9 + payload.size + 16
        if (n > MAX_FRAME) return null
        val plain = ByteBuffer.allocate(9 + payload.size).put(type.toByte()).putLong(ptsUs).put(payload).array()
        return ByteBuffer.allocate(4 + n).putInt(n).put(iv).put(gcm(Cipher.ENCRYPT_MODE, key, iv, dir, ctr).doFinal(plain)).array()
    }

    /**
     * The next frame, or null on a failed tag. Throws (the caller closes) at the end of the stream, on a length over
     * [MAX_FRAME] (before reading or allocating its body) or too short to hold a frame.
     */
    fun readFrame(inp: InputStream, key: ByteArray, dir: Byte, ctr: Long): Frame? {
        val n = ByteBuffer.wrap(readFully(inp, 4)).int
        if (n > MAX_FRAME || n < MIN_FRAME) throw IOException("frame length $n")
        val b = readFully(inp, n)
        val plain = try { gcm(Cipher.DECRYPT_MODE, key, b.copyOf(12), dir, ctr).doFinal(b, 12, n - 12) }
            catch (e: GeneralSecurityException) { return null }
        val bb = ByteBuffer.wrap(plain)
        return Frame(bb.get().toInt() and 0xff, bb.long, plain.copyOfRange(9, plain.size))
    }

    private fun readFully(inp: InputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var at = 0
        while (at < n) { val r = inp.read(b, at, n - at); if (r < 0) throw java.io.EOFException(); at += r }
        return b
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, dir: Byte, ctr: Long) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            updateAAD(ByteBuffer.allocate(9).put(dir).putLong(ctr).array())
        }

    /** The secret in aquaone-link://pair?k=<base64url, no padding>, or null unless it's exactly 32 bytes. */
    fun pairSecret(link: String): ByteArray? {
        val u = try { URI(link) } catch (e: URISyntaxException) { return null }
        if (u.scheme != "aquaone-link" || u.host != "pair") return null
        val k = u.rawQuery?.split('&')?.singleOrNull { it.startsWith("k=") }?.removePrefix("k=") ?: return null
        // 43 characters is exactly 32 bytes unpadded; the regex also refuses padding, which the decoder would accept.
        return if (Regex("^[A-Za-z0-9_-]{43}$").matches(k)) Base64.getUrlDecoder().decode(k) else null
    }

    private fun unhex(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/** 3 failed handshakes lock every connection out for 60 s; a good one or the end of a lockout starts the count again. */
class Lockout(private val max: Int = 3, private val ms: Long = 60_000) {
    private var bad = 0
    private var until = 0L

    @Synchronized fun locked(now: Long): Boolean {
        if (until == 0L) return false
        if (now < until) return true
        until = 0L; bad = 0
        return false
    }

    @Synchronized fun bad(now: Long) {
        if (++bad >= max) until = now + ms
    }

    @Synchronized fun good() { bad = 0 }
}
