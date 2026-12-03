package com.metavitae.beerfly

import android.content.Context
import android.net.wifi.WifiManager
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

/**
 * Nightlife's one door on the bar's wifi (Nightlife CC, 2026-12-02). Self-contained on purpose: any Kithe game on
 * Android can copy this file as it is (only the package line and [log] change).
 *
 *  Finding it: the MC's phone calls out on UDP 47830 once a second: "NIGHTLIFE|<ip>|8088|<match id or ->".
 *  Then plain HTTP to http://<ip>:8088:
 *    POST /join    {"game":..,"name":..}                         a player signed up
 *    GET  /match   {"match":"m3","game":..,"label":..} or {}     which match is live
 *    POST /cam     {"game","phone","match","moment"} every 3 s    this phone can show the match (founder 12-02: the TVs
 *                  show the phones' OWN screens, taking turns; nothing drawn for the TV). /match then carries "onAir".
 *    POST /feed    multipart/x-mixed-replace, JPEG after JPEG     the live picture (one long request, header X-Phone),
 *                  sent ONLY while this phone is on air
 *    POST /result  {"game","match","ended","players":[{name,place,score}],"note"}
 *    POST /free    {"match":..,"result":{..}}                     after OUR celebration: Nightlife moves on
 *  Sending the same result twice is safe (Nightlife never counts it twice), so sends repeat until a 200 comes back.
 */
class NightlifeDoor(ctx: Context, val game: String, private val log: (String) -> Unit = {}) {
    companion object { const val CALL_PORT = 47830 }

    private val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var lock: WifiManager.MulticastLock? = null
    private var sock: DatagramSocket? = null
    @Volatile private var running = false
    /** "http://ip:port", or null while Nightlife has not been heard */
    @Volatile var base: String? = null; private set
    /** the live match id from the last call-out, or null between matches */
    @Volatile var beaconMatch: String? = null; private set
    @Volatile private var heardAt = 0L
    val found get() = base != null && System.currentTimeMillis() - heardAt < 6000

    fun open() {
        if (running) return
        running = true
        lock = wifi.createMulticastLock("nightlife-door").apply { setReferenceCounted(false); acquire() }
        Thread {
            try {
                val s = DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(CALL_PORT)) }
                sock = s
                val buf = ByteArray(512)
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val a = String(p.data, 0, p.length, Charsets.UTF_8).trim().split('|')
                    if (a.size < 3 || a[0] != "NIGHTLIFE") continue
                    val ip = a[1].ifEmpty { p.address.hostAddress ?: "" }
                    if (ip.isEmpty()) continue
                    val port = a[2].toIntOrNull() ?: 8088
                    val b = "http://$ip:$port"
                    if (b != base) log("NIGHTLIFE found at $b")
                    base = b; heardAt = System.currentTimeMillis()
                    beaconMatch = a.getOrNull(3)?.takeIf { it.isNotEmpty() && it != "-" }
                }
            } catch (e: Exception) { if (running) log("NIGHTLIFE listener stopped: ${e.javaClass.simpleName}") }
        }.apply { isDaemon = true; start() }
    }

    fun close() {
        running = false
        try { sock?.close() } catch (_: Exception) { }; sock = null
        try { lock?.release() } catch (_: Exception) { }
        stopOffer()
    }

    // ------------------------------------------------------------------ small requests
    private fun http(method: String, path: String, body: ByteArray?): Pair<Int, String>? {
        val b = base ?: return null
        return try {
            val c = URL(b + path).openConnection() as HttpURLConnection
            c.connectTimeout = 2500; c.readTimeout = 4000; c.requestMethod = method
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json; charset=utf-8"); c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val text = try { (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "" } catch (_: Exception) { "" }
            c.disconnect(); code to text
        } catch (e: Exception) { lastError = "${e.javaClass.simpleName}: ${e.message?.take(80)}"; null }
    }
    @Volatile var lastError = ""; private set

    /** POST, repeated every 0.4 s (and while Nightlife is not yet heard) until a 200, for up to [forMs]. Off the main thread. */
    fun send(path: String, json: String, forMs: Long = 30_000) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        Thread {
            val until = System.currentTimeMillis() + forMs
            var tries = 0
            while (System.currentTimeMillis() < until) {
                tries++
                val r = http("POST", path, bytes)
                if (r?.first == 200) { log("NIGHTLIFE $path sent (try $tries): ${json.take(140)}"); return@Thread }
                Thread.sleep(400)
            }
            log("NIGHTLIFE $path NOT delivered after $tries tries" + (if (base == null) " (Nightlife never heard on this wifi)" else " (last: $lastError)"))
        }.apply { isDaemon = true; start() }
    }

    fun join(name: String) = send("/join", "{\"game\":${q(game)},\"name\":${q(name)}}")

    /** The live match id, asked straight from the door (blocking: call off the main thread). Null between matches or offline. */
    fun liveMatch(): String? {
        val r = http("GET", "/match", null) ?: return beaconMatch
        if (r.first != 200) return beaconMatch
        return try { org.json.JSONObject(r.second).optString("match", "").ifEmpty { null } } catch (_: Exception) { beaconMatch }
    }

    // ------------------------------------------------------------------ offering this phone's screen to the TVs
    /** this phone's short name for Nightlife (a player's name, or e.g. "Track") */
    @Volatile var phone = "phone"
    @Volatile private var offering = false
    @Volatile private var offerMatch = ""
    @Volatile private var onAirName: String? = null
    /** true when /match has no "onAir" at all (an older Nightlife): then only [soloWhenOld] phones send */
    @Volatile private var oldDoor = false
    @Volatile var soloWhenOld = false
    private var offerThread: Thread? = null

    /** Is this phone's picture wanted right now? */
    val onAir get() = offering && found && (if (oldDoor) soloWhenOld else onAirName == phone)

    /** Start saying "this phone can show the match" (every 3 s) and following who is on air (every second). */
    fun offer(match: String) {
        offerMatch = match
        if (offering) return
        offering = true
        feedStart()
        offerThread = Thread {
            var lastCam = 0L; var wasOn = false
            while (offering) {
                if (found) {
                    val now = System.currentTimeMillis()
                    if (now - lastCam > 3000) { lastCam = now; http("POST", "/cam", "{\"game\":${q(game)},\"phone\":${q(phone)},\"match\":${q(offerMatch)}}".toByteArray(Charsets.UTF_8)) }
                    val r = http("GET", "/match", null)
                    if (r?.first == 200) try { val j = org.json.JSONObject(r.second); oldDoor = !j.has("onAir"); onAirName = j.optString("onAir", "").ifEmpty { null } } catch (_: Exception) { }
                    if (onAir != wasOn) { wasOn = onAir; log("NIGHTLIFE $phone " + (if (wasOn) "ON AIR" else "off air")) }
                }
                Thread.sleep(1000)
            }
        }.apply { isDaemon = true; start() }
    }
    fun stopOffer() { offering = false; offerThread = null; onAirName = null; feedStop() }

    /** A big moment seen best from this phone: Nightlife puts it on air at once. */
    fun moment() { if (!offering) return; val m = offerMatch; Thread { http("POST", "/cam", "{\"game\":${q(game)},\"phone\":${q(phone)},\"match\":${q(m)},\"moment\":true}".toByteArray(Charsets.UTF_8)); log("NIGHTLIFE $phone big moment") }.apply { isDaemon = true; start() } }

    // ------------------------------------------------------------------ the live picture: one long POST /feed while on air
    private val nextFrame = AtomicReference<ByteArray?>(null)
    @Volatile private var feeding = false
    private var feedThread: Thread? = null
    @Volatile var framesSent = 0; private set

    /** Hand over the newest JPEG; only the newest waiting one is sent (old ones are dropped, never queued). */
    fun frame(jpeg: ByteArray) { if (onAir) nextFrame.set(jpeg) }

    private fun feedStart() {
        if (feeding) return
        feeding = true
        feedThread = Thread {
            var opened = 0
            while (feeding) {
                val b = base
                if (b == null || !onAir || nextFrame.get() == null) { Thread.sleep(100); continue }
                var c: HttpURLConnection? = null
                try {
                    c = URL("$b/feed").openConnection() as HttpURLConnection
                    c.connectTimeout = 2500; c.readTimeout = 4000; c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "multipart/x-mixed-replace; boundary=frame")
                    c.setRequestProperty("X-Phone", phone)
                    c.setChunkedStreamingMode(0)
                    val out: OutputStream = c.outputStream
                    opened++; log("NIGHTLIFE $phone live picture opened (#$opened)")
                    var last = System.currentTimeMillis()
                    while (feeding && onAir) {
                        val f = nextFrame.getAndSet(null)
                        if (f == null) {
                            if (System.currentTimeMillis() - last > 8000) break   // the door closes after 10 s of nothing: start a fresh request
                            Thread.sleep(15); continue
                        }
                        out.write("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${f.size}\r\n\r\n".toByteArray())
                        out.write(f); out.write("\r\n".toByteArray()); out.flush()
                        framesSent++; last = System.currentTimeMillis()
                    }
                    out.close()
                    try { c.responseCode } catch (_: Exception) { }
                } catch (e: Exception) {
                    Thread.sleep(1000)
                } finally { try { c?.disconnect() } catch (_: Exception) { } }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun feedStop() { feeding = false; feedThread = null; nextFrame.set(null) }

    private fun q(s: String) = org.json.JSONObject.quote(s)
}
