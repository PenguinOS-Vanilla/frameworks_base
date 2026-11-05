/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import kotlinx.coroutines.flow.MutableStateFlow

/** The lock screen stack's alpha while folding into the now bar. */
object NowBarStack {
    val alpha = MutableStateFlow(1f)
}
