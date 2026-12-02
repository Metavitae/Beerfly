package com.metavitae.beerfly

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One line per event, read by CC after a session: Android/data/com.metavitae.beerfly/files/diary.txt */
object Diary {
    private var file: File? = null
    private var app: Context? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(c: Context) {
        app = c.applicationContext
        file = File(c.getExternalFilesDir(null) ?: c.filesDir, "diary.txt")
    }

    @Synchronized fun note(line: String) {
        runCatching { file?.appendText("${fmt.format(Date())}  $line\n") }
    }

    /** battery level and the battery's heat (the phone's own thermometer), one line */
    fun battery(why: String) {
        val i = app?.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val temp = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        note("BATTERY $why · %d%% · %.1f °C%s".format(lvl * 100 / sc.coerceAtLeast(1), temp, if (plugged) " · charging" else ""))
    }
}
