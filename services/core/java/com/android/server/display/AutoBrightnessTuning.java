/*
 * SPDX-FileCopyrightText: 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.display;

import android.content.ContentResolver;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.ArrayMap;
import android.util.Slog;

import com.android.server.display.config.HysteresisLevels;

import java.util.Map;

/**
 * User auto-brightness timing and thresholds from {@link #SETTING} ({@code key=value;...}), over
 * the display configuration.
 */
final class AutoBrightnessTuning {
    private static final String TAG = "AutoBrightnessTuning";

    static final String SETTING = "penguin_auto_brightness_tuning";

    /** Wait before brightening / darkening, in ms. */
    static final String BRIGHTEN_DEBOUNCE = "brighten_debounce";
    static final String DARKEN_DEBOUNCE = "darken_debounce";
    /** Ambient light averaging windows, in ms. */
    static final String HORIZON_SHORT = "horizon_short";
    static final String HORIZON_LONG = "horizon_long";
    /** Light sensor sampling period, in ms. */
    static final String SENSOR_RATE = "sensor_rate";
    /** Multipliers of the configured ambient hysteresis percentages. */
    static final String BRIGHTEN_SCALE = "brighten_scale";
    static final String DARKEN_SCALE = "darken_scale";
    /** Smallest ambient change that counts, in lux. */
    static final String BRIGHTEN_MIN_LUX = "brighten_min_lux";
    static final String DARKEN_MIN_LUX = "darken_min_lux";
    /** Screen level changes smaller than this (percent) are not applied. */
    static final String LEVEL_THRESHOLD = "level_threshold";
    /** Slow ramp rates, in brightness per second. */
    static final String RAMP_INCREASE = "ramp_increase";
    static final String RAMP_DECREASE = "ramp_decrease";
    /** Longest ramp, in ms. */
    static final String RAMP_INCREASE_MAX = "ramp_increase_max";
    static final String RAMP_DECREASE_MAX = "ramp_decrease_max";

    /** Darkening percentages at or above 100% would push the threshold below zero lux. */
    private static final float MAX_DARKEN_PERCENT = 95f;

    private final Map<String, Float> mValues;

    private AutoBrightnessTuning(Map<String, Float> values) {
        mValues = values;
    }

    static AutoBrightnessTuning read(ContentResolver resolver) {
        String raw = Settings.Secure.getStringForUser(resolver, SETTING, UserHandle.USER_CURRENT);
        Map<String, Float> values = new ArrayMap<>();
        if (!TextUtils.isEmpty(raw)) {
            for (String pair : raw.split(";")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                try {
                    float v = Float.parseFloat(pair.substring(eq + 1).trim());
                    if (Float.isFinite(v) && v >= 0f) values.put(pair.substring(0, eq).trim(), v);
                } catch (NumberFormatException e) {
                    Slog.w(TAG, "Ignoring " + pair);
                }
            }
        }
        return new AutoBrightnessTuning(values);
    }

    boolean isEmpty() {
        return mValues.isEmpty();
    }

    float getFloat(String key, float def) {
        Float v = mValues.get(key);
        return v != null ? v : def;
    }

    long getLong(String key, long def) {
        Float v = mValues.get(key);
        return v != null ? Math.round(v) : def;
    }

    int getInt(String key, int def) {
        Float v = mValues.get(key);
        return v != null ? Math.max(1, Math.round(v)) : def;
    }

    /** The ambient lux hysteresis with the user's sensitivity applied. */
    HysteresisLevels ambient(HysteresisLevels base) {
        if (base == null) return null;
        if (!mValues.containsKey(BRIGHTEN_SCALE) && !mValues.containsKey(DARKEN_SCALE)
                && !mValues.containsKey(BRIGHTEN_MIN_LUX)
                && !mValues.containsKey(DARKEN_MIN_LUX)) {
            return base;
        }
        return base.tuned(getFloat(BRIGHTEN_SCALE, 1f), getFloat(DARKEN_SCALE, 1f),
                getFloat(BRIGHTEN_MIN_LUX, -1f), getFloat(DARKEN_MIN_LUX, -1f),
                MAX_DARKEN_PERCENT);
    }

    /** The screen level hysteresis: one percentage for both directions when set. */
    HysteresisLevels screen(HysteresisLevels base) {
        Float pct = mValues.get(LEVEL_THRESHOLD);
        if (pct == null) return base;
        float p = Math.min(pct, MAX_DARKEN_PERCENT);
        return new HysteresisLevels(new float[] {p}, new float[] {p}, new float[] {0f},
                new float[] {0f}, 0f, 0f);
    }

    @Override
    public String toString() {
        return mValues.toString();
    }
}
