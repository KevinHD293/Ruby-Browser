package vn.tp.yue.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Local weather fetcher & 20-minute cache for A Yue Smart Brief.
 * Uses Android LocationManager + Geocoder when location permission is granted,
 * with IP geolocation (geojs.io) + Open-Meteo and wttr.in fallback.
 */
object YueWeatherHelper {

    private const val PREF_NAME = "yue_ai_weather_cache"
    private const val K_CITY = "city"
    private const val K_TEMP_C = "temp_c"
    private const val K_FEELS_C = "feels_c"
    private const val K_HUMIDITY = "humidity"
    private const val K_MIN_C = "min_c"
    private const val K_MAX_C = "max_c"
    private const val K_RAIN_PCT = "rain_pct"
    private const val K_WMO = "wmo"
    private const val K_DESC_CUSTOM = "desc_custom"
    private const val K_UPDATED_MS = "updated_ms"
    private const val K_USED_GPS = "used_gps"
    private const val K_LAT = "lat"
    private const val K_LON = "lon"
    private const val K_LOC_PROMPTED = "loc_prompted"

    private const val CACHE_TTL_MS = 20 * 60 * 1000L
    private const val LOCATION_STALE_MS = 15 * 60 * 1000L
    private const val CONNECT_TIMEOUT_MS = 3500
    private const val READ_TIMEOUT_MS = 4500

    data class WeatherBrief(
        val city: String,
        val tempC: Int,
        val feelsC: Int,
        val humidity: Int,
        val minC: Int,
        val maxC: Int,
        val rainChancePct: Int,
        val wmoCode: Int,
        val customDesc: String,
        val updatedMs: Long,
        val usedDeviceLocation: Boolean = false,
        val latitude: Double = Double.NaN,
        val longitude: Double = Double.NaN
    ) {
        fun conditionText(isVi: Boolean): String =
            if (customDesc.isNotBlank()) customDesc else describeWmoLocalized(wmoCode, isVi)

        fun promptLine(): String {
            val cond = conditionText(true)
            val loc = city.ifBlank { "khu vực hiện tại" }
            val source = if (usedDeviceLocation) "GPS/thiết bị" else "ước lượng IP"
            val coords = if (!latitude.isNaN() && !longitude.isNaN()) {
                String.format(Locale.US, " (%.4f, %.4f)", latitude, longitude)
            } else ""
            val range = if (maxC > minC) ", ngày $minC-$maxC\u00B0C" else ""
            val rain = if (rainChancePct > 0) ", khả năng mưa $rainChancePct%" else ""
            return "Vị trí hiện tại ($source): $loc$coords. Thời tiết: ${tempC}\u00B0C (cảm giác ${feelsC}\u00B0C), $cond, ẩm $humidity%$range$rain."
        }
    }

    fun hasLocationPermission(ctx: Context): Boolean {
        val coarse = ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    fun isLocationServiceEnabled(ctx: Context): Boolean {
        val lm = ctx.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        }.getOrDefault(false)
    }

    fun wasLocationPrompted(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(K_LOC_PROMPTED, false)

    fun markLocationPrompted(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(K_LOC_PROMPTED, true).apply()
    }

    fun getCachedBrief(ctx: Context): WeatherBrief? {
        val p = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val ts = p.getLong(K_UPDATED_MS, 0L)
        if (ts <= 0L) return null
        return WeatherBrief(
            city = p.getString(K_CITY, "") ?: "",
            tempC = p.getInt(K_TEMP_C, 0),
            feelsC = p.getInt(K_FEELS_C, 0),
            humidity = p.getInt(K_HUMIDITY, 0),
            minC = p.getInt(K_MIN_C, 0),
            maxC = p.getInt(K_MAX_C, 0),
            rainChancePct = p.getInt(K_RAIN_PCT, 0),
            wmoCode = p.getInt(K_WMO, -1),
            customDesc = p.getString(K_DESC_CUSTOM, "") ?: "",
            updatedMs = ts,
            usedDeviceLocation = p.getBoolean(K_USED_GPS, false),
            latitude = p.getString(K_LAT, null)?.toDoubleOrNull() ?: Double.NaN,
            longitude = p.getString(K_LON, null)?.toDoubleOrNull() ?: Double.NaN
        )
    }

    fun isFresh(brief: WeatherBrief?): Boolean =
        brief != null && (System.currentTimeMillis() - brief.updatedMs) < CACHE_TTL_MS

    fun refreshIfStale(ctx: Context, forceRefresh: Boolean = false): WeatherBrief? {
        val cached = getCachedBrief(ctx)
        val hasPerm = hasLocationPermission(ctx)
        val svcEnabled = isLocationServiceEnabled(ctx)
        if (!forceRefresh &&
            isFresh(cached) &&
            cached!!.city.isNotBlank() &&
            (!hasPerm || !svcEnabled || cached.usedDeviceLocation)
        ) {
            return cached
        }
        val deviceWeather = resolveDeviceCoordinates(ctx)?.let { (lat, lon, city) ->
            fetchOpenMeteoForCoords(lat, lon, city, usedDeviceLocation = true)
        }
        val fetched = deviceWeather ?: fetchFromOpenMeteoByIp() ?: fetchFromWttr()
        if (fetched != null) {
            saveCache(ctx, fetched)
            return fetched
        }
        return cached
    }

    private fun saveCache(ctx: Context, b: WeatherBrief) {
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString(K_CITY, b.city)
            .putInt(K_TEMP_C, b.tempC)
            .putInt(K_FEELS_C, b.feelsC)
            .putInt(K_HUMIDITY, b.humidity)
            .putInt(K_MIN_C, b.minC)
            .putInt(K_MAX_C, b.maxC)
            .putInt(K_RAIN_PCT, b.rainChancePct)
            .putInt(K_WMO, b.wmoCode)
            .putString(K_DESC_CUSTOM, b.customDesc)
            .putLong(K_UPDATED_MS, b.updatedMs)
            .putBoolean(K_USED_GPS, b.usedDeviceLocation)
            .putString(K_LAT, if (b.latitude.isNaN()) "" else b.latitude.toString())
            .putString(K_LON, if (b.longitude.isNaN()) "" else b.longitude.toString())
            .apply()
    }

    @SuppressLint("MissingPermission")
    private fun resolveDeviceCoordinates(ctx: Context): Triple<Double, Double, String>? {
        if (!hasLocationPermission(ctx)) return null
        val lm = ctx.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val cachedProviders = buildList {
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        var lastBest: Location? = null
        for (p in cachedProviders) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (lastBest == null || loc.time > lastBest.time) {
                lastBest = loc
            }
        }
        val isStaleFix = lastBest == null || (System.currentTimeMillis() - lastBest.time) > LOCATION_STALE_MS
        var liveLoc: Location? = null
        if (isStaleFix && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val activeProviders = buildList {
                add(LocationManager.NETWORK_PROVIDER)
                add(LocationManager.GPS_PROVIDER)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            }.filter { p ->
                runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)
            }
            if (activeProviders.isNotEmpty()) {
                val locRef = AtomicReference<Location?>(null)
                val remaining = AtomicInteger(activeProviders.size)
                val latch = CountDownLatch(1)
                val signals = ArrayList<CancellationSignal>(activeProviders.size)
                for (p in activeProviders) {
                    val cancel = CancellationSignal()
                    signals.add(cancel)
                    val started = runCatching {
                        lm.getCurrentLocation(p, cancel, ctx.mainExecutor) { loc ->
                            if (loc != null && locRef.compareAndSet(null, loc)) {
                                for (s in signals) {
                                    if (s !== cancel) runCatching { s.cancel() }
                                }
                                latch.countDown()
                            } else if (remaining.decrementAndGet() <= 0) {
                                latch.countDown()
                            }
                        }
                        true
                    }.getOrDefault(false)
                    if (!started && remaining.decrementAndGet() <= 0) {
                        latch.countDown()
                    }
                }
                runCatching { latch.await(6000L, TimeUnit.MILLISECONDS) }
                for (s in signals) runCatching { s.cancel() }
                liveLoc = locRef.get()
            }
        }
        val loc = liveLoc ?: lastBest ?: return null
        val city = reverseGeocodeCity(ctx, loc.latitude, loc.longitude)
        return Triple(loc.latitude, loc.longitude, city)
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodeCity(ctx: Context, lat: Double, lon: Double): String {
        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val cjkRe = Regex("[\\u4E00-\\u9FFF]")
        var geoCity = ""
        if (Geocoder.isPresent()) {
            val geocoder = Geocoder(ctx.applicationContext, Locale.getDefault())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val cityRef = AtomicReference("")
                val latch = CountDownLatch(1)
                runCatching {
                    geocoder.getFromLocation(lat, lon, 1) { addrs ->
                        val a = addrs.firstOrNull()
                        cityRef.set(a?.subAdminArea ?: a?.locality ?: a?.adminArea ?: "")
                        latch.countDown()
                    }
                    latch.await(1500L, TimeUnit.MILLISECONDS)
                }
                geoCity = cityRef.get().trim()
            } else {
                geoCity = runCatching {
                    val a = geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
                    (a?.subAdminArea ?: a?.locality ?: a?.adminArea ?: "").trim()
                }.getOrDefault("")
            }
        }
        if (geoCity.isNotBlank() && (!isVi || !cjkRe.containsMatchIn(geoCity))) {
            return geoCity
        }
        // Fallback (essential on China ROMs without GMS Geocoder): BigDataCloud keyless reverse geocode
        val lang = if (isVi) "vi" else "en"
        val url = String.format(
            Locale.US,
            "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.5f&longitude=%.5f&localityLanguage=%s",
            lat,
            lon,
            lang
        )
        val bdcRaw = httpGet(url)
        val bdc = if (!bdcRaw.isNullOrBlank()) runCatching { JSONObject(bdcRaw) }.getOrNull() else null
        if (bdc != null) {
            val locality = bdc.optString("locality").trim()
            val city = bdc.optString("city").trim()
            val sub = bdc.optString("principalSubdivision").trim()
            val formatted = if (
                locality.isNotBlank() &&
                city.isNotBlank() &&
                !locality.equals(city, ignoreCase = true) &&
                !city.contains(locality, ignoreCase = true) &&
                !locality.contains(city, ignoreCase = true)
            ) {
                "$locality, $city"
            } else {
                city.ifBlank { sub }.ifBlank { locality }
            }
            if (formatted.isNotBlank()) return formatted
        }
        return geoCity
    }

    private fun fetchFromOpenMeteoByIp(): WeatherBrief? {
        val geoRaw = httpGet("https://get.geojs.io/v1/ip/geo.json") ?: return null
        val geo = runCatching { JSONObject(geoRaw) }.getOrNull() ?: return null
        val lat = geo.optString("latitude").toDoubleOrNull() ?: return null
        val lon = geo.optString("longitude").toDoubleOrNull() ?: return null
        val city = geo.optString("city").ifBlank { geo.optString("region") }.trim()
        return fetchOpenMeteoForCoords(lat, lon, city, usedDeviceLocation = false)
    }

    private fun fetchOpenMeteoForCoords(
        lat: Double,
        lon: Double,
        city: String,
        usedDeviceLocation: Boolean
    ): WeatherBrief? {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=1",
            lat,
            lon
        )
        val wxRaw = httpGet(url) ?: return null
        val wx = runCatching { JSONObject(wxRaw) }.getOrNull() ?: return null
        val cur = wx.optJSONObject("current") ?: return null
        val daily = wx.optJSONObject("daily")
        val tempC = Math.round(cur.optDouble("temperature_2m", 0.0)).toInt()
        val feelsC = Math.round(cur.optDouble("apparent_temperature", tempC.toDouble())).toInt()
        val humidity = cur.optInt("relative_humidity_2m", 0)
        val wmo = cur.optInt("weather_code", 0)
        val minC = Math.round(daily?.optJSONArray("temperature_2m_min")?.optDouble(0, tempC.toDouble()) ?: tempC.toDouble()).toInt()
        val maxC = Math.round(daily?.optJSONArray("temperature_2m_max")?.optDouble(0, tempC.toDouble()) ?: tempC.toDouble()).toInt()
        val rainPct = daily?.optJSONArray("precipitation_probability_max")?.optInt(0, 0) ?: 0
        return WeatherBrief(
            city = city,
            tempC = tempC,
            feelsC = feelsC,
            humidity = humidity,
            minC = minC,
            maxC = maxC,
            rainChancePct = rainPct,
            wmoCode = wmo,
            customDesc = "",
            updatedMs = System.currentTimeMillis(),
            usedDeviceLocation = usedDeviceLocation,
            latitude = lat,
            longitude = lon
        )
    }

    /** Current conditions for a named place, or null when it cannot be found. */
    fun weatherForPlace(place: String): WeatherBrief? {
        val lang = if (Locale.getDefault().language.equals("vi", ignoreCase = true)) "vi" else "en"
        val raw = httpGet("https://geocoding-api.open-meteo.com/v1/search?count=1&language=$lang&name=${Uri.encode(place)}") ?: return null
        val hit = runCatching { JSONObject(raw).optJSONArray("results")?.optJSONObject(0) }.getOrNull() ?: return null
        val label = listOf(hit.optString("name"), hit.optString("country")).filter { it.isNotBlank() }.joinToString(", ")
        return fetchOpenMeteoForCoords(hit.optDouble("latitude"), hit.optDouble("longitude"), label, usedDeviceLocation = false)
    }

    /** Seven local days starting today: date, min/max, rain chance and condition. */
    fun dailyForecast(lat: Double, lon: Double, isVi: Boolean): JSONArray? {
        val raw = httpGet(
            String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=7",
                lat, lon
            )
        ) ?: return null
        val d = runCatching { JSONObject(raw).optJSONObject("daily") }.getOrNull() ?: return null
        val dates = d.optJSONArray("time") ?: return null
        val out = JSONArray()
        for (i in 0 until dates.length()) {
            val wmo = d.optJSONArray("weather_code")?.optInt(i, -1) ?: -1
            out.put(
                JSONObject().put("date", dates.optString(i))
                    .put("min_c", Math.round(d.optJSONArray("temperature_2m_min")?.optDouble(i, 0.0) ?: 0.0))
                    .put("max_c", Math.round(d.optJSONArray("temperature_2m_max")?.optDouble(i, 0.0) ?: 0.0))
                    .put("rain_pct", d.optJSONArray("precipitation_probability_max")?.optInt(i, 0) ?: 0)
                    .put("wmo", wmo)
                    .put("condition", describeWmoLocalized(wmo, isVi))
            )
        }
        return out
    }

    private fun fetchFromWttr(): WeatherBrief? {
        val raw = httpGet("https://wttr.in/?format=j1&lang=vi") ?: return null
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val cur = root.optJSONArray("current_condition")?.optJSONObject(0) ?: return null
        val area = root.optJSONArray("nearest_area")?.optJSONObject(0)
        val city = area?.optJSONArray("areaName")?.optJSONObject(0)?.optString("value").orEmpty().trim()
        val descVi = cur.optJSONArray("lang_vi")?.optJSONObject(0)?.optString("value").orEmpty().trim()
        val descEn = cur.optJSONArray("weatherDesc")?.optJSONObject(0)?.optString("value").orEmpty().trim()
        val tempC = cur.optString("temp_C").toIntOrNull() ?: return null
        val feelsC = cur.optString("FeelsLikeC").toIntOrNull() ?: tempC
        val humidity = cur.optString("humidity").toIntOrNull() ?: 0
        val weather = root.optJSONArray("weather")?.optJSONObject(0)
        val minC = weather?.optString("mintempC")?.toIntOrNull() ?: tempC
        val maxC = weather?.optString("maxtempC")?.toIntOrNull() ?: tempC
        return WeatherBrief(
            city = city,
            tempC = tempC,
            feelsC = feelsC,
            humidity = humidity,
            minC = minC,
            maxC = maxC,
            rainChancePct = 0,
            wmoCode = -1,
            customDesc = descVi.ifBlank { descEn },
            updatedMs = System.currentTimeMillis(),
            usedDeviceLocation = false
        )
    }

    private fun httpGet(url: String): String? {
        if (YueNative.ensureLoaded() && YueNative.nativeIsLoopbackOrPrivate(url)) return null
        var conn: HttpURLConnection? = null
        return runCatching {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "YueBrowser/1.0")
            }
            if (conn!!.responseCode !in 200..299) return@runCatching null
            conn!!.inputStream.bufferedReader().use { it.readText() }
        }.getOrNull().also { conn?.disconnect() }
    }

    fun formatConditionForPill(brief: WeatherBrief, isVi: Boolean): String {
        val cond = if (brief.customDesc.isNotBlank()) brief.customDesc else describeWmoLocalized(brief.wmoCode, isVi)
        val loc = if (brief.city.isNotBlank()) " - ${brief.city}" else ""
        return if (isVi) {
            "${brief.tempC}\u00B0C \u2022 $cond \u2022 Độ ẩm ${brief.humidity}%$loc"
        } else {
            "${brief.tempC}\u00B0C \u2022 $cond \u2022 ${brief.humidity}% RH$loc"
        }
    }

    private fun describeWmoLocalized(code: Int, isVi: Boolean): String = when (code) {
        0 -> if (isVi) "Trời quang" else "Clear sky"
        1, 2 -> if (isVi) "Ít mây" else "Partly cloudy"
        3 -> if (isVi) "Nhiều mây" else "Overcast"
        45, 48 -> if (isVi) "Có sương mù" else "Foggy"
        51, 53, 55, 56, 57 -> if (isVi) "Mưa phùn nhẹ" else "Drizzle"
        61, 63, 80, 81 -> if (isVi) "Mưa rào nhẹ" else "Light rain"
        65, 66, 67, 82 -> if (isVi) "Mưa to" else "Heavy rain"
        71, 73, 75, 77, 85, 86 -> if (isVi) "Có tuyết" else "Snow"
        95, 96, 99 -> if (isVi) "Có dông" else "Thunderstorm"
        else -> if (isVi) "Ổn định" else "Fair"
    }
}
