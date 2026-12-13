package com.ansaribilal.soundbooster

import android.content.Context
import android.content.SharedPreferences

/** What the user set, remembered across launches and reboots. */
class Settings(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("volume_booster_v1", Context.MODE_PRIVATE)

    var enabled: Boolean = sp.getBoolean("enabled", false)
    var gainDb: Int = sp.getInt("gain_db", DEFAULT_GAIN_DB)
    var everStarted: Boolean = sp.getBoolean("ever_started", false)

    fun save() {
        sp.edit()
            .putBoolean("enabled", enabled)
            .putInt("gain_db", gainDb)
            .putBoolean("ever_started", everStarted)
            .apply()
    }

    companion object {
        const val DEFAULT_GAIN_DB = 6
    }
}
