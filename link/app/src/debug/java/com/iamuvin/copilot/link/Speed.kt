package com.iamuvin.copilot.link

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Debug build only (src/debug): a fake km/h for Fatigue, SirenGate and Ttc, so Guardian Eye can be tested at a desk. The
 * release build has a Speed that returns the real value, and no receiver: nothing here reaches the release APK.
 */
object Speed {
    @Volatile var fake = Float.NaN // NaN: no override

    fun kmh(real: Float) = if (fake.isNaN()) real else fake

    /** Bench mode: with an override set, Full Power runs without a linked car (a .debug install can't link at a desk). */
    fun bench() = !fake.isNaN()
}

/**
 * Order: plug in, send this, then open the debug app (its onResume adds the camera type and runs Ai.update). Alerts show
 * only in `adb logcat -s AquaLink` as "alert fatigue": no player is linked. This never starts the service itself: from
 * the background it would come up without the camera and microphone types.
 * `adb shell am broadcast -n com.iamuvin.copilot.link.debug/com.iamuvin.copilot.link.SpeedOverrideReceiver --ef kmh 40`;
 * `--ef kmh -1` ends it. Only holders of DUMP (adb shell) may send it, as for SetupActivity.
 */
class SpeedOverrideReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val v = i.getFloatExtra("kmh", -1f)
        Speed.fake = if (v >= 0f) v else Float.NaN
        Log.i(LinkService.TAG, "debug speed override: ${if (v >= 0f) "$v km/h" else "off"}")
    }
}
