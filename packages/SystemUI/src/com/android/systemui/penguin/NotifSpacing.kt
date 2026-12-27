/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import android.content.ContentResolver
import android.content.Context
import android.content.res.Resources
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import com.android.systemui.res.R
import java.util.concurrent.CopyOnWriteArrayList

/** ColorOS notification spacing: separate, fully rounded cards. Off by default. */
object NotifSpacing {
    const val KEY = "penguin_cos_notif_spacing"

    @Volatile private var on = false
    private var started = false
    private val listeners = CopyOnWriteArrayList<Runnable>()

    @JvmStatic fun isOn(): Boolean = on

    @JvmStatic
    fun start(context: Context) {
        synchronized(this) {
            if (started) return
            started = true
        }
        val resolver = context.applicationContext.contentResolver
        on = read(resolver)
        resolver.registerContentObserver(
            Settings.Secure.getUriFor(KEY),
            false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    val now = read(resolver)
                    if (now == on) return
                    on = now
                    listeners.forEach { it.run() }
                }
            },
            UserHandle.USER_ALL,
        )
    }

    private fun read(resolver: ContentResolver): Boolean =
        Settings.Secure.getIntForUser(resolver, KEY, 0, UserHandle.USER_CURRENT) == 1

    @JvmStatic
    fun gap(res: Resources): Int = res.getDimensionPixelSize(R.dimen.notification_cos_gap)

    @JvmStatic fun addListener(listener: Runnable) = listeners.addIfAbsent(listener)

    @JvmStatic fun removeListener(listener: Runnable) = listeners.remove(listener)
}
