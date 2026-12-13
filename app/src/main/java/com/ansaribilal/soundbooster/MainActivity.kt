package com.ansaribilal.soundbooster

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.DynamicColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider

class MainActivity : AppCompatActivity(), BoostEngine.Listener {

    private lateinit var audioManager: AudioManager
    private lateinit var gauge: BoostGauge
    private lateinit var powerSwitch: MaterialSwitch
    private lateinit var toneSwitch: MaterialSwitch
    private lateinit var gainSlider: Slider
    private lateinit var gainLabel: TextView
    private lateinit var statusTitle: TextView
    private lateinit var capability: TextView
    private lateinit var mixRow: TextView
    private lateinit var sessionRow: TextView
    private lateinit var toneRow: TextView
    private lateinit var volumeLabel: TextView
    private lateinit var footnote: TextView
    private lateinit var retryButton: MaterialButton
    private lateinit var batteryButton: MaterialButton

    private var updating = false

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        BoostEngine.init(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        gauge = findViewById(R.id.gauge)
        powerSwitch = findViewById(R.id.powerSwitch)
        toneSwitch = findViewById(R.id.toneSwitch)
        gainSlider = findViewById(R.id.gainSlider)
        gainLabel = findViewById(R.id.gainLabel)
        statusTitle = findViewById(R.id.statusTitle)
        capability = findViewById(R.id.capability)
        mixRow = findViewById(R.id.mixRow)
        sessionRow = findViewById(R.id.sessionRow)
        toneRow = findViewById(R.id.toneRow)
        volumeLabel = findViewById(R.id.volumeLabel)
        footnote = findViewById(R.id.footnote)
        retryButton = findViewById(R.id.retryButton)
        batteryButton = findViewById(R.id.batteryButton)

        powerSwitch.setOnCheckedChangeListener { _, checked ->
            if (updating) return@setOnCheckedChangeListener
            if (checked) {
                BoostService.start(this)
                BoostEngine.enable(this)
            } else {
                BoostEngine.disable(this)
                BoostService.stop(this)
            }
            refresh()
        }

        toneSwitch.setOnCheckedChangeListener { _, checked ->
            if (updating) return@setOnCheckedChangeListener
            if (checked) BoostEngine.startTone(this) else BoostEngine.stopTone()
            refresh()
        }

        gainSlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            BoostEngine.setGain(this, value.toInt())
            refresh()
        }

        findViewById<MaterialButton>(R.id.volDown).setOnClickListener { changeVolume(-1) }
        findViewById<MaterialButton>(R.id.volUp).setOnClickListener { changeVolume(1) }
        findViewById<MaterialButton>(R.id.volMax).setOnClickListener { setVolumeMax() }

        retryButton.setOnClickListener {
            BoostEngine.retry(this)
            refresh()
        }

        batteryButton.setOnClickListener { openBatterySettings() }

        askForNotificationPermission()
    }

    override fun onStart() {
        super.onStart()
        BoostEngine.addListener(this)
        refresh()
    }

    override fun onStop() {
        BoostEngine.removeListener(this)
        super.onStop()
    }

    override fun onBoostStateChanged() {
        refresh()
    }

    private fun refresh() {
        val state = BoostEngine.currentState()

        updating = true
        powerSwitch.isChecked = state.enabled
        toneSwitch.isChecked = state.tonePlaying
        updating = false

        gainSlider.value = state.gainDb.toFloat().coerceIn(gainSlider.valueFrom, gainSlider.valueTo)
        gauge.setGain(state.gainDb, state.maxGainDb, state.enabled)
        gainLabel.text = "+" + state.gainDb + " dB"

        statusTitle.text = when {
            !state.enabled -> "Boost is off"
            state.anyRouteActive -> "The boost is working"
            else -> "No route has confirmed the effect"
        }

        capability.text = if (state.loudnessEffectOnRom) {
            "This ROM lists a Loudness Enhancer effect."
        } else {
            "This ROM does not list a Loudness Enhancer effect at all."
        }

        val mix = state.reports[0]
        mixRow.text = if (mix.state == BoostEngine.REFUSED && mix.detail.contains("Another app")) {
            val candidates = BoostEngine.candidateHolders(this)
            if (candidates.isEmpty()) {
                describeRoute(mix) + "\nThis phone will not say which app it is."
            } else {
                describeRoute(mix) + "\nApps on this phone that take effects from other apps: " +
                    candidates.joinToString(", ") + "."
            }
        } else {
            describeRoute(mix)
        }
        sessionRow.text = describeRoute(state.reports[1])
        toneRow.text = describeRoute(state.reports[2])

        footnote.text = if (state.gainDb >= 8) {
            "Above +8 dB a phone speaker can distort or the effect can clip. That is your call; drop it back if it does."
        } else {
            "No root, no internet permission, no ads, no analytics."
        }

        refreshVolume()
        batteryButton.visibility = if (isIgnoringBatteryOptimizations()) View.GONE else View.VISIBLE
    }

    private fun describeRoute(report: RouteReport): String {
        return report.name + ": " + report.state + "\n" + report.detail
    }

    private fun changeVolume(delta: Int) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (current + delta).coerceIn(0, max), 0)
        } catch (t: Throwable) {
            // Some phones block programmatic volume changes while a call is active.
        }
        refreshVolume()
    }

    private fun setVolumeMax() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0)
        } catch (t: Throwable) {
            // As above.
        }
        refreshVolume()
    }

    private fun refreshVolume() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        volumeLabel.text = current.toString() + " of " + max
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        return try {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            power.isIgnoringBatteryOptimizations(packageName)
        } catch (t: Throwable) {
            true
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + packageName)
                )
            )
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (t2: Throwable) {
                // Nothing else to offer on this phone.
            }
        }
    }

    private fun askForNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            }
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 7
    }
}
