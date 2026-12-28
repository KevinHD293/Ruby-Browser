package vn.tp.yue.media

import android.content.Context
import android.database.ContentObserver
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Where page audio is going right now (phone speaker, Bluetooth speaker, headphones, DAC…) and
 * the media volume, for userscripts that tune sound (Yue EQ) through `GM_audio`.
 *
 * Rule shared with Nhạc Quán: loudspeaker tuning (speaker EQ, Psycho Bass, 3D, low-volume
 * compensation) only belongs on the phone speaker or a Bluetooth speaker; headphones, DACs, car
 * and HDMI stay pure. A Bluetooth device is only treated as a speaker when Android says so
 * (BLE speaker) or the user marks it as one; unknown devices are headphones (the safe side).
 */
object YueAudioRoute {

    data class Route(
        val kind: String,
        val name: String,
        val deviceKey: String,
        val loudspeaker: Boolean,
        val userMarkedSpeaker: Boolean,
        val volume: Float
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("kind", kind)
            put("name", name)
            put("loudspeaker", loudspeaker)
            put("userMarkedSpeaker", userMarkedSpeaker)
            put("canMarkSpeaker", kind == KIND_BT_HEADPHONES || kind == KIND_BT_SPEAKER)
            put("volume", volume.toDouble())
        }
    }

    const val KIND_SPEAKER = "speaker"
    const val KIND_BT_SPEAKER = "bt_speaker"
    const val KIND_BT_HEADPHONES = "bt_headphones"
    const val KIND_HEADPHONES = "headphones"
    const val KIND_USB = "usb"
    const val KIND_HDMI = "hdmi"
    const val KIND_CAR = "car"
    const val KIND_OTHER = "other"

    private const val PREFS = "yue_audio_route"
    private const val KEY_SPEAKER_DEVICES = "speaker_devices"

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(Route) -> Unit>()
    @Volatile private var current: Route? = null
    private var started = false
    private lateinit var app: Context

    fun start(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                refresh()
                refreshSoon()
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                refresh()
                refreshSoon()
            }
        }, main)
        // Media volume changes (Settings.System is updated by AudioService on every step).
        app.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI, true,
            object : ContentObserver(main) {
                override fun onChange(selfChange: Boolean) = refreshSoon()
            }
        )
        refresh()
    }

    fun current(context: Context): Route {
        if (!started) start(context)
        return current ?: compute().also { current = it }
    }

    fun addListener(l: (Route) -> Unit) { listeners.add(l) }
    fun removeListener(l: (Route) -> Unit) { listeners.remove(l) }

    /** User says the current Bluetooth device is (or is not) a loudspeaker; remembered per device. */
    fun setCurrentIsSpeaker(context: Context, speaker: Boolean) {
        if (!started) start(context)
        val r = current ?: compute()
        if (r.deviceKey.isEmpty()) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_SPEAKER_DEVICES, emptySet()).orEmpty().toMutableSet()
        if (speaker) set.add(r.deviceKey) else set.remove(r.deviceKey)
        prefs.edit().putStringSet(KEY_SPEAKER_DEVICES, set).apply()
        refresh()
    }

    private val refreshRunnable = Runnable { refresh() }

    private fun refreshSoon() {
        main.removeCallbacks(refreshRunnable)
        // Device lists settle a moment after a connect / disconnect.
        main.postDelayed(refreshRunnable, 250)
    }

    private fun refresh() {
        val next = compute()
        val prev = current
        current = next
        if (prev == null || prev != next) {
            for (l in listeners) runCatching { l(next) }
        }
    }

    private fun compute(): Route {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return Route(KIND_SPEAKER, "", "", true, false, 1f)
        val routedType = routedOutputType(am)
        val device = activeOutput(am, routedType)
        val name = device?.productName?.toString().orEmpty().trim()
        val key = when {
            device == null -> ""
            Build.VERSION.SDK_INT >= 28 && device.address.isNotBlank() && device.address != "00:00:00:00:00:00" ->
                "${device.type}:${device.address}"
            else -> "${device.type}:$name"
        }
        val marked = key.isNotEmpty() && app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_SPEAKER_DEVICES, emptySet()).orEmpty().contains(key)
        // The routed type wins: AudioDeviceInfo lookups can miss (Bluetooth addresses are masked on
        // newer Android), but the type Android routes media to is always right.
        var kind = classify(routedType ?: device?.type)
        if (kind == KIND_BT_HEADPHONES && marked) kind = KIND_BT_SPEAKER
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val vol = (am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max).coerceIn(0f, 1f)
        return Route(
            kind = kind,
            name = if (kind == KIND_SPEAKER) "" else name,
            deviceKey = key,
            loudspeaker = kind == KIND_SPEAKER || kind == KIND_BT_SPEAKER,
            userMarkedSpeaker = marked,
            volume = (vol * 100f).toInt() / 100f
        )
    }

    /** Type of the device Android routes media to (API 33+), or null when unknown. */
    private fun routedOutputType(am: AudioManager): Int? {
        if (Build.VERSION.SDK_INT < 33) return null
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        return runCatching { am.getAudioDevicesForAttributes(attrs).firstOrNull()?.type }.getOrNull()
    }

    private fun activeOutput(am: AudioManager, routedType: Int?): AudioDeviceInfo? {
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        if (routedType != null) {
            // Same type as the routed device (product name and a stable key come from here).
            outs.firstOrNull { it.type == routedType }?.let { return it }
        }
        val priority = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* BLE_HEADSET */, 27 /* BLE_SPEAKER */,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        )
        for (t in priority) outs.firstOrNull { it.type == t }?.let { return it }
        return outs.firstOrNull()
    }

    private fun classify(type: Int?): String = when (type) {
        null, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 24 /* BUILTIN_SPEAKER_SAFE */ -> KIND_SPEAKER
        27 /* BLE_SPEAKER */ -> KIND_BT_SPEAKER
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26 /* BLE_HEADSET */,
        30 /* BLE_BROADCAST */ -> KIND_BT_HEADPHONES
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> KIND_HEADPHONES
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        AudioDeviceInfo.TYPE_DOCK -> KIND_USB
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29 /* HDMI_EARC */ -> KIND_HDMI
        AudioDeviceInfo.TYPE_BUS -> KIND_CAR
        else -> KIND_OTHER
    }
}
