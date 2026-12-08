/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.CrossWindowBlurListeners
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lunaris' independent blur toggle for Quick Settings and the notification shade
 * (Settings.System.QS_BLUR_ENABLED there). Off, the shade draws AOSP's solid dual-tone panels
 * while the rest of the system keeps its window blurs.
 */
object ShadeBlur {
    const val KEY = "qs_blur_enabled"

    private var state: MutableStateFlow<Boolean>? = null
    private var crossWindowState: MutableStateFlow<Boolean>? = null

    /**
     * Whether windows can blur at all: off with window blurs disabled in Developer options, in
     * battery saver, or while the display cannot blur.
     */
    @JvmStatic
    fun crossWindow(context: Context): StateFlow<Boolean> =
        synchronized(this) {
            crossWindowState
                ?: run {
                    val listeners = CrossWindowBlurListeners.getInstance()
                    MutableStateFlow(listeners.isCrossWindowBlurEnabled).also { flow ->
                        listeners.addListener(context.applicationContext.mainExecutor) {
                            flow.value = it
                        }
                        crossWindowState = flow
                    }
                }
        }

    @JvmStatic
    fun isOn(context: Context): Boolean =
        Settings.Secure.getInt(context.contentResolver, KEY, 1) != 0

    @JvmStatic
    fun state(context: Context): StateFlow<Boolean> =
        synchronized(this) {
            state
                ?: run {
                    val app = context.applicationContext
                    MutableStateFlow(isOn(app)).also { flow ->
                        app.contentResolver.registerContentObserver(
                            Settings.Secure.getUriFor(KEY),
                            false,
                            object : ContentObserver(Handler(Looper.getMainLooper())) {
                                override fun onChange(selfChange: Boolean) {
                                    flow.value = isOn(app)
                                }
                            },
                        )
                        state = flow
                    }
                }
        }
}

@Composable
fun rememberShadeBlur(): Boolean {
    val context = LocalContext.current
    val on by ShadeBlur.state(context).collectAsState()
    // Without window blurs the glass would still blur its own regions; it falls back to solid
    // panels instead, as the shade does.
    val crossWindow by ShadeBlur.crossWindow(context).collectAsState()
    return on && crossWindow
}
