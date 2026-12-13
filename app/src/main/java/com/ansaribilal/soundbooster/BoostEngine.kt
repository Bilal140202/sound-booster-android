package com.ansaribilal.soundbooster

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** How the boost is currently being applied, if at all. */
enum class Route {
    OFF,
    OUTPUT_MIX,
    OUTPUT_MIX_EQUALISER,
    PLAYER_SESSIONS,
    REFUSED
}

data class BoostState(
    val enabled: Boolean,
    val gainDb: Int,
    val maxGainDb: Int,
    val route: Route,
    val detail: String,
    val sessionCount: Int
) {
    val deviceAccepted: Boolean
        get() = route == Route.OUTPUT_MIX || route == Route.OUTPUT_MIX_EQUALISER
}

/**
 * The whole audio side of the app.
 *
 * Android exposes its loudness effect on the global output mix as audio session 0, which is the
 * route Volume Booster GOODEV uses: no root, no rewriting of other apps' audio, just the
 * platform's own effect. Plenty of phones and ROMs refuse that session, so every attach is
 * attempted in its own try block, the platform's own words are kept for the screen, and the
 * equaliser on the same mix is tried second. Where the mix itself is refused, the service listens
 * for players that announce their audio session and boosts those sessions individually instead.
 */
object BoostEngine {

    interface Listener {
        fun onBoostStateChanged()
    }

    const val MAX_GAIN_DB = 12
    private const val MAX_SESSION_EFFECTS = 4

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    private var cachedSettings: Settings? = null

    private var outputMix: LoudnessEnhancer? = null
    private var outputMixEqualiser: Equalizer? = null
    private val sessionEnhancers = LinkedHashMap<Int, LoudnessEnhancer>()

    private var route: Route = Route.OFF
    private var detail: String = "Off"

    fun init(context: Context) {
        settings(context)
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

    fun currentState(): BoostState {
        val current = cachedSettings
        val enabled = current?.enabled == true
        return BoostState(
            enabled = enabled,
            gainDb = current?.gainDb ?: Settings.DEFAULT_GAIN_DB,
            maxGainDb = MAX_GAIN_DB,
            route = if (enabled) route else Route.OFF,
            detail = if (enabled) detail else "Off",
            sessionCount = sessionEnhancers.size
        )
    }

    /** Turn the boost on: attach to the output mix, or fall back to announced player sessions. */
    fun enable(context: Context) {
        val current = settings(context)
        current.enabled = true
        current.everStarted = true
        current.save()
        attachOutputMix(current)
        notifyChanged()
    }

    fun disable(context: Context) {
        val current = settings(context)
        current.enabled = false
        current.save()
        releaseAll()
        route = Route.OFF
        detail = "Off"
        notifyChanged()
    }

    fun toggle(context: Context) {
        if (settings(context).enabled) disable(context) else enable(context)
    }

    fun setGain(context: Context, gainDb: Int) {
        val current = settings(context)
        current.gainDb = gainDb.coerceIn(0, MAX_GAIN_DB)
        current.save()
        applyGain(current.gainDb)
        notifyChanged()
    }

    fun stepGain(context: Context, step: Int) {
        setGain(context, settings(context).gainDb + step)
    }

    /** A player announced its audio session: boost that session when the mix is not available. */
    fun onSessionOpened(context: Context, sessionId: Int) {
        if (sessionId <= 0) return
        val current = settings(context)
        if (!current.enabled) return
        if (sessionEnhancers.containsKey(sessionId)) return
        if (outputMix != null || outputMixEqualiser != null) return
        try {
            val enhancer = LoudnessEnhancer(sessionId)
            enhancer.setTargetGain(current.gainDb * 100)
            enhancer.enabled = true
            sessionEnhancers[sessionId] = enhancer
            while (sessionEnhancers.size > MAX_SESSION_EFFECTS) {
                val oldest = sessionEnhancers.keys.first()
                val stale = sessionEnhancers.remove(oldest)
                if (stale != null) release(stale)
            }
            route = Route.PLAYER_SESSIONS
            detail = "Boosting the players that announce their audio session."
        } catch (t: Throwable) {
            // One player that refuses its session is one player this phone will not let us boost.
        }
        notifyChanged()
    }

    fun onSessionClosed(sessionId: Int) {
        val enhancer = sessionEnhancers.remove(sessionId)
        if (enhancer != null) release(enhancer)
        if (sessionEnhancers.isEmpty() && route == Route.PLAYER_SESSIONS) {
            route = Route.REFUSED
            detail = "Waiting for a player to announce its audio session."
        }
        notifyChanged()
    }

    private fun attachOutputMix(current: Settings) {
        if (outputMix != null || outputMixEqualiser != null) {
            applyGain(current.gainDb)
            return
        }
        try {
            val enhancer = LoudnessEnhancer(0)
            enhancer.setTargetGain(current.gainDb * 100)
            enhancer.enabled = true
            outputMix = enhancer
            route = Route.OUTPUT_MIX
            detail = "This phone accepted the boost on its output mix."
            return
        } catch (t: Throwable) {
            detail = "The loudness effect was refused: " + describe(t)
        }

        try {
            val equaliser = Equalizer(0, 0)
            val range = equaliser.bandLevelRange
            val top = range[1]
            for (band in 0 until equaliser.numberOfBands) {
                equaliser.setBandLevel(band.toShort(), top)
            }
            equaliser.enabled = true
            outputMixEqualiser = equaliser
            route = Route.OUTPUT_MIX_EQUALISER
            detail = "The loudness effect was refused, so every equaliser band is lifted instead."
            return
        } catch (t: Throwable) {
            detail = detail + ". The equaliser was refused too: " + describe(t)
        }

        route = Route.REFUSED
        detail = detail + ". Listening for players that announce their audio session instead."
    }

    private fun applyGain(gainDb: Int) {
        val millibels = gainDb * 100
        outputMix?.let { enhancer ->
            try {
                enhancer.setTargetGain(millibels)
            } catch (t: Throwable) {
                // Keep it attached; a gain change that fails leaves the previous gain in place.
            }
        }
        for (enhancer in sessionEnhancers.values) {
            try {
                enhancer.setTargetGain(millibels)
            } catch (t: Throwable) {
                // As above.
            }
        }
    }

    private fun releaseAll() {
        outputMix?.let { release(it) }
        outputMix = null
        outputMixEqualiser?.let { release(it) }
        outputMixEqualiser = null
        for (enhancer in sessionEnhancers.values) {
            release(enhancer)
        }
        sessionEnhancers.clear()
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

    private fun describe(t: Throwable): String {
        val message = t.message ?: ""
        return when {
            message.contains("Error: -3") -> "the phone has no usable effect engine for it"
            message.contains("Effect library not loaded", true) -> "this phone has no loudness effect"
            message.contains("Cannot initialize", true) -> "the phone would not open it on the output mix"
            message.contains("no control", true) -> "another app is holding the effect"
            message.isEmpty() -> t.javaClass.simpleName
            else -> message.take(120)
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
