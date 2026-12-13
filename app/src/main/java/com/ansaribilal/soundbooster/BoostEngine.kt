package com.ansaribilal.soundbooster

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** What one route reported, in its own words. */
data class RouteReport(
    val name: String,
    val state: String,
    val detail: String
)

data class BoostState(
    val enabled: Boolean,
    val gainDb: Int,
    val maxGainDb: Int,
    val reports: List<RouteReport>,
    val sessionCount: Int,
    val loudnessEffectOnRom: Boolean,
    val tonePlaying: Boolean
) {
    val anyRouteActive: Boolean
        get() = reports.any { it.state == BoostEngine.ACTIVE }

    /** True when a stage took the effect and we hold it, even if nothing has proven it by ear yet. */
    val anyRouteAttached: Boolean
        get() = reports.any { it.state == BoostEngine.ATTACHED }
}

/**
 * Every route that can lift loudness on this phone, each attempted on its own so a refusal on one
 * does not take the others down with it.
 *
 * 1. The global output mix, audio session 0, which is the route GOODEV-class boosters use. On some
 *    builds the constructor succeeds and the effect is then ignored, so this route is reported as
 *    attached rather than working until the tone test proves otherwise.
 * 2. Player sessions. Players announce their session with ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
 *    and each announced session gets its own enhancer. This is the route that works where the
 *    output mix is refused.
 * 3. This app's own tone, on a session we create, the only route we can hear and prove ourselves.
 */
object BoostEngine {

    interface Listener {
        fun onBoostStateChanged()
    }

    const val ACTIVE = "Active"
    const val ATTACHED = "Attached"
    const val REFUSED = "Refused"
    const val WAITING = "Waiting"
    const val OFF = "Off"

    const val MAX_GAIN_DB = 30
    private const val MAX_SESSION_EFFECTS = 6
    private const val TONE_TOGGLE_MS = 3000L

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var cachedSettings: Settings? = null
    private var audioManager: AudioManager? = null
    private var clipPlayer: ClipPlayer? = null
    private var equalizer: Equalizer? = null
    private var dynamics: DynamicsProcessing? = null

    private var outputMix: LoudnessEnhancer? = null
    private val sessions = LinkedHashMap<Int, LoudnessEnhancer>()
    private var toneEnhancer: LoudnessEnhancer? = null
    private var toneBoostOn = false

    private var mixReport = RouteReport("System output mix", OFF, "Not tried yet.")
    private var sessionReport =
        RouteReport("Player sessions", WAITING, "No player has announced an audio session yet.")
    private var toneReport =
        RouteReport("Loud clip test", OFF, "Play the clip to hear the boost on loud material.")
    private var eqReport = RouteReport("Equaliser lift", OFF, "Not tried yet.")
    private var dynamicsReport = RouteReport("Dynamics stage", OFF, "Not tried yet.")

    private val toneToggle = object : Runnable {
        override fun run() {
            val enhancer = toneEnhancer ?: return
            toneBoostOn = !toneBoostOn
            try {
                enhancer.enabled = toneBoostOn
            } catch (t: Throwable) {
                toneReport = RouteReport("Loud clip test", REFUSED, "The phone would not switch the effect on: " + describe(t))
                notifyChanged()
                return
            }
            toneReport = if (toneBoostOn) {
                RouteReport("Loud clip test", ACTIVE, "Boost ON now: asked for +" + gain() + " dB, effect reports " + reportedGain(enhancer))
            } else {
                RouteReport("Loud clip test", WAITING, "Boost OFF now, plain tone")
            }
            notifyChanged()
            main.postDelayed(this, TONE_TOGGLE_MS)
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        appContext = app
        settings(app)
        if (audioManager == null) {
            audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        }
    }

    fun settings(context: Context): Settings {
        val existing = cachedSettings
        if (existing != null) return existing
        val created = Settings(context.applicationContext)
        cachedSettings = created
        return created
    }

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun gain(): Int = cachedSettings?.gainDb ?: Settings.DEFAULT_GAIN_DB

    fun currentState(): BoostState {
        val current = cachedSettings
        return BoostState(
            enabled = current?.enabled == true,
            gainDb = current?.gainDb ?: Settings.DEFAULT_GAIN_DB,
            maxGainDb = MAX_GAIN_DB,
            reports = listOf(mixReport, eqReport, dynamicsReport, toneReport),
            sessionCount = sessions.size,
            loudnessEffectOnRom = loudnessEffectAvailable(),
            tonePlaying = clipPlayer?.isPlaying == true
        )
    }

    fun enable(context: Context) {
        init(context)
        val current = settings(context)
        current.enabled = true
        current.everStarted = true
        current.save()
        // Never reuse an instance: an effect left behind by an earlier service run can hold the
        // engine and ignore every parameter, so every enable starts from a released state.
        releaseOutputMix()
        attachOutputMix()
        attachEqualizer()
        attachDynamics()
        applyGain()
        notifyChanged()
    }

    /** For a service restart: keep an instance only if we still control it, otherwise make a new one. */
    fun ensureAttached(context: Context) {
        init(context)
        val existing = outputMix
        val holds = existing != null && try {
            existing.hasControl()
        } catch (t: Throwable) {
            false
        }
        if (!holds) {
            releaseOutputMix()
            attachOutputMix()
            attachEqualizer()
            attachDynamics()
        }
        applyGain()
        notifyChanged()
    }

    /** Called when the task is swiped away, so no orphaned effect is left owning the engine. */
    fun onTaskRemoved(context: Context) {
        stopTone()
        releaseOutputMix()
        releaseSessions()
    }

    /**
     * Which installed apps could be holding the output-mix effect.
     *
     * Android does not tell us who owns an effect; the control callback only says whether we have
     * it. What the package manager can answer is which apps register for the effect-control
     * session broadcast, which is the set of apps on this phone that apply effects to other apps'
     * audio. If the list comes back empty, the phone will not say.
     */
    fun candidateHolders(context: Context): List<String> {
        val intent = Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
        val found = try {
            @Suppress("DEPRECATION")
            context.packageManager.queryBroadcastReceivers(intent, 0)
        } catch (t: Throwable) {
            return emptyList()
        }
        val names = ArrayList<String>()
        for (info in found) {
            val activityInfo = info.activityInfo ?: continue
            val packageName = activityInfo.packageName ?: continue
            if (packageName == context.packageName) continue
            val label = try {
                val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(appInfo).toString()
            } catch (t: Throwable) {
                packageName
            }
            if (!names.contains(label)) names.add(label)
        }
        return names
    }

    fun disable(context: Context) {
        val current = settings(context)
        current.enabled = false
        current.save()
        stopTone()
        releaseOutputMix()
        releaseSessions()
        mixReport = RouteReport("System output mix", OFF, "Boost is off.")
        sessionReport = RouteReport("Player sessions", OFF, "Boost is off.")
        toneReport = RouteReport("Loud clip test", OFF, "Play the clip to hear the boost on loud material.")
        notifyChanged()
    }

    fun toggle(context: Context) {
        if (settings(context).enabled) disable(context) else enable(context)
    }

    fun setGain(context: Context, gainDb: Int) {
        val current = settings(context)
        current.gainDb = gainDb.coerceIn(0, MAX_GAIN_DB)
        current.save()
        applyGain()
        notifyChanged()
    }

    fun stepGain(context: Context, step: Int) {
        setGain(context, gain() + step)
    }

    /** A player announced its audio session: give that session its own enhancer. */
    fun onSessionOpened(context: Context, sessionId: Int) {
        if (sessionId <= 0) return
        init(context)
        if (!settings(context).enabled) return
        if (sessions.containsKey(sessionId)) return
        try {
            val enhancer = LoudnessEnhancer(sessionId)
            enhancer.setTargetGain(gain() * 100)
            enhancer.enabled = true
            val applied = enhancer.enabled
            sessions[sessionId] = enhancer
            while (sessions.size > MAX_SESSION_EFFECTS) {
                val oldest = sessions.keys.first()
                val stale = sessions.remove(oldest)
                if (stale != null) release(stale)
            }
            sessionReport = if (applied) {
                RouteReport(
                    "Player sessions",
                    ACTIVE,
                    "Boosting " + sessions.size + " announced session" + (if (sessions.size == 1) "" else "s")
                )
            } else {
                RouteReport(
                    "Player sessions",
                    REFUSED,
                    "The phone opened the effect on session " + sessionId + " but kept it off."
                )
            }
        } catch (t: Throwable) {
            sessionReport = RouteReport(
                "Player sessions",
                REFUSED,
                "Session " + sessionId + " refused: " + describe(t)
            )
        }
        notifyChanged()
    }

    fun onSessionClosed(sessionId: Int) {
        val enhancer = sessions.remove(sessionId)
        if (enhancer != null) release(enhancer)
        val context = appContext
        if (sessions.isEmpty() && context != null && settings(context).enabled) {
            sessionReport = RouteReport(
                "Player sessions",
                WAITING,
                "Waiting for a player to announce its audio session."
            )
        }
        notifyChanged()
    }

    fun startTone(context: Context) {
        init(context)
        stopTone()
        val manager = audioManager ?: return
        val player = ClipPlayer(context.applicationContext)
        clipPlayer = player
        val session = try {
            player.start()
        } catch (t: Throwable) {
            toneReport = RouteReport("Loud clip test", REFUSED, "This app could not open its own audio track: " + describe(t))
            clipPlayer = null
            notifyChanged()
            return
        }
        try {
            val enhancer = LoudnessEnhancer(session)
            enhancer.setTargetGain(gain() * 100)
            enhancer.enabled = false
            toneEnhancer = enhancer
            toneReport = RouteReport(
                "Loud clip test",
                WAITING,
                "Playing a loud compressed clip. The boost switches on and off every " + (TONE_TOGGLE_MS / 1000) + " seconds."
            )
            toneBoostOn = false
            main.postDelayed(toneToggle, TONE_TOGGLE_MS)
        } catch (t: Throwable) {
            toneReport = RouteReport(
                "Loud clip test",
                REFUSED,
                "The phone refused the effect on this app's own session: " + describe(t)
            )
        }
        notifyChanged()
    }

    fun stopTone() {
        main.removeCallbacks(toneToggle)
        toneEnhancer?.let { release(it) }
        toneEnhancer = null
        toneBoostOn = false
        clipPlayer?.stop()
        clipPlayer = null
        if (cachedSettings?.enabled == true) {
            toneReport = RouteReport("Loud clip test", OFF, "Clip stopped. Start it again to compare.")
        }
    }

    /** Release whatever we hold and try the output mix again, for when another app was holding it. */
    fun retry(context: Context) {
        init(context)
        releaseOutputMix()
        attachOutputMix()
        attachEqualizer()
        attachDynamics()
        applyGain()
        notifyChanged()
    }

    private fun attachOutputMix() {
        val existing = outputMix
        if (existing != null) {
            // Re-check ownership rather than assuming: this path runs when the activity and the
            // service both enable, and the ownership verdict is the whole point of the card.
            val owned = try {
                existing.hasControl()
            } catch (t: Throwable) {
                true
            }
            mixReport = if (owned) {
                RouteReport(
                    "System output mix",
                    ATTACHED,
                    "We hold the effect at +" + gain() + " dB, and it reports " + reportedGain(existing) + "."
                )
            } else {
                RouteReport(
                    "System output mix",
                    REFUSED,
                    "Another app already controls the boost on the output mix, so our gain is ignored. Turn that app off (force stop it) and press Retry."
                )
            }
            return
        }
        if (!loudnessEffectAvailable()) {
            mixReport = RouteReport(
                "System output mix",
                REFUSED,
                "This ROM does not list a Loudness Enhancer effect at all."
            )
            return
        }
        try {
            val enhancer = LoudnessEnhancer(0)
            enhancer.setTargetGain(gain() * 100)
            enhancer.enabled = true
            val applied = enhancer.enabled
            val owned = try {
                enhancer.hasControl()
            } catch (t: Throwable) {
                true
            }
            enhancer.setControlStatusListener(object : AudioEffect.OnControlStatusChangeListener {
                override fun onControlStatusChange(effect: AudioEffect?, controlGranted: Boolean) {
                    if (!controlGranted) {
                        mixReport = RouteReport(
                            "System output mix",
                            REFUSED,
                            "Another app took control of the effect away from us."
                        )
                        notifyChanged()
                    }
                }
            })
            outputMix = enhancer
            mixReport = when {
                !owned -> RouteReport(
                    "System output mix",
                    REFUSED,
                    "Another app already controls the boost on the output mix, so our gain is ignored. Turn that app off (force stop it) and press Retry."
                )
                applied -> RouteReport(
                    "System output mix",
                    ATTACHED,
                    "We hold the effect at +" + gain() + " dB, and it reports " + reportedGain(enhancer) + ". Accepted is not the same as audible, so check with the test tone."
                )
                else -> RouteReport(
                    "System output mix",
                    REFUSED,
                    "Android opened the effect on the output mix but reports it disabled."
                )
            }
        } catch (t: Throwable) {
            mixReport = RouteReport("System output mix", REFUSED, "Session 0 refused: " + describe(t))
        }
    }

    private fun applyGain() {
        val millibels = gain() * 100
        outputMix?.let { setGainQuietly(it, millibels) }
        equalizer?.let { eq ->
            try {
                val range = eq.bandLevelRange
                val want = millibels.coerceIn(range[0].toInt(), range[1].toInt())
                for (band in 0 until eq.numberOfBands) {
                    eq.setBandLevel(band.toShort(), want.toShort())
                }
                eqReport = RouteReport(
                    "Equaliser lift",
                    if (eq.enabled) ATTACHED else REFUSED,
                    eq.numberOfBands.toString() + " bands at " + (want / 100.0) + " dB, band 1 reports " +
                        (eq.getBandLevel(0).toInt() / 100.0) + " dB"
                )
            } catch (t: Throwable) {
                eqReport = RouteReport("Equaliser lift", REFUSED, describe(t))
            }
        }
        dynamics?.let { dp ->
            try {
                dp.setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 1f, 0f, gain().toFloat())
                )
                dynamicsReport = RouteReport(
                    "Dynamics stage",
                    if (dp.enabled) ATTACHED else REFUSED,
                    "Limiter post gain " + gain() + " dB, enabled=" + dp.enabled
                )
            } catch (t: Throwable) {
                dynamicsReport = RouteReport("Dynamics stage", REFUSED, describe(t))
            }
        }
        for (enhancer in sessions.values) {
            setGainQuietly(enhancer, millibels)
        }
        toneEnhancer?.let { setGainQuietly(it, millibels) }
    }


    /** What the effect itself says its target gain is, in dB, so the card can show a real number. */
    private fun reportedGain(effect: LoudnessEnhancer): String {
        return try {
            String.format(java.util.Locale.US, "%.2f dB", effect.targetGain / 100.0)
        } catch (t: Throwable) {
            "unreadable"
        }
    }

    private fun setGainQuietly(effect: LoudnessEnhancer, millibels: Int) {
        try {
            effect.setTargetGain(millibels)
        } catch (t: Throwable) {
            // A gain change that fails leaves the previous gain in place.
        }
    }

    private fun releaseOutputMix() {
        outputMix?.let { release(it) }
        outputMix = null
        equalizer?.let { release(it) }
        equalizer = null
        dynamics?.let { release(it) }
        dynamics = null
    }

    /** A second stage on the same mix: a plain equaliser lift, which has no compressor to eat it. */
    private fun attachEqualizer() {
        try {
            val eq = Equalizer(0, 0)
            val range = eq.bandLevelRange
            val want = (gain() * 100).coerceIn(range[0].toInt(), range[1].toInt())
            for (band in 0 until eq.numberOfBands) {
                eq.setBandLevel(band.toShort(), want.toShort())
            }
            eq.enabled = true
            equalizer = eq
            eqReport = RouteReport(
                "Equaliser lift",
                if (eq.enabled) ATTACHED else REFUSED,
                eq.numberOfBands.toString() + " bands at " + (want / 100.0) + " dB, band 1 reports " +
                    (eq.getBandLevel(0).toInt() / 100.0) + " dB"
            )
        } catch (t: Throwable) {
            equalizer = null
            eqReport = RouteReport("Equaliser lift", REFUSED, describe(t))
        }
    }

    /** A third stage: a limiter with post gain, which adds level without an adaptive compressor. */
    private fun attachDynamics() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            dynamicsReport = RouteReport("Dynamics stage", REFUSED, "Needs Android 9 or newer.")
            return
        }
        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                false, 0,
                false, 0,
                false, 0,
                true
            ).build()
            val dp = DynamicsProcessing(0, 0, config)
            dp.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 1f, 0f, gain().toFloat())
            )
            dp.enabled = true
            dynamics = dp
            dynamicsReport = RouteReport(
                "Dynamics stage",
                if (dp.enabled) ATTACHED else REFUSED,
                "Limiter post gain " + gain() + " dB, enabled=" + dp.enabled
            )
        } catch (t: Throwable) {
            dynamics = null
            dynamicsReport = RouteReport("Dynamics stage", REFUSED, describe(t))
        }
    }

    private fun releaseSessions() {
        for (enhancer in sessions.values) {
            release(enhancer)
        }
        sessions.clear()
    }

    private fun release(effect: AudioEffect) {
        try {
            effect.enabled = false
        } catch (t: Throwable) {
            // Releasing it anyway.
        }
        try {
            effect.release()
        } catch (t: Throwable) {
            // Nothing left to do with the handle.
        }
    }

    /** Does this ROM list a Loudness Enhancer effect at all? */
    private fun loudnessEffectAvailable(): Boolean {
        return try {
            val effects = AudioEffect.queryEffects()
            effects.any { it.type == AudioEffect.EFFECT_TYPE_LOUDNESS_ENHANCER }
        } catch (t: Throwable) {
            false
        }
    }

    private fun describe(t: Throwable): String {
        val message = t.message ?: ""
        return when {
            message.contains("Error: -3") -> "the phone has no usable effect engine for it (Error: -3)"
            message.contains("Effect library not loaded", true) -> "this phone has no loudness effect library"
            message.contains("Cannot initialize", true) -> "the phone would not open it on that session"
            message.contains("no control", true) -> "another app is holding the effect"
            message.isEmpty() -> t.javaClass.simpleName
            else -> message.take(140)
        }
    }

    private fun notifyChanged() {
        main.post {
            for (listener in listeners) {
                listener.onBoostStateChanged()
            }
        }
    }
}
