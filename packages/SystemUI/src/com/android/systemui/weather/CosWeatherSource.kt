/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.weather

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import com.android.internal.util.custom.OmniJawsClient
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.shared.clocks.FluidDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Null while there is none to show. */
@SysUISingleton
class CosWeatherSource
@Inject
constructor(
    @Application private val context: Context,
    @Application scope: CoroutineScope,
    @Background background: CoroutineDispatcher,
) {
    val weather: StateFlow<FluidDate.Weather?> =
        callbackFlow {
                val client = OmniJawsClient.get()
                val observer =
                    object : OmniJawsClient.OmniJawsObserver {
                        override fun weatherUpdated() {
                            trySend(Unit)
                        }

                        override fun weatherError(errorReason: Int) {
                            trySend(Unit)
                        }
                    }
                val setting =
                    object : ContentObserver(Handler(Looper.getMainLooper())) {
                        override fun onChange(selfChange: Boolean) {
                            trySend(Unit)
                        }
                    }
                client.addObserver(context, observer)
                context.contentResolver.registerContentObserver(
                    Settings.Secure.getUriFor(SETTING),
                    false,
                    setting,
                    UserHandle.USER_ALL,
                )
                trySend(Unit)
                awaitClose {
                    client.removeObserver(context, observer)
                    context.contentResolver.unregisterContentObserver(setting)
                }
            }
            .conflate()
            .map { read() }
            .flowOn(background)
            .stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    private fun read(): FluidDate.Weather? {
        val shown =
            Settings.Secure.getIntForUser(
                context.contentResolver,
                SETTING,
                1,
                UserHandle.USER_CURRENT,
            ) != 0
        val client = OmniJawsClient.get()
        if (!shown || !client.isOmniJawsEnabled(context)) return null
        client.queryWeather(context)
        val info = client.weatherInfo ?: return null
        val icon = context.getDrawable(CosWeather.icon(info))?.mutate() ?: return null
        return FluidDate.Weather(CosWeather.temperature(info), icon)
    }

    private companion object {
        const val SETTING = "custom_clock_weather"
    }
}
