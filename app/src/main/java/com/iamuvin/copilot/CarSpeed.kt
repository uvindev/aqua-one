package com.iamuvin.copilot

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.imotor.framework.vehicle.VehicleManager
import com.imotor.framework.vehicle.VehicleSignalListener
import java.util.UUID

/**
 * True road speed from the car, which beats GPS while it is fresh:
 * - CAN: a Toyota CAN decoder box behind the player feeds the player's vehicle service, which publishes
 *   SIGNAL_VEHICLE_SPEED (HARDWARE.md › Speed). Read through the iMotor framework; off when the class or box is missing.
 * - OBD-II over Bluetooth: an ELM327-compatible adapter (OBDLink, Vgate, "OBDII") paired with the player; PID 0D
 *   (vehicle speed, km/h) about 5 times a second over a serial (RFCOMM) socket, reconnecting every 15 s.
 * [onSpeed] runs on the main thread.
 */
class CarSpeed(private val c: Context, private val onSpeed: (Float, String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var vm: VehicleManager? = null
    @Volatile private var socket: android.bluetooth.BluetoothSocket? = null

    private val can = object : VehicleSignalListener() {
        // 1001: the car's speed from a CAN box. 1000: the head unit's own GPS speed, which the stock software shows even
        // when Android's location service has no fix (its GPS path can run through the MCU or vendor HAL).
        override fun onDoubleVehicleSignal(signal: Int, value: Double) = got(signal, value.toFloat())
        override fun onIntVehicleSignal(signal: Int, value: Int) = got(signal, value.toFloat())
    }

    private fun got(signal: Int, kmh: Float) {
        when (signal) {
            VehicleManager.SIGNAL_VEHICLE_SPEED -> post(kmh, "CAN")
            VehicleManager.SIGNAL_GPS_SPEED -> post(kmh, "headunit")
        }
    }

    private fun post(kmh: Float, src: String) {
        if (kmh < 0f || kmh > 260f) return // a decoder glitch, not a speed
        main.post { if (running) onSpeed(kmh, src) } // nothing lands on a cockpit that has stopped
    }

    fun start() {
        if (running) return
        running = true
        canState = try {
            VehicleManager.getInstance(c).also { it.registerSignalListener(can); vm = it }
            "listening (needs a Toyota CAN box and its protocol set in the player's car settings)"
        } catch (e: Throwable) { "not available on this player (${e.javaClass.simpleName})" }
        Thread(::obdLoop, "obd").start()
    }

    fun stop() {
        running = false
        main.removeCallbacksAndMessages(null)
        try { socket?.close() } catch (e: Exception) { } // a read blocked on the adapter throws and the thread ends
        try { vm?.unregisterSignalListener(can) } catch (e: Throwable) { }
    }

    @SuppressLint("MissingPermission") // BLUETOOTH and BLUETOOTH_ADMIN are granted at install on the player's Android 11
    private fun obdLoop() {
        while (running) {
            val bt = c.getSystemService(BluetoothManager::class.java)?.adapter
            val dev = try { bt?.bondedDevices?.firstOrNull { d -> OBD_NAMES.any { (d.name ?: "").contains(it, ignoreCase = true) } } } catch (e: SecurityException) { null }
            if (dev == null) { obdState = "no paired OBD adapter (pair one named OBDII, OBDLink, Vgate or V-LINK)"; sleep(30_000); continue }
            try {
                bt?.cancelDiscovery()
                dev.createRfcommSocketToServiceRecord(SPP).use { s ->
                    socket = s
                    if (!running) return@use // stop() came before the socket existed
                    s.connect()
                    val inp = s.inputStream
                    val out = s.outputStream
                    // One answer per command, ending at the '>' prompt. Leftovers from a slow answer are drained first, so
                    // replies never shift by one command; reads only what has arrived, so a stalled adapter can't hang it.
                    fun ask(cmd: String, wait: Long = 2000): String {
                        while (inp.available() > 0) inp.read()
                        out.write("$cmd\r".toByteArray()); out.flush()
                        val sb = StringBuilder()
                        val t0 = android.os.SystemClock.elapsedRealtime() // monotonic: a clock sync can't stretch or cut it
                        while (running && android.os.SystemClock.elapsedRealtime() - t0 < wait) {
                            if (inp.available() == 0) { Thread.sleep(10); continue }
                            val b = inp.read()
                            if (b < 0 || b == '>'.code) return sb.toString()
                            sb.append(b.toChar())
                        }
                        throw java.io.IOException("no answer to $cmd") // reconnect rather than read a shifted reply
                    }
                    ask("ATZ", 4000) // a reset takes up to a second or two on clones
                    for (init in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) ask(init)
                    ask("010D", 10_000) // the first request searches the protocol ("SEARCHING..."): give it time once
                    obdState = "connected to ${dev.name}"
                    while (running) {
                        obdSpeed(ask("010D"))?.let { post(it.toFloat(), "OBD") }
                        sleep(200)
                    }
                }
            } catch (e: Exception) {
                socket = null
                if (!running) break
                obdState = "${dev.name}: ${e.javaClass.simpleName}, retrying in 15 s"
                Log.i(MainActivity.TAG, "obd: ${e.javaClass.simpleName}")
                sleep(15_000)
            }
        }
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) { }

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private val OBD_NAMES = listOf("OBD", "OBDII", "OBDLink", "Vgate", "V-LINK", "ELM327", "iCar")
        @Volatile var canState = "not started"
        @Volatile var obdState = "not started"

        /** km/h from an ELM327 reply to 010D ("41 0D 3C" or "410D3C", maybe after SEARCHING...), else null. */
        fun obdSpeed(reply: String): Int? {
            val hex = reply.uppercase().replace(Regex("[^0-9A-F]"), "")
            val i = hex.indexOf("410D")
            if (i < 0 || hex.length < i + 6) return null
            return hex.substring(i + 4, i + 6).toIntOrNull(16)
        }
    }
}
