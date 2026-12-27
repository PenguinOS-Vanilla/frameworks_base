/*
 * SPDX-FileCopyrightText: PenguinOS
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.systemui.weather

import com.android.internal.util.custom.OmniJawsClient
import com.android.systemui.res.R
import java.text.NumberFormat
import java.util.Calendar
import kotlin.math.roundToInt

object CosWeather {
    /** android:tag of the weather views that take this look. */
    const val TAG = "cos_weather"

    const val NO_TEMPERATURE = "--°"
    val NO_DATA_ICON = R.drawable.cos_weather_partly_cloudy

    private const val DAY_BEGIN = 6 * 60
    private const val DAY_END = 18 * 60

    fun temperature(info: OmniJawsClient.WeatherInfo): String {
        val degrees = info.temp?.replace(',', '.')?.toFloatOrNull() ?: return NO_TEMPERATURE
        return NumberFormat.getIntegerInstance().format(degrees.roundToInt()) + "°"
    }

    fun icon(info: OmniJawsClient.WeatherInfo, now: Long = System.currentTimeMillis()): Int {
        val icon = dayIcon(info.conditionCode)
        if (!isNight(info, now)) return icon
        return when (icon) {
            R.drawable.cos_weather_sunny -> R.drawable.cos_weather_clear_night
            R.drawable.cos_weather_partly_cloudy -> R.drawable.cos_weather_cloudy_night
            else -> icon
        }
    }

    private fun isNight(info: OmniJawsClient.WeatherInfo, now: Long): Boolean {
        val known = info.sunrise > 0 && info.sunset > info.sunrise
        val begin = if (known) minuteOfDay(info.sunrise) else DAY_BEGIN
        val end = if (known) minuteOfDay(info.sunset) else DAY_END
        return minuteOfDay(now) !in begin..end
    }

    private fun minuteOfDay(time: Long): Int =
        Calendar.getInstance().run {
            timeInMillis = time
            get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE)
        }

    /** OmniJaws reports Yahoo's condition codes. */
    private fun dayIcon(code: Int): Int =
        when (code) {
            0 -> R.drawable.cos_weather_tornado
            1, 2 -> R.drawable.cos_weather_storm
            3 -> R.drawable.cos_weather_thunderstorm
            4, 37, 38, 39, 45, 47 -> R.drawable.cos_weather_thundershowers
            5, 6, 7, 18 -> R.drawable.cos_weather_sleet
            8, 10 -> R.drawable.cos_weather_ice_rain
            9, 40 -> R.drawable.cos_weather_light_rain
            11 -> R.drawable.cos_weather_moderate_rain
            12 -> R.drawable.cos_weather_heavy_rain
            13, 14, 42 -> R.drawable.cos_weather_light_snow
            15, 16, 46 -> R.drawable.cos_weather_moderate_snow
            41, 43 -> R.drawable.cos_weather_heavy_snow
            17 -> R.drawable.cos_weather_hailstone
            35 -> R.drawable.cos_weather_thundershowers_hailstone
            19 -> R.drawable.cos_weather_dust_devil
            20 -> R.drawable.cos_weather_fog
            21, 22 -> R.drawable.cos_weather_haze
            23, 24 -> R.drawable.cos_weather_wind
            26 -> R.drawable.cos_weather_cloudy
            27, 28, 29, 30, 44 -> R.drawable.cos_weather_partly_cloudy
            31, 32, 33, 34, 36 -> R.drawable.cos_weather_sunny
            else -> R.drawable.cos_weather_default
        }
}
