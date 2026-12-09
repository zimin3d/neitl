package com.neitl.launcher.provider

import com.neitl.launcher.data.Prefs
import com.neitl.launcher.data.WeatherDayForecast
import com.neitl.launcher.data.WeatherSnapshot
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

object WeatherProvider {

    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 10_000
    private const val MAX_RESPONSE_BYTES = 512 * 1024
    private const val CACHE_TTL_MS = 30L * 60L * 1000L

    internal val ALLOWED_HOSTS: Set<String> = setOf(
        "api.open-meteo.com",
        "geocoding-api.open-meteo.com"
    )

    internal fun isAllowedWeatherUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        return try {
            URL(trimmed).host.lowercase(Locale.ROOT) in ALLOWED_HOSTS
        } catch (_: Exception) {
            false
        }
    }

    fun formatTemp(tempC: Int): String = when {
        tempC > 0 -> "+${tempC}°"
        else -> "${tempC}°"
    }

    fun glyphForWmoCode(code: Int): String = when (code) {
        0 -> "☀"
        1, 2 -> "⛅"
        3 -> "☁"
        45, 48 -> "≡"
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> "☂"
        71, 73, 75, 77, 85, 86 -> "❄"
        95, 96, 99 -> "⚡"
        else -> "☁"
    }

    fun labelForWmoCode(code: Int): String = when (code) {
        0 -> "Ясно"
        1, 2 -> "Переменная облачность"
        3 -> "Пасмурно"
        45, 48 -> "Туман"
        51, 53, 55, 56, 57 -> "Морось"
        61, 63, 65, 66, 67, 80, 81, 82 -> "Дождь"
        71, 73, 75, 77, 85, 86 -> "Снег"
        95, 96, 99 -> "Гроза"
        else -> "Облачно"
    }

    /**
     * Reads cached weather or fetches fresh Open-Meteo data.
     * MUST be called off the main thread.
     */
    fun fetchWeather(
        prefs: Prefs,
        userAgentVersion: String = "1.4.0",
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): WeatherSnapshot? {
        val city = prefs.getWeatherCity()
        val lat = prefs.getWeatherLat()
        val lon = prefs.getWeatherLon()

        val cachedJson = prefs.getCachedWeatherJson()
        val cachedTime = prefs.getCachedWeatherTimeMs()
        if (!forceRefresh && !cachedJson.isNullOrBlank() && (nowMs - cachedTime) in 0L..CACHE_TTL_MS) {
            parseForecastJson(cachedJson, city, lat, lon, cachedTime)?.let { return it }
        }

        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m&daily=weather_code,temperature_2m_max,temperature_2m_min&forecast_days=3&timezone=auto",
            lat,
            lon
        )
        val raw = httpGet(url, userAgentVersion)
        if (raw != null) {
            val parsed = parseForecastJson(raw, city, lat, lon, nowMs)
            if (parsed != null) {
                prefs.saveCachedWeather(raw, nowMs)
                return parsed
            }
        }
        // Fallback to stale cache if network unavailable
        return cachedJson?.let { parseForecastJson(it, city, lat, lon, cachedTime) }
    }

    /**
     * Geocodes a city name via Open-Meteo Geocoding API (HTTPS-only).
     * MUST be called off the main thread.
     */
    fun geocodeCity(
        query: String,
        userAgentVersion: String = "1.4.0"
    ): Triple<String, Double, Double>? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=ru&format=json"
        val raw = httpGet(url, userAgentVersion) ?: return null
        return parseGeocodeJson(raw)
    }

    internal fun parseForecastJson(
        rawJson: String,
        city: String,
        lat: Double,
        lon: Double,
        fetchedAtMs: Long
    ): WeatherSnapshot? {
        return try {
            val root = JSONObject(rawJson)
            val current = root.optJSONObject("current") ?: return null
            if (!current.has("temperature_2m")) return null

            val temp = current.getDouble("temperature_2m").roundToInt()
            val feels = current.optDouble("apparent_temperature", temp.toDouble()).roundToInt()
            val code = current.optInt("weather_code", 0)
            val wind = current.optDouble("wind_speed_10m", 0.0).roundToInt()

            val dailyList = mutableListOf<WeatherDayForecast>()
            val daily = root.optJSONObject("daily")
            if (daily != null) {
                val times = daily.optJSONArray("time")
                val codes = daily.optJSONArray("weather_code")
                val maxs = daily.optJSONArray("temperature_2m_max")
                val mins = daily.optJSONArray("temperature_2m_min")
                val n = minOf(
                    times?.length() ?: 0,
                    codes?.length() ?: 0,
                    maxs?.length() ?: 0,
                    mins?.length() ?: 0
                )
                for (i in 0 until n) {
                    dailyList.add(
                        WeatherDayForecast(
                            dateIso = times!!.optString(i, ""),
                            tempMinC = mins!!.optDouble(i, 0.0).roundToInt(),
                            tempMaxC = maxs!!.optDouble(i, 0.0).roundToInt(),
                            weatherCode = codes!!.optInt(i, 0)
                        )
                    )
                }
            }

            WeatherSnapshot(
                city = city,
                lat = lat,
                lon = lon,
                tempC = temp,
                feelsLikeC = feels,
                weatherCode = code,
                windKmh = wind,
                fetchedAtMs = fetchedAtMs,
                daily = dailyList
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun parseGeocodeJson(rawJson: String): Triple<String, Double, Double>? {
        return try {
            val root = JSONObject(rawJson)
            val results = root.optJSONArray("results") ?: return null
            if (results.length() == 0) return null
            val first = results.getJSONObject(0)
            val name = first.optString("name", "").trim()
            if (name.isEmpty() || !first.has("latitude") || !first.has("longitude")) return null
            Triple(name, first.getDouble("latitude"), first.getDouble("longitude"))
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(urlStr: String, userAgentVersion: String): String? {
        if (!isAllowedWeatherUrl(urlStr)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "NEITL/$userAgentVersion")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                var total = 0
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_RESPONSE_BYTES) return null
                        out.write(buf, 0, n)
                    }
                }
                out.toString(Charsets.UTF_8.name())
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
