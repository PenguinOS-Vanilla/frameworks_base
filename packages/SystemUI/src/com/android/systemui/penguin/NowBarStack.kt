/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import com.android.systemui.statusbar.notification.row.ExpandableNotificationRow
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The lock screen stack's alpha while folding into the now bar. */
object NowBarStack {
    val alpha = MutableStateFlow(1f)

    /** The stack takes this long to move its cards off the screen after the lock screen goes. */
    private const val STACK_LEAVE_MS = 450L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val showStack = Runnable { alpha.value = 1f }

    fun onLockscreenShown() = main.removeCallbacks(showStack)

    /** Cards folded away stay hidden until the stack has moved them off the screen. */
    fun onLockscreenLeft() {
        tuck(emptySet())
        main.removeCallbacks(showStack)
        if (alpha.value > 0.5f) alpha.value = 1f else main.postDelayed(showStack, STACK_LEAVE_MS)
    }

    data class AmbientPulse(
        val id: Long,
        val icon: Icon?,
        val sender: String?,
        val text: String? = null,
    )

    internal val activeAmbientPulse = MutableStateFlow<AmbientPulse?>(null)
    val ambientPulse = activeAmbientPulse.asStateFlow()

    /** Keys of the notifications in the lock screen pill, in stack order. */
    val pillKeys = MutableStateFlow<List<String>>(emptyList())

    /** Whether the now bar shows the pill's notifications, so the pill itself is hidden. */
    @JvmStatic
    @Volatile
    var foldsPill = false
        private set

    private val pillListeners = CopyOnWriteArrayList<Runnable>()

    val cardLimitChanges = MutableStateFlow(0)

    /** Unlike [foldsPill] this is kept while the lock screen is away. */
    @Volatile
    var holdsRest = false
        set(value) {
            if (field == value) return
            field = value
            cardLimitChanges.value++
        }

    @Volatile private var tucked: Set<String> = emptySet()

    val holdsAll = MutableStateFlow(false)

    /** Whether swiped-down cards are still drawn in the bar while the stack lays out without them. */
    @JvmStatic @Volatile var tuckSettling = false

    /** Changes when the notification is posted anew. */
    @JvmStatic
    fun tuckId(row: ExpandableNotificationRow): String =
        "${row.key}|${row.entryAdapter?.sbn?.notification?.`when` ?: 0L}"

    @JvmStatic
    fun tuck(ids: Set<String>) {
        if (tucked == ids) return
        tucked = ids
        if (ids.isEmpty()) holdsAll.value = false
        cardLimitChanges.value++
    }

    fun cardLimit(rows: Sequence<ExpandableNotificationRow>): Int {
        val ids = tucked
        val first =
            if (!holdsRest || ids.isEmpty()) -1 else rows.indexOfFirst { tuckId(it) in ids }
        holdsAll.value = first == 0
        return if (first < 0) Int.MAX_VALUE else first
    }

    /**
     * Keys of the notifications the folded lock screen stack keeps in its pill, kept while the
     * list is open. Only these fly into the now bar; the cards the folded stack shows under the
     * clock fold back into their place.
     */
    @JvmStatic
    @Volatile
    var foldedPillKeys: Set<String> = emptySet()

    /** Whether folding the open list carries any card into the now bar. */
    @JvmStatic
    fun foldsCards(): Boolean = foldsPill && foldedPillKeys.isNotEmpty()

    @JvmStatic
    fun foldsIntoBar(key: String): Boolean = foldsPill && key in foldedPillKeys

    /** The fold into the now bar, 0 to 1: the lock screen cards fly into the bar. */
    @JvmStatic
    @Volatile
    var sink = 0f
        private set

    /** The fold has carried every card into the bar by here; the stack then hides. */
    const val SINK_END = 0.75f

    /** How far the lock screen cards have flown into the bar, 0 to 1, while they fly. */
    val landing = MutableStateFlow(0f)

    /** Where the bar's center last sat in the window, or NaN. */
    @JvmStatic @Volatile var barCenterX = Float.NaN
    @JvmStatic @Volatile var barCenterY = Float.NaN

    private val sinkListeners = CopyOnWriteArrayList<Runnable>()

    /** Called on the main thread. */
    @JvmStatic
    fun updateSink(value: Float) {
        if (sink == value) return
        sink = value
        sinkListeners.forEach(Runnable::run)
    }

    @JvmStatic
    fun addSinkListener(listener: Runnable) {
        sinkListeners.add(listener)
    }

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
