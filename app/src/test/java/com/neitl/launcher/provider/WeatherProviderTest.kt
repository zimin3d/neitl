package com.neitl.launcher.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherProviderTest {

    @Test
    fun mapsWmoCodesToGlyphsAndRussianLabels() {
        assertEquals("☀", WeatherProvider.glyphForWmoCode(0))
        assertEquals("Ясно", WeatherProvider.labelForWmoCode(0))

        assertEquals("⛅", WeatherProvider.glyphForWmoCode(2))
        assertEquals("Переменная облачность", WeatherProvider.labelForWmoCode(2))

        assertEquals("☁", WeatherProvider.glyphForWmoCode(3))
        assertEquals("Пасмурно", WeatherProvider.labelForWmoCode(3))

        assertEquals("≡", WeatherProvider.glyphForWmoCode(45))
        assertEquals("Туман", WeatherProvider.labelForWmoCode(45))

        assertEquals("☂", WeatherProvider.glyphForWmoCode(61))
        assertEquals("Дождь", WeatherProvider.labelForWmoCode(61))

        assertEquals("❄", WeatherProvider.glyphForWmoCode(73))
        assertEquals("Снег", WeatherProvider.labelForWmoCode(73))

        assertEquals("⚡", WeatherProvider.glyphForWmoCode(95))
        assertEquals("Гроза", WeatherProvider.labelForWmoCode(95))
    }

    @Test
    fun formatsTemperaturesWithSign() {
        assertEquals("+5°", WeatherProvider.formatTemp(5))
        assertEquals("0°", WeatherProvider.formatTemp(0))
        assertEquals("-12°", WeatherProvider.formatTemp(-12))
    }

    @Test
    fun enforcesHttpsAndOpenMeteoHostAllowlist() {
        assertTrue(WeatherProvider.isAllowedWeatherUrl("https://api.open-meteo.com/v1/forecast?latitude=55.75&longitude=37.61"))
        assertTrue(WeatherProvider.isAllowedWeatherUrl("https://geocoding-api.open-meteo.com/v1/search?name=Moscow"))

        assertFalse(WeatherProvider.isAllowedWeatherUrl("http://api.open-meteo.com/v1/forecast"))
        assertFalse(WeatherProvider.isAllowedWeatherUrl("https://evil.example.com/v1/forecast"))
        assertFalse(WeatherProvider.isAllowedWeatherUrl("https://api.open-meteo.com.evil.com/v1/forecast"))
        assertFalse(WeatherProvider.isAllowedWeatherUrl("file:///etc/passwd"))
        assertFalse(WeatherProvider.isAllowedWeatherUrl(""))
    }

    @Test
    fun parsesValidOpenMeteoForecastJson() {
        val json = """
            {
              "current": {
                "temperature_2m": 2.4,
                "apparent_temperature": -0.6,
                "weather_code": 71,
                "wind_speed_10m": 14.2
              },
              "daily": {
                "time": ["2026-12-03", "2026-12-04", "2026-12-05"],
                "weather_code": [71, 3, 0],
                "temperature_2m_max": [3.1, 1.4, -1.2],
                "temperature_2m_min": [-2.6, -4.1, -6.8]
              }
            }
        """.trimIndent()

        val snap = WeatherProvider.parseForecastJson(json, "Москва", 55.7558, 37.6173, 1700000000000L)
        assertNotNull(snap)
        assertEquals("Москва", snap!!.city)
        assertEquals(2, snap.tempC)
        assertEquals(-1, snap.feelsLikeC)
        assertEquals(71, snap.weatherCode)
        assertEquals(14, snap.windKmh)
        assertEquals(3, snap.daily.size)
        assertEquals("2026-12-03", snap.daily[0].dateIso)
        assertEquals(-3, snap.daily[0].tempMinC)
        assertEquals(3, snap.daily[0].tempMaxC)
        assertEquals(0, snap.daily[2].weatherCode)
    }

    @Test
    fun rejectsMalformedOrMissingForecastJson() {
        assertNull(WeatherProvider.parseForecastJson("{not-json", "Москва", 0.0, 0.0, 0L))
        assertNull(WeatherProvider.parseForecastJson("{}", "Москва", 0.0, 0.0, 0L))
        assertNull(WeatherProvider.parseForecastJson("""{"current": {}}""", "Москва", 0.0, 0.0, 0L))
    }

    @Test
    fun parsesOpenMeteoGeocodeJson() {
        val json = """
            {
              "results": [
                {
                  "name": "Санкт-Петербург",
                  "latitude": 59.9386,
                  "longitude": 30.3141
                }
              ]
            }
        """.trimIndent()

        val res = WeatherProvider.parseGeocodeJson(json)
        assertNotNull(res)
        assertEquals("Санкт-Петербург", res!!.first)
        assertEquals(59.9386, res.second, 0.0001)
        assertEquals(30.3141, res.third, 0.0001)

        assertNull(WeatherProvider.parseGeocodeJson("""{"results": []}"""))
        assertNull(WeatherProvider.parseGeocodeJson("{bad"))
    }
}
