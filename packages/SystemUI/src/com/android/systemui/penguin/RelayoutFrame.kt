/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout

/**
 * Hosts [view] in Compose without losing its layout requests: placing a view that asked for a
 * layout in the same frame clears the request before it is measured.
 */
@SuppressLint("ViewConstructor")
class RelayoutFrame<T : View>(val view: T) :
    FrameLayout(view.context), ViewTreeObserver.OnPreDrawListener {

    private var measurePending = false
    private val askAgainIfDropped = Runnable {
        if (measurePending && !isLayoutRequested) {
            forceLayoutTree()
            (parent as? View)?.requestLayout()
        }
    }

    init {
        clipChildren = false
        (view.parent as? ViewGroup)?.removeView(view)
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun requestLayout() {
        measurePending = true
        super.requestLayout()
    }

    override fun forceLayout() {
        measurePending = true
        super.forceLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        measurePending = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        removeCallbacks(askAgainIfDropped)
        super.onDetachedFromWindow()
    }

    override fun onPreDraw(): Boolean {
        // Compose may place its content while drawing.
        if (measurePending) {
            removeCallbacks(askAgainIfDropped)
            post(askAgainIfDropped)
        }
        return true
    }
}

fun View.forceLayoutTree() {
    forceLayout()
    if (this is ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).forceLayoutTree()
    }
}
