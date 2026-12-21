package vn.tp.yue.media

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * XEQ-style global audio EQ (simplified port of Velo v1.3.3 VeloAudioDsp):
 * GEQ 5/10/13/21 bands + 26 presets, applied to audio session 0 via
 * DynamicsProcessing on API 28+ with a legacy Equalizer fallback on API 24-27.
 * Engages only while the app is foreground or background media is playing.
 */
object YueAudioDsp {

    private const val TAG = "YueAudioDsp"
    private const val PREFS_NAME = "yue_audio_dsp_prefs"
    private const val KEY_STATE_JSON = "xeq_state_v1"
    private const val GAIN_LIMIT_DB = 10f

    val BANDS_5 = floatArrayOf(63f, 250f, 1000f, 4000f, 16000f)
    val BANDS_10 = floatArrayOf(31.25f, 62.5f, 141f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
    val BANDS_13 = floatArrayOf(31.25f, 62.5f, 141f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f)
    val BANDS_21 = floatArrayOf(
        31.25f, 62.5f, 141f, 250f, 400f, 500f, 630f, 800f, 1000f, 1250f,
        1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f
    )
    val LABELS_5 = arrayOf("63", "250", "1K", "4K", "16K")
    val LABELS_10 = arrayOf("31", "63", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")
    val LABELS_13 = arrayOf("31", "63", "125", "250", "400", "630", "1K", "1.6K", "2.5K", "4K", "6.3K", "10K", "16K")
    val LABELS_21 = arrayOf(
        "31", "63", "125", "250", "400", "500", "630", "800", "1K", "1.25K",
        "1.6K", "2K", "2.5K", "3.15K", "4K", "5K", "6.3K", "8K", "10K", "12.5K", "16K"
    )

    val PRESET_IDS = arrayOf(
        "vpower", "v1000", "dre", "master", "metal", "v500", "kick", "metal_xbass",
        "turbo_clarity", "turbo_xbass", "grunge", "pop_60", "pop_70", "pop_rock",
        "classic", "reggae", "dance", "fusion_pop", "prog_pop", "rnb",
        "samba", "soul", "v2000", "v250", "vol_x2", "vol_x3",
        "flat", "custom"
    )

    val PRESET_NAMES = arrayOf(
        "Vpower", "V1000", "Dre", "Master", "Metal", "V500", "Kick", "Metal xBass",
        "Turbo Clarity", "Turbo xBass", "Grunge", "Pop 60", "Pop 70", "Pop Rock",
        "Classic", "Reggae", "Dance", "Fusion Pop", "Prog Pop", "RnB",
        "Samba", "Soul", "V2000", "V250", "Volume x2", "Volume x3",
        "Phẳng 0 dB", "Tùy chỉnh"
    )

    val PRESET_TAGS = arrayOf(
        "VPWR", "V1K", "DRE", "MSTR", "METL", "V500", "KICK", "MXBS",
        "CLRT", "XBSS", "GRNG", "P60", "P70", "PRCK",
        "CLAS", "REGG", "DANC", "FPOP", "PROG", "RNB",
        "SAMB", "SOUL", "V2K", "V250", "VOL2", "VOL3",
        "FLAT", "XEQ"
    )

    private val XEQ_PRESETS_10 = arrayOf(
        floatArrayOf(5.8f, 4.2f, 1.3f, -0.3f, -0.3f, -0.6f, 0.0f, 2.1f, 2.8f, 5.8f),     // Vpower
        floatArrayOf(4.6f, 2.6f, 1.0f, -1.3f, -3.1f, -6.2f, -2.8f, -0.3f, 3.0f, 5.3f),   // V1000
        floatArrayOf(5.2f, 1.0f, -1.3f, -5.6f, -2.8f, 2.3f, 0.3f, -0.1f, 3.3f, 6.6f),    // Dre
        floatArrayOf(1.8f, 2.0f, 2.3f, 3.0f, 1.6f, 1.0f, 1.6f, 3.1f, 4.3f, 6.2f),        // Master
        floatArrayOf(2.6f, 0.0f, -0.3f, -2.1f, -2.4f, -1.3f, -0.1f, 0.6f, 2.0f, 3.0f),   // Metal
        floatArrayOf(4.6f, 2.6f, 1.8f, -1.3f, -4.3f, -1.0f, -0.3f, 1.3f, 3.0f, 5.3f),    // V500
        floatArrayOf(6.3f, 2.5f, -4.2f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.3f, 4.3f),       // Kick
        floatArrayOf(7.7f, 3.0f, -0.3f, -2.1f, -1.8f, 0.0f, -0.1f, 0.6f, 3.1f, 4.0f),    // Metal xBass
        floatArrayOf(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.5f, 3.0f, 6.5f),        // Turbo Clarity
        floatArrayOf(7.6f, 3.8f, -1.6f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f),       // Turbo xBass
        floatArrayOf(1.1f, 2.6f, 1.1f, -0.1f, -0.6f, -1.6f, -1.1f, -0.3f, 0.8f, 2.3f),   // Grunge
        floatArrayOf(1.0f, 1.0f, 1.8f, 1.1f, 0.0f, 1.0f, 4.0f, 1.6f, 1.0f, 5.0f),        // Pop 60
        floatArrayOf(0.0f, 1.6f, 0.0f, -0.8f, 0.0f, 1.3f, 2.8f, 3.3f, 4.0f, 4.6f),       // Pop 70
        floatArrayOf(1.1f, 0.6f, -0.8f, -2.4f, -1.3f, 0.0f, 0.0f, 1.3f, 1.1f, 0.6f),     // Pop Rock
        floatArrayOf(-1.3f, -2.6f, -2.4f, -1.3f, -1.1f, 0.0f, 0.8f, 2.3f, 2.6f, 2.1f),   // Classic
        floatArrayOf(1.9f, 1.4f, 0.0f, -1.9f, 0.0f, 1.8f, 2.4f, 1.3f, 1.3f, 2.4f),       // Reggae
        floatArrayOf(5.3f, 3.0f, 0.1f, -0.8f, -1.0f, 0.0f, 3.1f, 1.8f, 0.0f, 2.8f),      // Dance
        floatArrayOf(3.8f, 3.0f, 1.6f, 1.0f, 0.0f, -0.3f, -0.8f, 0.3f, 2.3f, 4.2f),      // Fusion Pop
        floatArrayOf(3.1f, 2.8f, 1.1f, -0.3f, -1.6f, -2.4f, -3.4f, -3.1f, -1.1f, 2.0f),  // Prog Pop
        floatArrayOf(3.6f, 1.0f, -1.3f, -3.0f, 0.8f, 1.1f, 2.6f, 2.8f, 4.0f, 5.3f),      // RnB
        floatArrayOf(0.0f, 0.0f, -1.0f, -2.1f, -1.0f, 0.0f, 0.0f, 1.1f, 2.0f, 3.3f),     // Samba
        floatArrayOf(1.6f, 3.1f, 3.8f, 2.6f, 0.0f, -1.8f, -0.6f, 1.6f, 4.3f, 5.6f),      // Soul
        floatArrayOf(4.6f, 3.0f, 1.8f, -0.1f, -1.6f, -3.1f, -4.0f, -1.6f, 2.0f, 5.2f),   // V2000
        floatArrayOf(4.6f, 2.0f, -2.8f, -6.4f, -3.1f, -0.3f, 1.0f, 2.0f, 3.0f, 5.3f),    // V250
        floatArrayOf(3f, 3f, 3f, 3f, 3f, 3f, 3f, 3f, 3f, 3f),                              // Volume x2
        floatArrayOf(4.8f, 4.8f, 4.8f, 4.8f, 4.8f, 4.8f, 4.8f, 4.8f, 4.8f, 4.8f),        // Volume x3
        floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),                              // Flat
        floatArrayOf(5.8f, 4.2f, 1.3f, -0.3f, -0.3f, -0.6f, 0.0f, 2.1f, 2.8f, 5.8f)       // Custom seed
    )

    // ------------------------------------------------------------------ state

    class State {
        var enabled = false
        var bandMode = 10
        var preset = "vpower"
        var gains: FloatArray = presetCurve10("vpower")

        fun copy(): State {
            val c = State()
            c.enabled = enabled
            c.bandMode = bandMode
            c.preset = preset
            c.gains = gains.copyOf()
            return c
        }

        fun toJson(): String {
            val sb = StringBuilder(256)
            sb.append('{')
            sb.append("\"e\":").append(enabled).append(',')
            sb.append("\"b\":").append(bandMode).append(',')
            sb.append("\"p\":\"").append(preset).append("\",")
            sb.append("\"g\":[")
            for (i in gains.indices) {
                if (i > 0) sb.append(',')
                sb.append(gains[i])
            }
            sb.append("]}")
            return sb.toString()
        }

        companion object {
            fun fromJson(json: String?): State {
                val st = State()
                if (json.isNullOrBlank()) return st
                try {
                    val o = JSONObject(json)
                    st.enabled = o.optBoolean("e", false)
                    st.bandMode = normalizeBandMode(o.optInt("b", 10))
                    st.preset = o.optString("p", "vpower")
                    val arr = o.optJSONArray("g")
                    val expected = freqsForBandMode(st.bandMode).size
                    if (arr != null && arr.length() == expected) {
                        val g = FloatArray(expected)
                        for (i in 0 until expected) g[i] = clampGain(arr.optDouble(i, 0.0).toFloat(), GAIN_LIMIT_DB)
                        st.gains = g
                    } else {
                        st.gains = resampleBands(presetCurve10(st.preset), BANDS_10, freqsForBandMode(st.bandMode))
                    }
                } catch (_: Exception) {
                }
                return st
            }
        }
    }

    // ------------------------------------------------------------------ curve math

    fun normalizeBandMode(mode: Int): Int = when (mode) {
        5, 13, 21 -> mode
        else -> 10
    }

    fun freqsForBandMode(mode: Int): FloatArray = when (normalizeBandMode(mode)) {
        5 -> BANDS_5
        13 -> BANDS_13
        21 -> BANDS_21
        else -> BANDS_10
    }

    fun labelsForBandMode(mode: Int): Array<String> = when (normalizeBandMode(mode)) {
        5 -> LABELS_5
        13 -> LABELS_13
        21 -> LABELS_21
        else -> LABELS_10
    }

    fun clampRange(v: Float, lo: Float, hi: Float, fallback: Float): Float {
        if (v.isNaN()) return fallback
        return max(lo, min(hi, v))
    }

    fun clampGain(v: Float, limitDb: Float = GAIN_LIMIT_DB): Float =
        max(-limitDb, min(limitDb, if (v.isNaN()) 0f else v))

    fun presetIndex(id: String): Int {
        val i = PRESET_IDS.indexOf(id)
        return if (i >= 0) i else 0
    }

    fun presetName(id: String): String = PRESET_NAMES[presetIndex(id)]

    fun presetTag(id: String): String = PRESET_TAGS[presetIndex(id)]

    fun presetCurve10(presetId: String): FloatArray =
        XEQ_PRESETS_10[presetIndex(presetId)].copyOf()

    /** XEQ logarithmic band resampling (log10(f) interpolation, 0.1 dB rounding). */
    fun resampleBands(srcGains: FloatArray, srcFreqs: FloatArray, dstFreqs: FloatArray): FloatArray {
        val dstLen = dstFreqs.size
        if (srcGains.isEmpty() || srcFreqs.size != srcGains.size) return FloatArray(dstLen)
        val srcLen = srcFreqs.size
        if (srcFreqs === dstFreqs || (srcFreqs.size == dstFreqs.size && srcFreqs.indices.all { srcFreqs[it] == dstFreqs[it] })) {
            return srcGains.copyOf(srcLen)
        }
        val out = FloatArray(dstLen)
        for (i in 0 until dstLen) {
            val f = dstFreqs[i]
            var exact = -1
            for (j in 0 until srcLen) {
                if (abs(srcFreqs[j] - f) < 0.1f) {
                    exact = j
                    break
                }
            }
            if (exact >= 0) {
                out[i] = srcGains[exact]
            } else if (f <= srcFreqs[0]) {
                out[i] = srcGains[0]
            } else if (f >= srcFreqs[srcLen - 1]) {
                out[i] = srcGains[srcLen - 1]
            } else {
                var seg = -1
                for (j in 0 until srcLen - 1) {
                    if (srcFreqs[j] < f && srcFreqs[j + 1] > f) {
                        seg = j
                        break
                    }
                }
                if (seg >= 0) {
                    val logF = log10(f.toDouble())
                    val log0 = log10(srcFreqs[seg].toDouble())
                    val log1 = log10(srcFreqs[seg + 1].toDouble())
                    val t = ((logF - log0) / (log1 - log0)).toFloat()
                    val v = srcGains[seg] + (srcGains[seg + 1] - srcGains[seg]) * t
                    out[i] = round(v * 10f) / 10f
                }
            }
        }
        return out
    }

    fun effectiveGains(st: State): FloatArray {
        val freqs = freqsForBandMode(st.bandMode)
        val raw = if (st.gains.size == freqs.size) st.gains
        else resampleBands(presetCurve10(st.preset), BANDS_10, freqs)
        val out = FloatArray(raw.size)
        for (i in raw.indices) out[i] = clampGain(raw[i], GAIN_LIMIT_DB)
        return out
    }

    fun applyPreset(st: State, presetId: String) {
        st.preset = presetId
        st.gains = resampleBands(presetCurve10(presetId), BANDS_10, freqsForBandMode(st.bandMode))
    }

    fun setBandMode(st: State, mode: Int) {
        val valid = normalizeBandMode(mode)
        if (valid == st.bandMode && st.gains.size == freqsForBandMode(valid).size) return
        val srcFreqs = freqsForBandMode(st.bandMode)
        val dstFreqs = freqsForBandMode(valid)
        st.gains = if (st.gains.size == srcFreqs.size) {
            resampleBands(st.gains, srcFreqs, dstFreqs)
        } else {
            resampleBands(presetCurve10(st.preset), BANDS_10, dstFreqs)
        }
        st.bandMode = valid
    }

    fun setGainAt(st: State, index: Int, gainDb: Float) {
        if (index < 0 || index >= st.gains.size) return
        st.gains[index] = clampGain(gainDb, GAIN_LIMIT_DB)
        st.preset = "custom"
    }

    // ------------------------------------------------------------------ runtime

    private val LOCK = Any()

    @Volatile private var appContextRef: Context? = null
    @Volatile private var cachedState: State? = null
    @Volatile private var appInForeground = false
    @Volatile private var bgMediaPlaying = false

    private var globalBackend28: Api28Backend? = null
    private var globalLegacy: LegacyBackend? = null
    private var routeWatchRegistered = false
    private var routeCallback: AudioDeviceCallback? = null

    fun shouldEngageDsp(userEnabled: Boolean, appForeground: Boolean, bgMediaActive: Boolean): Boolean =
        userEnabled && (appForeground || bgMediaActive)

    @Volatile private var stateLoaded = false

    private fun ensureStateLocked(ctx: Context): State {
        cachedState?.let { return it }
        val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val st = State.fromJson(sp.getString(KEY_STATE_JSON, null))
        cachedState = st
        if (!stateLoaded) {
            stateLoaded = true
            syncHardwareLocked(ctx, false)
        }
        return st
    }

    fun getState(ctx: Context): State {
        synchronized(LOCK) {
            appContextRef = ctx.applicationContext
            return ensureStateLocked(ctx.applicationContext).copy()
        }
    }

    fun isEnabled(ctx: Context): Boolean = getState(ctx).enabled

    fun presetDisplayName(ctx: Context, presetId: String): String {
        val i = presetIndex(presetId)
        return when (i) {
            PRESET_IDS.size - 2 -> ctx.getString(vn.tp.yue.R.string.eq_preset_flat)
            PRESET_IDS.size - 1 -> ctx.getString(vn.tp.yue.R.string.eq_preset_custom)
            else -> PRESET_NAMES[i]
        }
    }

    fun updateState(ctx: Context, next: State) {
        val app = ctx.applicationContext
        synchronized(LOCK) {
            appContextRef = app
            cachedState = next.copy()
            app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_STATE_JSON, cachedState!!.toJson()).apply()
            syncHardwareLocked(app, false)
        }
    }

    fun onForegroundChanged(ctx: Context, foreground: Boolean) {
        val app = ctx.applicationContext
        synchronized(LOCK) {
            appContextRef = app
            if (appInForeground == foreground) return
            appInForeground = foreground
            Log.w(TAG, "onForegroundChanged fg=$foreground")
            val st = ensureStateLocked(app)
            if (!st.enabled) {
                releaseAllHardwareLocked()
                return
            }
            syncHardwareLocked(app, foreground)
        }
    }

    fun setBgMediaPlaying(ctx: Context, playing: Boolean) {
        val app = ctx.applicationContext
        synchronized(LOCK) {
            appContextRef = app
            if (bgMediaPlaying == playing) return
            bgMediaPlaying = playing
            val st = ensureStateLocked(app)
            if (!st.enabled) return
            syncHardwareLocked(app, false)
        }
    }

    private fun syncHardwareLocked(ctx: Context, forceRebuild: Boolean) {
        val st = cachedState ?: return
        val engage = shouldEngageDsp(st.enabled, appInForeground, bgMediaPlaying)
        Log.w(TAG, "sync fg=$appInForeground bg=$bgMediaPlaying enabled=${st.enabled} engage=$engage")
        if (!engage) {
            releaseAllHardwareLocked()
            return
        }
        ensureRouteWatchLocked(ctx)
        val freqs = freqsForBandMode(st.bandMode)
        val effGains = effectiveGains(st)

        var globalOk = false
        if (Build.VERSION.SDK_INT >= 28) {
            if (forceRebuild) {
                globalBackend28?.release()
                globalBackend28 = null
            }
            val b = globalBackend28
            if (b == null) {
                globalBackend28 = Api28Backend.create(freqs, effGains)
            } else if (!b.update(freqs, effGains)) {
                b.release()
                globalBackend28 = Api28Backend.create(freqs, effGains)
            }
            globalOk = globalBackend28 != null
            Log.w(TAG, "sync engage=$engage backend28=${if (globalOk) "ok" else "null"}")
        }

        if (!globalOk) {
            val lb = globalLegacy
            if (lb == null) {
                globalLegacy = LegacyBackend.create()
            }
            globalLegacy?.update(freqs, effGains)
            Log.w(TAG, "sync legacy=${if (globalLegacy != null) "ok" else "null"}")
        } else {
            globalLegacy?.release()
            globalLegacy = null
        }
    }

    private fun ensureRouteWatchLocked(ctx: Context) {
        if (routeWatchRegistered) return
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            routeCallback = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    synchronized(LOCK) { appContextRef?.let { syncHardwareLocked(it, true) } }
                }
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    synchronized(LOCK) { appContextRef?.let { syncHardwareLocked(it, true) } }
                }
            }
            am.registerAudioDeviceCallback(routeCallback, Handler(Looper.getMainLooper()))
            routeWatchRegistered = true
        } catch (_: RuntimeException) {
        }
    }

    private fun releaseAllHardwareLocked() {
        globalBackend28?.release()
        globalBackend28 = null
        globalLegacy?.release()
        globalLegacy = null
    }

    // ------------------------------------------------------------------ API 28+ backend

    private class Api28Backend private constructor() {
        private var dp: DynamicsProcessing? = null
        private var preEq: DynamicsProcessing.Eq? = null
        private var neutralizedLegacy: Array<AudioEffect?>? = null
        private var gridFreqs: FloatArray = FloatArray(0)

        fun update(freqs: FloatArray, effGains: FloatArray): Boolean {
            val effect = dp ?: return false
            if (!effect.hasControl()) return false
            if (!Arrays.equals(gridFreqs, freqs)) return false
            return try {
                applyEqBandsLive(effGains)
                true
            } catch (_: RuntimeException) {
                false
            }
        }

        private fun applyEqBandsLive(effGains: FloatArray) {
            val effect = dp ?: return
            val eq = preEq ?: return
            for (i in gridFreqs.indices) {
                val band = DynamicsProcessing.EqBand(true, gridFreqs[i], effGains[i])
                eq.setBand(i, band)
                effect.setPreEqBandAllChannelsTo(i, band)
            }
        }

        fun release() {
            neutralizedLegacy?.forEach { safeRelease(it) }
            neutralizedLegacy = null
            safeRelease(dp)
            dp = null
            preEq = null
        }

        companion object {
            fun create(freqs: FloatArray, effGains: FloatArray): Api28Backend? {
                val bandCount = freqs.size
                return try {
                    val cfg = DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2,
                        true, bandCount, true,
                        3,
                        false, bandCount, true
                    ).build()
                    val effect = DynamicsProcessing(Int.MAX_VALUE, 0, cfg)
                    effect.setEnabled(false)
                    if (!effect.hasControl()) {
                        Log.w(TAG, "DynamicsProcessing hasControl=false")
                        safeRelease(effect)
                        return null
                    }
                    val out = Api28Backend()
                    out.dp = effect
                    out.gridFreqs = freqs.copyOf()
                    out.preEq = DynamicsProcessing.Eq(true, true, bandCount)

                    out.applyEqStages(effGains)
                    out.applyDisabledStages()
                    out.applyInputGainZero()

                    if (effect.setEnabled(true) != DynamicsProcessing.SUCCESS) {
                        Log.w(TAG, "DynamicsProcessing setEnabled failed")
                        out.release()
                        return null
                    }
                    out.neutralizeConflictingLegacy()
                    out
                } catch (e: RuntimeException) {
                    Log.w(TAG, "DynamicsProcessing create failed", e)
                    null
                }
            }

            private fun Api28Backend.applyEqStages(effGains: FloatArray) {
                val effect = dp ?: return
                val eq = preEq ?: return
                for (i in gridFreqs.indices) {
                    val band = DynamicsProcessing.EqBand(true, gridFreqs[i], effGains[i])
                    eq.setBand(i, band)
                    effect.setPreEqBandAllChannelsTo(i, band)
                }
                eq.setEnabled(true)
                effect.setPreEqAllChannelsTo(eq)
            }

            /** MBC + Limiter parked disabled so the HAL never processes them. */
            private fun Api28Backend.applyDisabledStages() {
                val effect = dp ?: return
                try {
                    val mbc = DynamicsProcessing.Mbc(true, true, 3)
                    for (i in 0 until 3) {
                        val band = mbc.getBand(i)
                        band.setEnabled(false)
                        band.setThreshold(0f)
                        band.setPreGain(0f)
                        band.setPostGain(0f)
                    }
                    mbc.setEnabled(false)
                    effect.setMbcAllChannelsTo(mbc)
                } catch (_: RuntimeException) {
                }
                try {
                    val limiter = DynamicsProcessing.Limiter(true, false, 0, 30f, 300f, 3f, 0f, 0f)
                    limiter.setEnabled(false)
                    effect.setLimiterAllChannelsTo(limiter)
                } catch (_: RuntimeException) {
                }
            }

            private fun Api28Backend.applyInputGainZero() {
                val effect = dp ?: return
                try {
                    effect.setInputGainbyChannel(0, 0f)
                    effect.setInputGainbyChannel(1, 0f)
                } catch (_: RuntimeException) {
                }
            }

            /** Holds legacy effects disabled while XEQ pipeline is active. */
            private fun Api28Backend.neutralizeConflictingLegacy() {
                val arr = arrayOfNulls<AudioEffect>(4)
                try {
                    val eq = Equalizer(Int.MAX_VALUE, 0)
                    if (eq.hasControl()) {
                        val bands = eq.numberOfBands
                        for (b in 0 until bands) eq.setBandLevel(b.toShort(), 0.toShort())
                        eq.setEnabled(false)
                        arr[0] = eq
                    } else safeRelease(eq)
                } catch (_: RuntimeException) {
                }
                try {
                    val bb = BassBoost(Int.MAX_VALUE, 0)
                    if (bb.hasControl()) {
                        bb.setStrength(0.toShort())
                        bb.setEnabled(false)
                        arr[1] = bb
                    } else safeRelease(bb)
                } catch (_: RuntimeException) {
                }
                try {
                    val virt = Virtualizer(Int.MAX_VALUE, 0)
                    if (virt.hasControl()) {
                        virt.setStrength(0.toShort())
                        virt.setEnabled(false)
                        arr[2] = virt
                    } else safeRelease(virt)
                } catch (_: RuntimeException) {
                }
                try {
                    val le = LoudnessEnhancer(0)
                    if (le.hasControl()) {
                        le.setTargetGain(0)
                        le.setEnabled(false)
                        arr[3] = le
                    } else safeRelease(le)
                } catch (_: RuntimeException) {
                }
                neutralizedLegacy = arr
            }

            private fun safeRelease(eff: AudioEffect?) {
                if (eff == null) return
                try { eff.setEnabled(false) } catch (_: RuntimeException) {}
                try { eff.release() } catch (_: RuntimeException) {}
            }
        }
    }

    // ------------------------------------------------------------------ API 24-27 fallback

    private class LegacyBackend private constructor() {
        private var eq: Equalizer? = null

        fun update(freqs: FloatArray, effGains: FloatArray) {
            val effect = eq ?: return
            try {
                val bands = effect.numberOfBands
                val range = effect.bandLevelRange
                val minMb = if (range != null && range.size >= 2) range[0] else -1500
                val maxMb = if (range != null && range.size >= 2) range[1] else 1500
                val sampled = resampleBands(effGains, freqs, extractCenterFreqs(effect, bands))
                for (b in 0 until bands) {
                    val mb = max(minMb.toInt(), min(maxMb.toInt(), round(sampled[b] * 1.65f * 100f).toInt()))
                    effect.setBandLevel(b.toShort(), mb.toShort())
                }
            } catch (_: RuntimeException) {
            }
        }

        fun release() {
            val effect = eq
            eq = null
            if (effect != null) {
                try { effect.setEnabled(false) } catch (_: RuntimeException) {}
                try { effect.release() } catch (_: RuntimeException) {}
            }
        }

        companion object {
            fun create(): LegacyBackend? {
                return try {
                    val effect = Equalizer(Int.MAX_VALUE, 0)
                    effect.setEnabled(true)
                    LegacyBackend().also { it.eq = effect }
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Legacy Equalizer create failed", e)
                    null
                }
            }

            private fun extractCenterFreqs(eq: Equalizer, bands: Short): FloatArray {
                val out = FloatArray(bands.toInt())
                for (b in 0 until bands) {
                    out[b] = try {
                        max(20f, eq.getCenterFreq(b.toShort()).toFloat() / 1000f)
                    } catch (_: RuntimeException) {
                        1000f
                    }
                }
                return out
            }
        }
    }
}
