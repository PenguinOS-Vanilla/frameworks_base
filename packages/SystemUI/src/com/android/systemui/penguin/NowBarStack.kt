/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow

/** The lock screen stack's alpha while folding into the now bar. */
object NowBarStack {
    val alpha = MutableStateFlow(1f)

    /** Keys of the notifications in the lock screen pill, in stack order. */
    val pillKeys = MutableStateFlow<List<String>>(emptyList())

    /** Whether the now bar shows the pill's notifications, so the pill itself is hidden. */
    @JvmStatic
    @Volatile
    var foldsPill = false
        private set

    private val pillListeners = CopyOnWriteArrayList<Runnable>()

    /** Called on the main thread. */
    @JvmStatic
    fun updateFoldsPill(folds: Boolean) {
        if (foldsPill == folds) return
        foldsPill = folds
        pillListeners.forEach(Runnable::run)
    }

    @JvmStatic
    fun setPillKeys(keys: List<String>) {
        if (pillKeys.value != keys) pillKeys.value = keys
    }

    /** Runs [listener] on the main thread each time [foldsPill] changes. */
    @JvmStatic
    fun addPillListener(listener: Runnable) {
        pillListeners.add(listener)
    }
}
