package com.iamuvin.copilot.link

import android.app.Activity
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
 * Share to car (C4): text shared from Google Maps or YouTube becomes act go "@lat,lng Name" or act yt. Theme.NoDisplay,
 * so it finishes at once and works on a thread; the link service's process stays up meanwhile. Never logs the URL.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT) // Share.parse cuts it
        val app = applicationContext
        finish() // NoDisplay: before onResume, or Android throws
        if (text != null) Thread({ share(app, text) }, "link-share").start()
    }

    private companion object {
        val main = Handler(Looper.getMainLooper())

        fun toast(c: Context, s: String) { main.post { Toast.makeText(c, s, Toast.LENGTH_SHORT).show() } }

        fun share(c: Context, text: String) {
            val r = Share.parse(text) ?: return toast(c, "Not a Maps or YouTube link")
            if (!LinkService.connected) return toast(c, "Not linked to the car")
            val driving = LinkService.snap?.optString("s") == "driving"
            when (r) {
                is Share.YouTube -> if (!DriveActs.enabled("yt", r.id, driving, emptySet())) toast(c, "Parked only") else sent(c, LinkService.act("yt", r.id))
                is Share.Coords -> go(c, Rules.goQ(r.la, r.lo, r.name))
                is Share.MapsLink -> {
                    val at = follow(r.url)
                    if (at != null) return go(c, Rules.goQ(at.first, at.second, r.name))
                    // No coordinates anywhere on the way: the shared name (its first line, no URL) through the Geocoder.
                    geocode(c, r.name ?: return toast(c, "Couldn't find that place"))
                }
                is Share.Place -> geocode(c, r.text) // anything else: the text alone, never a URL
            }
        }

        /** [text] (no URL in it) through the Pixel's Geocoder; the car only ever gets "@lat,lng Name". */
        fun geocode(c: Context, text: String) {
            if (!Geocoder.isPresent()) return toast(c, "Couldn't find that place")
            Geocoder(c).getFromLocationName(text, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(list: MutableList<Address>) {
                    val a = list.firstOrNull() ?: return toast(c, "Couldn't find that place")
                    go(c, Rules.goQ(a.latitude, a.longitude, text))
                }
                override fun onError(msg: String?) = toast(c, "Couldn't find that place")
            })
        }

        // A pinned go: DriveActs lets it through at any speed (one tap, no typing).
        fun go(c: Context, q: String) = sent(c, LinkService.go(c, q))

        fun sent(c: Context, ok: Boolean) = toast(c, if (ok) "Sent to the car" else if (LinkService.connected) "Try again in a second" else "Not linked to the car")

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
