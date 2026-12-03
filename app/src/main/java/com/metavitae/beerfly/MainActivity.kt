package com.metavitae.beerfly

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.google.ar.core.ArCoreApk
import java.util.Locale
import kotlin.random.Random

/**
 * Beerfly Lab 0.1: one phone, one player, one round.
 * Setup -> scan the room -> (nothing on screen) -> one-minute warning -> the round -> scoreboard -> curtain call.
 */
class MainActivity : ComponentActivity(), FlyGL.Ui {
    private val ui = Handler(Looper.getMainLooper())
    /** the game's own clock (cancelled as a whole when the player backs out) */
    private val timer = Handler(Looper.getMainLooper())
    private val es = Locale.getDefault().language == "es"
    private fun say(en: String, sp: String) = if (es) sp else en
    private val prefs by lazy { getSharedPreferences("lab", MODE_PRIVATE) }

    private lateinit var root: FrameLayout
    private lateinit var hud: Hud
    private lateinit var topBox: LinearLayout
    private lateinit var step: TextView; private lateinit var top: TextView; private lateinit var sub: TextView
    private lateinit var bar: LinearLayout
    private lateinit var card: LinearLayout; private lateinit var cardBox: android.widget.ScrollView
    private var cardVis: Int get() = cardBox.visibility; set(v) { cardBox.visibility = v; card.visibility = v; if (v == View.VISIBLE) cardBox.scrollTo(0, 0) }
    private lateinit var big: TextView
    private var gl: FlyGL? = null
    private val snd = Sound()
    private var music: Music? = null
    private var resumed = false

    private var roundMin = 3
    private var warnTest = false
    private var surprise = false
    private var roundEndsAt = 0L
    private var roundStartedAt = 0L
    private var phase = "setup"

    private val askCam = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) startAr() else noCamera() }
    private val askNote = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> Diary.note("notifications: " + if (ok) "allowed" else "not allowed") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Diary.init(this)
        Diary.note("--- Beerfly Lab ${packageManager.getPackageInfo(packageName, 0).versionName} opened · ${Build.MODEL}")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        nlOpen()
        roundMin = prefs.getInt("roundMin", 3); warnTest = prefs.getBoolean("warnTest", false); surprise = prefs.getBoolean("surprise", false)
        build()
        music = runCatching { Music(this).also { it.warmUp() } }.getOrNull()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (phase == "setup") { finish(); return }
                Diary.note("back pressed during $phase"); stopAll(); setupCard(2)
            }
        })
        decide(0)
    }

    // ------------------------------------------------------------------ Google AR
    private fun decide(tries: Int) {
        val st = runCatching { ArCoreApk.getInstance().checkAvailability(this) }.getOrDefault(ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE)
        if (st.isTransient && tries < 15) { ui.postDelayed({ decide(tries + 1) }, 200); return }
        Diary.note("Google AR: $st")
        when (st) {
            ArCoreApk.Availability.SUPPORTED_INSTALLED -> if (hasCam()) startAr() else askCam.launch(Manifest.permission.CAMERA)
            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD, ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> {
                runCatching { ArCoreApk.getInstance().requestInstall(this, true) }
                message(say("Google AR needs an update", "Google AR necesita actualizarse"), say("Update it, then open Beerfly Lab again", "Actualízalo y vuelve a abrir Beerfly Lab"))
            }
            else -> message(say("This phone has no Google AR", "Este teléfono no tiene Google AR"), say("Beerfly needs an AR phone", "Beerfly necesita un teléfono con AR"))
        }
    }
    private fun hasCam() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    private fun noCamera() = message(say("Beerfly Lab needs the camera", "Beerfly Lab necesita la cámara"), say("Allow it in Settings, then open it again", "Permítela en Ajustes y vuelve a abrirlo"))

    private fun startAr() {
        if (gl != null) return
        val g = FlyGL(this, this, snd); gl = g; hud.gl = g
        share = ScreenShare(door).also { sh -> g.afterDraw = { w, h -> sh.after(w, h) } }
        g.playerName = prefs.getString("name", say("You", "Tú")) ?: "You"
        root.addView(g.view, 0, FrameLayout.LayoutParams(-1, -1))
        if (!g.resume()) { message(say("Google AR could not start", "Google AR no pudo iniciar"), g.failed ?: ""); return }
        setupCard(1)
        ui.postDelayed({ g.shaderError?.let { message(say("Drawing error: tell CC", "Error de dibujo: avisa a CC"), it.take(140)) } }, 2500)
    }

    override fun onResume() {
        super.onResume(); resumed = true
        gl?.let { if (hasCam() && !it.resume()) message(say("Google AR could not start", "Google AR no pudo iniciar"), it.failed ?: "") }
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(1)
        if (phase != "setup") Diary.note("back in the app during $phase")
        if (nlMatch != null && !nlSent && phase in setOf("round", "score", "show")) nlOffer()
        if (phase == "round" && roomLost) { timer.removeCallbacksAndMessages(null); recover(fresh = false) }
    }
    override fun onPause() {
        super.onPause(); resumed = false; gl?.pause()
        door.stopOffer()   // no camera picture while away: off the TVs
        if (phase != "setup") Diary.note("app left during $phase")
        if (phase in setOf("wait", "warn", "round", "score", "show", "end", "rescan", "find")) roomLost = true
    }
    override fun onDestroy() { HoloWidget.set(this, "idle"); door.close(); share?.close(); super.onDestroy(); timer.removeCallbacksAndMessages(null); gl?.close(); snd.close(); music?.release() }

    // ------------------------------------------------------------------ setup: two cards
    // ------------------------------------------------------------------ Nightlife, the bar's console (founder 12-02 "build it please")
    // One door on the bar's Wi-Fi (NightlifeDoor, copied from Marblation): the player joins with the MC's daily code,
    // this phone's own view goes to the TVs when Nightlife puts it on air (a catch asks for it at once), the result after.
    private lateinit var door: NightlifeDoor
    private var share: ScreenShare? = null
    /** today's player code from the MC; "" = playing on our own, nothing goes to Nightlife */
    private var barCode = ""
    private var nlMatch: String? = null
    private var nlSent = false
    private val codeChars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** the bar day runs 06:00 to 06:00 by the phone's clock (Nightlife's rule) */
    private fun barDay() = java.time.LocalDateTime.now().minusHours(6).toLocalDate().toString()
    private fun nlOpen() {
        door = NightlifeDoor(this, "beerfly") { Diary.note(it) }
        door.phone = prefs.getString("name", "") ?: ""
        barCode = if (prefs.getString("codeDay", "") == barDay()) prefs.getString("code", "") ?: "" else ""
        door.open()
    }
    private fun nlOffer() {
        if (barCode.isEmpty()) return
        val m = nlMatch ?: (door.beaconMatch ?: "beerfly-" + System.currentTimeMillis() / 1000).also { nlMatch = it; Diary.note("NIGHTLIFE match $it, ${if (door.found) "door found" else "door not heard yet"}") }
        door.offer(m)
    }
    private fun nlResult() {
        if (barCode.isEmpty() || nlSent) return
        nlSent = true
        val m = nlMatch ?: door.beaconMatch ?: ("beerfly-" + System.currentTimeMillis() / 1000)
        val nm = gl?.playerName ?: "You"
        val res = org.json.JSONObject().put("game", "beerfly").put("match", m).put("ended", java.time.Instant.now().toString())
            .put("players", org.json.JSONArray().put(org.json.JSONObject().put("name", nm).put("place", 1).put("score", gameCaught)))
            .put("note", "caught $gameCaught of $gameOffered")
        door.send("/result", res.toString(), forMs = 60_000)
        door.send("/free", org.json.JSONObject().put("match", m).put("result", res).toString(), forMs = 60_000)
        door.stopOffer()
    }

    /** the logo as a live tilting hologram (founder 12-02, route 1); false if the picture can't be read */
    private var holoBmp: android.graphics.Bitmap? = null
    private fun addHolo(sizeDp: Int, bottom: Int = 6): Boolean {
        val b = holoBmp ?: runCatching { assets.open("intro/logo.png").use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) } }.getOrNull()?.also { holoBmp = it } ?: return false
        card.addView(HoloLogoView(this, b).apply { clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(0xFF0B0F1A.toInt()) } },
            LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; setMargins(0, 0, 0, dp(bottom)) })
        return true
    }

    private fun setupCard(n: Int) {
        phase = "setup"; hud.showAim = false; hud.glow = 0f; big.visibility = View.GONE
        topBox.visibility = View.GONE; bar.removeAllViews()
        card.removeAllViews(); cardVis = View.VISIBLE
        when (n) {
            1 -> {
                // the approved logo (Chat 2026-12-02: "where the Lab shows its title, show the full logo")
                if (!addHolo(150)) card.addView(text("Beerfly", 34f, true).apply { setTextColor(GOLD) })
                card.addView(small(say("Lab 0.1 · one phone · one round", "Lab 0.1 · un teléfono · una ronda")), wide(0, 18))
                listOf(
                    say("Beerflies are flying beer mugs. Ten of them will fly around your room.", "Los beerflies son tarros de cerveza que vuelan. Diez volarán por tu cuarto."),
                    say("To catch one: keep it inside the circle in the middle of the screen until the gold ring fills.", "Para atrapar uno: mantenlo dentro del círculo del centro de la pantalla hasta que se llene el anillo dorado."),
                    say("Aim at a different one and the ring starts again. Fast ones try to dodge.", "Si apuntas a otro, el anillo empieza de nuevo. Los rápidos intentan esquivarte."),
                    say("Before the round your screen glows, beeps and buzzes: get ready!", "Antes de la ronda tu pantalla brilla, suena y vibra: ¡prepárate!")
                ).forEach { card.addView(text(it, 16f, false), wide(0, 8)) }
                card.addView(small(say("Your name (it flashes when you catch one)", "Tu nombre (aparece cuando atrapas uno)")), wide(14, 4))
                val name = EditText(this).apply {
                    setText(prefs.getString("name", "")); hint = say("Your name", "Tu nombre"); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                    setTextColor(Color.WHITE); setHintTextColor(0x88FFFFFF.toInt()); textSize = 20f; gravity = Gravity.CENTER
                    background = panel(16f); setPadding(dp(16), dp(10), dp(16), dp(10))
                }
                card.addView(name, wide(0, 20))
                card.addView(btn(say("Next", "Siguiente"), primary = true) {
                    val nm = name.text.toString().trim().take(16).ifEmpty { say("You", "Tú") }
                    prefs.edit().putString("name", nm).apply(); gl?.playerName = nm
                    door.phone = nm
                    askNotesOnce(); setupCard(2)
                }, wide(0, 0))
            }
            2 -> {
                card.addView(text(say("The round", "La ronda"), 28f, true), wide(0, if (barCode.isEmpty()) 18 else 6))
                if (barCode.isNotEmpty()) card.addView(small(say("Bar night · code $barCode · ", "Noche de bar · código $barCode · ") +
                    if (door.found) say("Nightlife found", "Nightlife encontrado") else say("Nightlife not found on this Wi-Fi yet", "Nightlife aún no está en este Wi-Fi")), wide(0, 16))
                card.addView(small(say("Round time (it also ends when all ten are caught)", "Tiempo de la ronda (también acaba al atrapar los diez)")))
                card.addView(row(*intArrayOf(2, 3, 5).map { m -> chip("$m min", roundMin == m) { roundMin = m; prefs.edit().putInt("roundMin", m).apply(); setupCard(2) } }.toTypedArray()), wide(0, 14))
                card.addView(small(say("Warning before it starts", "Aviso antes de empezar")))
                card.addView(row(chip(say("1 minute", "1 minuto"), !warnTest) { warnTest = false; prefs.edit().putBoolean("warnTest", false).apply(); setupCard(2) },
                    chip(say("10 s (test)", "10 s (prueba)"), warnTest) { warnTest = true; prefs.edit().putBoolean("warnTest", true).apply(); setupCard(2) }), wide(0, 14))
                card.addView(small(say("When does the warning come?", "¿Cuándo llega el aviso?")))
                card.addView(row(chip(say("Right away", "Enseguida"), !surprise) { surprise = false; prefs.edit().putBoolean("surprise", false).apply(); setupCard(2) },
                    chip(say("Surprise (1–3 min)", "Sorpresa (1–3 min)"), surprise) { surprise = true; prefs.edit().putBoolean("surprise", true).apply(); setupCard(2) }), wide(0, 24))
                // founder 12-02: the bar code box sits at the END of the gameplay choices for a player who bought the game
                // (a copy not bought yet will ask for it on the start screen; nothing is sold yet, so the Lab counts as bought)
                card.addView(small(say("Bar night? The code the MC gives you (leave it empty at home)", "¿Noche de bar? El código que da el MC (vacío en casa)")), wide(0, 4))
                val codeBox = EditText(this).apply {
                    setText(barCode); hint = "K7RM"; setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(6))
                    setTextColor(Color.WHITE); setHintTextColor(0x55FFFFFF.toInt()); textSize = 20f; gravity = Gravity.CENTER; letterSpacing = 0.3f
                    background = panel(16f); setPadding(dp(16), dp(10), dp(16), dp(10))
                }
                card.addView(codeBox, wide(0, 24))
                card.addView(btn(say("Scan the room", "Escanear el cuarto"), primary = true) {
                    val code = codeBox.text.toString().uppercase().replace(" ", "")
                    if (code.isNotEmpty() && (code.length != 4 || code.any { it !in codeChars })) {
                        codeBox.error = say("4 letters or numbers, as the MC said them", "4 letras o números, como los dijo el MC"); return@btn
                    }
                    prefs.edit().putString("code", code).putString("codeDay", barDay()).apply()
                    if (code != barCode) { nlMatch = null; nlSent = false }
                    barCode = code
                    val nm = gl?.playerName ?: "You"
                    if (code.isNotEmpty()) { door.join(nm); Diary.note("NIGHTLIFE bar night, code entered, $nm joins" + if (door.found) "" else " (door not heard yet: keeps trying 30 s)") }
                    scanPhase()
                }, wide(0, 0))
                card.addView(btn(say("Back", "Atrás"), quiet = true) { setupCard(1) }, wide(14, 0))
            }
        }
    }

    private fun askNotesOnce() {
        if (Build.VERSION.SDK_INT < 33 || prefs.getBoolean("askedNote", false)) return
        prefs.edit().putBoolean("askedNote", true).apply()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) askNote.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // ------------------------------------------------------------------ the scan
    private var scanOk = false
    private fun scanPhase() {
        val g = gl ?: return
        phase = "scan"; cardVis = View.GONE; topBox.visibility = View.VISIBLE; bar.removeAllViews(); scanOk = false
        g.forgetMarker()
        g.startScan()
        message(say("Step 1 of 2 · scan", "Paso 1 de 2 · escanear"), say("Walk all over the room you'll play in", "Camina por todo el cuarto donde vas a jugar"),
            say("They only fly where you walk (doorways don't count). Point the phone at the floor.", "Solo vuelan donde caminas (las puertas no cuentan). Apunta el teléfono al piso."))
        bar.addView(btn(say("This is the room", "Este es el cuarto"), primary = true) {
            if (!scanOk) { sub.text = say("Walk a little more first (at least 1.5 m²)", "Camina un poco más primero (al menos 1.5 m²)"); return@btn }
            Diary.note("scan done by the player"); markerPhase()
        }.apply { tag = "done"; alpha = 0.45f }, wide(0, 0))
        bar.addView(btn(say("Back", "Atrás"), quiet = true) { gl?.idle(); newGame(); setupCard(2) }, wide(8, 0))
    }

    override fun scan(areaM2: Float, walkedM: Float, floorFound: Boolean) = ui.post {
        if (phase != "scan" && phase != "rescan") return@post
        scanOk = areaM2 >= 1.5f
        bar.findViewWithTag<View>("done")?.alpha = if (scanOk) 1f else 0.45f
        sub.text = say("Play area %.1f m² · walked %.1f m · floor %s", "Área %.1f m² · caminaste %.1f m · piso %s").format(areaM2, walkedM,
            if (floorFound) say("found ✓", "encontrado ✓") else say("not yet", "aún no"))
    }.let { }

    // ------------------------------------------------------------------ waiting: nothing on screen (founder: "catch them distracted")
    private fun waitPhase() {
        val g = gl ?: return
        phase = "wait"; topBox.visibility = View.GONE; bar.removeAllViews(); cardVis = View.GONE; hud.showAim = false
        g.startWait(); HoloWidget.set(this, "wait", roundNo)
        // founder Dec 2 after a full 10-round game: "the timing in between rounds was endless" -> 1-3 min (was 1-10)
        val delay = if (surprise) (60_000L + Random.nextLong(2 * 60_000L)) else 400L
        Diary.note("waiting %.0f s before the warning (%s)".format(delay / 1000f, if (surprise) "surprise" else "right away"))
        timer.postDelayed({ warnPhase() }, delay)
    }

    private fun warnPhase() {
        phase = "warn"
        val total = if (warnTest) 10_000L else 60_000L
        val until = SystemClock.uptimeMillis() + total
        Diary.note("WARNING ${total / 1000} s · app ${if (resumed) "open" else "in the background: notification sent"}")
        if (!resumed) notifyWarning()
        hud.glow = 1f; hud.poke()
        vibrate(longArrayOf(0, 700, 250, 700, 250, 700, 250, 1200))   // the warning: 3 long buzzes and a longer one
        var lastS = -1
        fun tick() {
            val left = until - SystemClock.uptimeMillis()
            if (left <= 0) { hud.glow = 0f; hud.warnText = ""; launch(); return }
            val s = ((left + 999) / 1000).toInt()
            HoloWidget.set(this, "warn", roundNo, s)   // the widget shimmers and counts down
            hud.warnText = say("Beerflies coming · %d", "Vienen beerflies · %d").format(s)
            // the last three seconds: one short buzz each
            if (s != lastS && s <= 3) vibrate(longArrayOf(0, 350))
            lastS = s
            timer.postDelayed({ tick() }, 250)
        }
        snd.chime()
        // the chime again every 10 s
        var k = 10_000L; while (k < total) { timer.postDelayed({ snd.chime(); vibrate(longArrayOf(0, 600, 200, 600)) }, k); k += 10_000L }
        tick()
    }

    /** they're out and the player is away: the widget shimmers fast until he's back (1 minute at most) */
    private fun widgetOut(n: Int) {
        if (resumed || n >= 150 || (phase != "round" && phase != "rescan" && phase != "find" && phase != "launching")) { if (phase == "round") HoloWidget.set(this, "play", roundNo); return }
        HoloWidget.set(this, "out", roundNo); timer.postDelayed({ widgetOut(n + 1) }, 400)
    }

    /** they're out and the player is still away: a strong buzz every 4 s until he opens the app (1 minute at most) */
    private fun nagUntilBack(n: Int) {
        if (resumed || (phase != "round" && phase != "rescan" && phase != "find" && phase != "launching") || n >= 15) return
        timer.postDelayed({ if (!resumed && (phase == "round" || phase == "rescan" || phase == "find")) { vibrate(longArrayOf(0, 500, 150, 500)); nagUntilBack(n + 1) } }, 4000)
    }
    private fun notifyOut() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(1, android.app.Notification.Builder(this, "warn2").setSmallIcon(R.drawable.ic_note)
            .setContentTitle(say("The beerflies are out!", "¡Ya salieron las beerflies!"))
            .setContentText(say("Open Beerfly Lab and catch them", "Abre Beerfly Lab y atrápalas"))
            .setContentIntent(pi).setAutoCancel(true).setCategory(android.app.Notification.CATEGORY_ALARM).build())
        Diary.note("LAUNCH while away: 'they are out' notification + buzz every 4 s until back")
    }

    private fun notifyWarning() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) { Diary.note("notification not allowed"); return }
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("warn2", say("Round warnings", "Avisos de ronda"), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 700, 250, 700, 250, 700, 250, 1200); setBypassDnd(false) })
        runCatching { nm.deleteNotificationChannel("warn") }
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val n = android.app.Notification.Builder(this, "warn2").setSmallIcon(R.drawable.ic_note)
            .setContentTitle(say("Beerflies in ${if (warnTest) "10 seconds" else "1 minute"}!", "¡Beerflies en ${if (warnTest) "10 segundos" else "1 minuto"}!"))
            .setContentText(say("Open Beerfly Lab and get ready to catch", "Abre Beerfly Lab y prepárate para atrapar"))
            .setContentIntent(pi).setAutoCancel(true).setCategory(android.app.Notification.CATEGORY_ALARM).build()
        nm.notify(1, n)
    }

    // ------------------------------------------------------------------ the round
    /** the game: rounds 1-10 (founder Dec 2: "1 and 2"); totals across the rounds */
    private var roundNo = 1; private var gameCaught = 0; private var gameOffered = 0; private var gameSecs = 0L
    private var endKind = "curtain"
    /** founder Dec 2: leaving the app loses Google AR's map of the room -> a quick rescan before they fly again */
    private var roomLost = false
    private var rescanFrom = 0L
    private val wingNames = listOf("Moth", "Butterfly", "Lacewing", "Bee", "Cicada", "Mayfly", "Hummingbird", "Swallow", "Dragonfly", "Hornet-jet")
    private fun newGame() { roundNo = 1; gameCaught = 0; gameOffered = 0; gameSecs = 0L; nlMatch = null; nlSent = false; if (::door.isInitialized) door.stopOffer() }

    private fun launch() {
        val g = gl ?: return
        snd.launch(); vibrate(longArrayOf(0, 900, 200, 900))
        Diary.note("LAUNCH round $roundNo · $roundMin min · app ${if (resumed) "open" else "in the background"}${if (roomLost) " · room lost (app was left): rescan first" else ""}")
        if (!resumed) { notifyOut(); nagUntilBack(0); widgetOut(0) }
        if (roomLost) { phase = "launching"; recover(fresh = true); return }
        phase = "round"
        g.startRound(roundNo)
        roundStartedAt = SystemClock.uptimeMillis(); roundEndsAt = roundStartedAt + roundMin * 60_000L
        playing()
    }

    private fun playing() {
        hud.showAim = true; hud.poke(); HoloWidget.set(this, "play", roundNo)
        nlOffer()   // bar night: this phone can show the match on the TVs
        topBox.visibility = View.VISIBLE
        bar.removeAllViews()
        clock()
    }

    // ------------------------------------------------------------------ the picture marker (founder Dec 2: "Build the photo marker version")
    private fun markerPhase() {
        val g = gl ?: return
        phase = "marker"; bar.removeAllViews(); hud.showFrame = true; hud.poke()
        message(say("Step 2 of 2 · your picture", "Paso 2 de 2 · tu imagen"), say("Point at a flat picture with lots of detail", "Apunta a una imagen plana con mucho detalle"),
            say("A poster, a painting, a rug. Fill the square with it. When you come back to the app, one look at it puts the room back.",
                "Un póster, un cuadro, un tapete. Llena el cuadro con él. Cuando vuelvas a la app, una mirada regresa el cuarto."))
        bar.addView(btn(say("Remember this picture", "Recordar esta imagen"), primary = true) {
            sub.text = say("Hold still on it…", "Quédate quieto sobre ella…"); g.markPicture()
        }, wide(0, 0))
        bar.addView(btn(say("Skip (walk the room again each time)", "Saltar (caminar el cuarto cada vez)"), quiet = true) {
            Diary.note("MARKER skipped"); g.forgetMarker(); hud.showFrame = false; waitPhase()
        }, wide(8, 0))
    }

    override fun marker(state: String) = ui.post {
        when (state) {
            "bad" -> if (phase == "marker") sub.text = say("Not enough detail. Try a busier picture, closer, without glare.", "No tiene suficiente detalle. Prueba otra más llena, más cerca, sin reflejos.")
            "learning" -> if (phase == "marker") sub.text = say("Hold still on it…", "Quédate quieto sobre ella…")
            "learned" -> if (phase == "marker") {
                hud.showFrame = false; vibrate(longArrayOf(0, 80, 60, 80))
                sub.text = say("Remembered ✓", "Recordada ✓")
                timer.postDelayed({ if (phase == "marker") waitPhase() }, 1000)
            }
            "found" -> if (phase == "find") roomFound()
        }
    }.let { }

    private var findFresh = true; private var findFrom = 0L
    /** the app was left: with a picture, one look puts the room back; without one, the walk */
    private fun recover(fresh: Boolean) { if (gl?.hasMarker == true) findPicture(fresh) else rescan(fresh) }

    private fun findPicture(fresh: Boolean) {
        val g = gl ?: return
        phase = "find"; findFresh = fresh; findFrom = SystemClock.uptimeMillis()
        hud.showAim = false; hud.glow = 0f; hud.warnText = ""; hud.showFrame = true; hud.poke(); cardVis = View.GONE
        topBox.visibility = View.VISIBLE; bar.removeAllViews()
        g.relocate()
        Diary.note("FIND the picture (${if (fresh) "before round $roundNo" else "mid-round $roundNo, clock stopped"})")
        message(say("Back in the room?", "¿De vuelta en el cuarto?"), say("Look at your picture", "Mira tu imagen"),
            say("The beerflies come back as soon as the phone sees it.", "Las beerflies vuelven en cuanto el teléfono la vea."))
        bar.addView(btn(say("Can't find it? Walk the room instead", "¿No la encuentras? Camina el cuarto"), quiet = true) {
            Diary.note("FIND gave up after %.0f s: walking instead".format((SystemClock.uptimeMillis() - findFrom) / 1000f))
            g.cancelRelocate(); hud.showFrame = false; rescan(fresh)
        }, wide(0, 0))
    }

    private fun roomFound() {
        val g = gl ?: return
        hud.showFrame = false; roomLost = false
        val took = SystemClock.uptimeMillis() - findFrom
        Diary.note("ROOM back from the picture in %.1f s".format(took / 1000f))
        phase = "round"
        if (findFresh) {
            g.startRound(roundNo)
            roundStartedAt = SystemClock.uptimeMillis(); roundEndsAt = roundStartedAt + roundMin * 60_000L
            snd.launch(); vibrate(longArrayOf(0, 500))
        } else { roundEndsAt += took; roundStartedAt += took }
        playing()
    }

    /** the quick rescan: walk the room again; [fresh] = a new round starts after it, else the round goes on (its clock waits) */
    private fun rescan(fresh: Boolean) {
        val g = gl ?: return
        phase = "rescan"; scanOk = false; rescanFrom = SystemClock.uptimeMillis()
        hud.showAim = false; hud.glow = 0f; hud.warnText = ""; cardVis = View.GONE
        topBox.visibility = View.VISIBLE; bar.removeAllViews()
        g.startScan()
        Diary.note("RESCAN started (${if (fresh) "before round $roundNo" else "mid-round $roundNo, clock stopped"})")
        message(say("Find the room again", "Vuelve a encontrar el cuarto"),
            say("You left the app, so the phone lost the room", "Saliste de la app y el teléfono perdió el cuarto"),
            say("Walk all over it again, pointing at the floor. They come out when you tap.", "Camínalo todo otra vez apuntando al piso. Salen cuando toques."))
        bar.addView(btn(say("This is the room", "Este es el cuarto"), primary = true) {
            if (!scanOk) { sub.text = say("Walk a little more first (at least 1.5 m²)", "Camina un poco más primero (al menos 1.5 m²)"); return@btn }
            roomLost = false
            val took = SystemClock.uptimeMillis() - rescanFrom
            Diary.note("RESCAN done in %.0f s".format(took / 1000f))
            phase = "round"
            if (fresh) {
                g.startRoundAfterScan(roundNo)
                roundStartedAt = SystemClock.uptimeMillis(); roundEndsAt = roundStartedAt + roundMin * 60_000L
                snd.launch(); vibrate(longArrayOf(0, 500))
            } else { g.resumeAfterScan(); roundEndsAt += took; roundStartedAt += took }
            playing()
        }.apply { tag = "done"; alpha = 0.45f }, wide(0, 0))
    }

    private fun clock() {
        val g = gl ?: return
        if (phase != "round") return
        val left = ((roundEndsAt - SystemClock.uptimeMillis()) / 1000).coerceAtLeast(0)
        message(say("Round %d · caught %d of %d", "Ronda %d · atrapados %d de %d").format(roundNo, g.caughtCount, g.roundCount), String.format(Locale.US, "%d:%02d", left / 60, left % 60))
        if (left <= 0) { endRound(say("Time's up", "Se acabó el tiempo")); return }
        timer.postDelayed({ clock() }, 250)
    }

    override fun caught(count: Int, total: Int, x: Float, y: Float) = ui.post {
        vibrate(longArrayOf(0, 60, 40, 90))
        hud.caught(gl?.playerName ?: "", x, y)
        if (barCode.isNotEmpty()) door.moment()   // a catch: this phone to the TVs at once
        if (phase == "round" && count >= total) endRound(say("All caught!", "¡Todos atrapados!"))
    }.let { }

    private fun endRound(why: String) {
        val g = gl ?: return
        if (phase != "round") return
        phase = "score"; hud.showAim = false
        g.endRound()
        val secs = (SystemClock.uptimeMillis() - roundStartedAt) / 1000
        gameCaught += g.caughtCount; gameOffered += g.roundCount; gameSecs += secs
        Diary.note("round $roundNo ended: $why · ${g.caughtCount} of ${g.roundCount} · $secs s · game so far $gameCaught of $gameOffered")
        message(why, "")
        // founder 2026-12-02: celebrations between the rounds (music, cheers, fireworks over the whole play area);
        // the last round keeps its fireworks for the finale with the trophy
        if (roundNo < 10) { music?.fanfare(roundNo); g.celebrate(false); Diary.note("CELEBRATION round $roundNo: fanfare, cheers, fireworks") }
        // founder 12-02 ("1 and 2"): after the fireworks start, the beerflies' stunt for this round, then the scoreboard
        // (a safety: the scoreboard comes after 16 s whatever happens)
        if (roundNo < 10) {
            val r = roundNo
            stuntWhy = why; stuntSecs = secs
            timer.postDelayed({ if (phase == "score" && roundNo == r) g.startStunt(r) }, 1500)
            timer.postDelayed({ if (phase == "score" && roundNo == r && stuntWhy != null) { stuntWhy = null; scoreboard(why, secs) } }, 16_000)
        } else timer.postDelayed({ scoreboard(why, secs) }, 1800)
    }

    private fun scoreboard(why: String, secs: Long) {
        val g = gl ?: return
        topBox.visibility = View.GONE
        card.removeAllViews(); cardVis = View.VISIBLE
        addHolo(96, 10)
        card.addView(small(why), wide(0, 6))
        val last = roundNo >= 10
        card.addView(text(if (last) say("Final scoreboard", "Marcador final") else say("Round %d of 10", "Ronda %d de 10").format(roundNo), 30f, true).apply { setTextColor(GOLD) }, wide(0, 18))
        val line = "${g.playerName}  ·  ${g.caughtCount} / ${g.roundCount}  ·  ${secs / 60}:${String.format(Locale.US, "%02d", secs % 60)}"
        card.addView(text(line, 22f, true), wide(0, 6))
        card.addView(text(say("missed aims %d · dodges %d", "apuntadas fallidas %d · esquivadas %d").format(g.misses, g.dodges), 15f, false).apply { alpha = 0.8f }, wide(0, 24))
        card.addView(text(say("Game so far: %d of %d", "Juego hasta ahora: %d de %d").format(gameCaught, gameOffered), 18f, true), wide(0, 20))
        HoloWidget.set(this, "score", roundNo)
        Diary.note("SCOREBOARD round $roundNo · $line · misses ${g.misses} · dodges ${g.dodges} · game $gameCaught of $gameOffered")
        if (last) {
            card.addView(btn(say("The trophy", "El trofeo"), primary = true) { trophy() }, wide(0, 0))
            timer.postDelayed({ if (phase == "score") trophy() }, 6000)
        } else {
            val nx = roundNo + 1
            card.addView(small(say("Next: round %d · %d beerflies · %s wings · faster", "Sigue: ronda %d · %d beerflies · alas %s · más rápidas").format(nx, 11 - nx, wingNames[nx - 1])), wide(0, 12))
            card.addView(btn(say("Next round", "Siguiente ronda"), primary = true) { nextRound() }, wide(0, 10))
            card.addView(btn(say("Stop the game here", "Terminar el juego aquí"), quiet = true) { Diary.note("game stopped after round $roundNo"); roundNo = 10; endKind = "curtain"; curtain() }, wide(0, 0))
        }
    }

    private fun nextRound() {
        if (phase != "score") return
        roundNo++; Diary.note("next round: $roundNo")
        cardVis = View.GONE; waitPhase()
    }

    // ------------------------------------------------------------------ the game's end: the trophy beerfly, then the "Curtain call"
    private fun trophy() {
        val g = gl ?: return
        if (phase != "score") return
        phase = "show"; endKind = "trophy"; cardVis = View.GONE; topBox.visibility = View.GONE
        g.startTrophy(); g.celebrate(true); music?.finale(); Diary.note("FINALE: march, crowd, fireworks")
    }
    private fun curtain() {
        val g = gl ?: return
        if (phase != "score" && phase != "show") return
        phase = "show"; endKind = "curtain"; cardVis = View.GONE; topBox.visibility = View.GONE
        g.startShow(); music?.play()
    }
    override fun showLine() = ui.post {
        big.text = if (endKind == "trophy") "${gl?.playerName ?: ""}\n" + say("%d of %d caught", "%d de %d atrapados").format(gameCaught, gameOffered)
                   else say("Until the next game!", "¡Hasta el próximo juego!")
        big.alpha = 0f; big.visibility = View.VISIBLE; big.animate().alpha(1f).setDuration(400).start()
    }.let { }
    private var stuntWhy: String? = null; private var stuntSecs = 0L
    override fun stuntDone() = ui.post {
        val w = stuntWhy ?: return@post
        stuntWhy = null
        if (phase == "score") scoreboard(w, stuntSecs)
    }.let { }
    override fun showDone() = ui.post {
        big.animate().alpha(0f).setDuration(300).withEndAction { big.visibility = View.GONE }.start()
        if (endKind == "trophy") curtain() else endCard()
    }.let { }

    private fun endCard() {
        phase = "end"; HoloWidget.set(this, "idle")
        nlResult()
        card.removeAllViews(); cardVis = View.VISIBLE
        Diary.note("GAME over · $gameCaught of $gameOffered caught · ${gameSecs / 60}:${String.format(Locale.US, "%02d", gameSecs % 60)} of rounds")
        addHolo(130, 12)
        card.addView(text(say("Game over", "Fin del juego"), 26f, true), wide(0, 8))
        card.addView(text(say("%d of %d beerflies caught", "%d de %d beerflies atrapadas").format(gameCaught, gameOffered), 18f, true).apply { setTextColor(GOLD) }, wide(0, 22))
        card.addView(btn(say("New game (same room)", "Juego nuevo (mismo cuarto)"), primary = true) { Diary.note("new game, same room"); newGame(); cardVis = View.GONE; waitPhase() }, wide(0, 10))
        card.addView(btn(say("New room", "Cuarto nuevo")) { Diary.note("new room"); newGame(); scanPhase() }, wide(0, 10))
        card.addView(btn(say("Change the round", "Cambiar la ronda"), quiet = true) { gl?.idle(); newGame(); setupCard(2) }, wide(6, 0))
    }

    private fun stopAll() {
        timer.removeCallbacksAndMessages(null); music?.stop()
        hud.glow = 0f; hud.warnText = ""; hud.showAim = false
        gl?.idle()
    }

    override fun tracking(ok: Boolean, why: String) = ui.post {
        if ((phase == "scan" || phase == "rescan") && !ok) sub.text = say("Move the phone slowly so it sees the room", "Mueve el teléfono despacio para que vea el cuarto")
    }.let { }

    // ------------------------------------------------------------------ the look: dark glass panels, golden accents
    private fun build() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        hud = Hud(this)
        root.addView(hud, FrameLayout.LayoutParams(-1, -1))
        topBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = panel(22f); setPadding(dp(18), dp(10), dp(18), dp(10)); visibility = View.GONE }
        step = small(""); top = text("", 21f, true); sub = text("", 15f, false)
        topBox.addView(step); topBox.addView(top); topBox.addView(sub)
        root.addView(topBox, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(12), dp(34), dp(12), 0) })
        bar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(14), 0, dp(14), dp(30)) })
        card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(26), dp(28), dp(26), dp(28)); visibility = View.GONE; isClickable = true }
        // the card scrolls when it is taller than the screen (founder 12-02: the start was cut off at the bottom on the 8T)
        cardBox = android.widget.ScrollView(this).apply { isFillViewport = true; setBackgroundColor(0xF01A1410.toInt()); visibility = View.GONE; isVerticalScrollBarEnabled = false }
        cardBox.addView(card, FrameLayout.LayoutParams(-1, -2))
        root.addView(cardBox, FrameLayout.LayoutParams(-1, -1))
        big = text("", 34f, true).apply { gravity = Gravity.CENTER; setTextColor(GOLD); setShadowLayer(14f, 0f, 2f, Color.BLACK); visibility = View.GONE }
        root.addView(big, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(dp(20), dp(120), dp(20), 0) })
        setContentView(root)
    }

    private val GOLD = 0xFFF2A81D.toInt(); private val INK = 0xFF1A1410.toInt()
    private fun message(a: String, b: String) { topBox.visibility = View.VISIBLE; step.visibility = View.GONE; top.text = a; sub.text = b; sub.visibility = if (b.isEmpty()) View.GONE else View.VISIBLE }
    private fun message(st: String, a: String, b: String) { message(a, b); step.text = st; step.visibility = View.VISIBLE }
    private fun small(s: String) = text(s, 13f, true).apply { setTextColor(GOLD); letterSpacing = 0.04f }
    private fun wide(above: Int, below: Int) = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(6), dp(above), dp(6), dp(below)) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun panel(r: Float) = GradientDrawable().apply { cornerRadius = r * resources.displayMetrics.density; setColor(0xC01A1410.toInt()); setStroke(dp(1), 0x88F2A81D.toInt()) }
    private fun text(s: String, size: Float, bold: Boolean) = TextView(this).apply {
        text = s; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, dp(4))
    }
    private fun btn(s: String, primary: Boolean = false, quiet: Boolean = false, on: () -> Unit) = TextView(this).apply {
        text = s; textSize = if (quiet) 15f else if (primary) 18f else 16f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        setTextColor(if (primary) INK else Color.WHITE)
        if (quiet) { alpha = 0.85f; setShadowLayer(6f, 0f, 1f, Color.BLACK) }
        else background = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(if (primary) GOLD else 0xC01A1410.toInt()); setStroke(dp(1), 0x88F2A81D.toInt()) }
        minHeight = dp(if (primary) 56 else 48); minWidth = dp(48); setPadding(dp(18), dp(10), dp(18), dp(10))
        setOnClickListener { on() }
    }
    private fun chip(s: String, on: Boolean, f: () -> Unit) = btn(s, primary = on, on = f)
    private fun row(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
        v.forEach { addView(it, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }) }
    }
    private fun vibrate(p: LongArray) {
        runCatching {
            val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            val e = VibrationEffect.createWaveform(p, -1)
            // founder Dec 2: "I had the volume down and yet it was what let me know" -> buzz as an ALARM, so silent mode doesn't soften it
            if (Build.VERSION.SDK_INT >= 33) v.vibrate(e, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_ALARM))
            else @Suppress("DEPRECATION") v.vibrate(e, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build())
        }
    }
}
