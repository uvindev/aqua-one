package com.iamuvin.copilot.link

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.location.Address
import android.location.Geocoder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import java.io.IOException
import java.net.CookieHandler
import java.net.HttpURLConnection
import java.net.URL

/**
 * Share to car (C4): text shared from Google Maps or YouTube becomes act go "@lat,lng Name" or act yt. It is exported
 * (any app can send to it), so nothing reaches the car without a tap on Send in our own dialog (security review
 * 2026-12-22), with touches filtered while another window covers it. Free text is geocoded parked only, as typed text
 * is everywhere else. Translucent: the place is worked out on a thread, then the dialog. Never logs the URL.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT) // Share.parse cuts it
        if (text == null) { finish(); return }
        window.setHideOverlayWindows(true) // no other app's overlay over the Send button (as PairActivity)
        Thread({ share(text) }, "link-share").start()
    }

    private val main = Handler(Looper.getMainLooper())

    private fun done(msg: String?) { main.post { if (msg != null) Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show(); finish() } }

    /** "Send <label> to the car?": only Send sends. */
    private fun confirm(label: String, send: () -> Boolean) { main.post {
        if (isFinishing || isDestroyed) return@post
        val d = AlertDialog.Builder(this).setTitle("Send to the car?").setMessage(label)
            .setPositiveButton("Send") { _, _ -> done(sentLine(send())) }
            .setNegativeButton("Cancel") { _, _ -> done(null) }
            .setOnCancelListener { done(null) }
            .create()
        d.window?.setHideOverlayWindows(true)
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE)?.run { // no tapjacking: covered or partly covered touches are refused
                filterTouchesWhenObscured = true
                setOnTouchListener { _, e -> e.flags and android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED != 0 }
            }
        }
        d.show()
    } }

    private fun sentLine(ok: Boolean) = if (ok) "Sent to the car" else if (LinkService.connected) "Try again in a second" else "Not linked to the car"

    private fun share(text: String) {
        val c = applicationContext
        val r = Share.parse(text) ?: return done("Not a Maps or YouTube link")
        if (!LinkService.connected) return done("Not linked to the car")
        val driving = LinkService.snap?.optString("s") == "driving"
        when (r) {
            is Share.YouTube -> if (!DriveActs.enabled("yt", r.id, driving, emptySet())) done("Parked only")
                else confirm("YouTube video ${r.id}, in the car's YouTube app") { LinkService.act("yt", r.id) }
            is Share.Coords -> go(c, r.la, r.lo, r.name)
            is Share.MapsLink -> {
                val at = follow(r.url)
                if (at != null) return go(c, at.first, at.second, r.name)
                // No coordinates anywhere on the way: the shared name (its first line, no URL) through the Geocoder.
                geocode(c, r.name ?: return done("Couldn't find that place"))
            }
            // Free text: geocoded like a typed search, so parked only (LINK.md: free text is parked only).
            is Share.Place -> if (driving) done("Parked only") else geocode(c, r.text)
        }
    }

    /** [text] (no URL in it) through the Pixel's Geocoder; the car only ever gets "@lat,lng Name". */
    private fun geocode(c: Context, text: String) {
        if (!Geocoder.isPresent()) return done("Couldn't find that place")
        Geocoder(c).getFromLocationName(text, 1, object : Geocoder.GeocodeListener {
            override fun onGeocode(list: MutableList<Address>) {
                val a = list.firstOrNull() ?: return done("Couldn't find that place")
                go(c, a.latitude, a.longitude, text)
            }
            override fun onError(msg: String?) { done("Couldn't find that place") }
        })
    }

    // A pinned go: DriveActs lets it through at any speed once the driver taps Send.
    private fun go(c: Context, la: Double, lo: Double, name: String?) = confirm(where(la, lo, name)) { LinkService.go(c, Rules.goQ(la, lo, name)) }

    /**
     * What the driver confirms: the real place, never only the shared name (it is untrusted text, security review
     * 2026-12-22). Coordinates and the distance from the car, then the name as a short one-line label.
     */
    private fun where(la: Double, lo: Double, name: String?): String {
        val car = LinkService.snap?.let { s -> s.optDouble("la", Double.NaN) to s.optDouble("lo", Double.NaN) }
        val km = car?.takeIf { !it.first.isNaN() && !it.second.isNaN() }?.let { (cla, clo) ->
            FloatArray(1).also { android.location.Location.distanceBetween(cla, clo, la, lo, it) }[0] / 1000f }
        val label = name?.replace(Regex("\\s+"), " ")?.trim()?.take(40)?.takeIf { it.isNotEmpty() }
        return listOfNotNull(
            String.format(java.util.Locale.US, "%.5f, %.5f", la, lo) + (km?.let { String.format(java.util.Locale.US, " · %.1f km from the car", it) } ?: ""),
            label?.let { "Shared as: \"$it\"" },
        ).joinToString("\n")
    }

    private companion object {
        /**
         * Coordinates behind a short Maps link: each redirect hop by hand (at most Share.HOPS), only to hops Share.mayFollow
         * allows, 5 s timeouts, the Location header only, never a body. Stops at the first URL that holds coordinates.
         * No cookies: HttpURLConnection reads and stores them only through CookieHandler.getDefault(), which this app
         * never sets; if anything in the process ever does, nothing is followed. We set no Cookie header either.
         */
        fun follow(start: String): Pair<Double, Double>? {
            if (CookieHandler.getDefault() != null) return null
            var url = start
            repeat(Share.HOPS) {
                Share.coordsFromUrl(url)?.let { return it }
                if (!Share.mayFollow(url)) return null
                val con = try { URL(url).openConnection() as HttpURLConnection } catch (e: IOException) { return null }
                try {
                    con.instanceFollowRedirects = false // each hop checked by mayFollow, not followed blindly
                    con.useCaches = false
                    con.connectTimeout = 5000; con.readTimeout = 5000
                    val code = con.responseCode
                    val next = con.getHeaderField("Location")
                    if (code !in 300..399 || next == null) return null
                    url = URL(URL(url), next).toString()
                } catch (e: IOException) {
                    Log.i(LinkService.TAG, "share: link not followed (${e.javaClass.simpleName})") // never the URL
                    return null
                } finally {
                    con.disconnect()
                }
            }
            return Share.coordsFromUrl(url)
        }
    }
}
