/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.systemui.penguin

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.android.systemui.res.R

/**
 * The amount the Wi-Fi and mobile data tiles add to their secondary label ("1.2 GB used today"),
 * so round tiles that have no room for labels can still show it.
 */
@Composable
fun rememberTileDataUsage(secondaryLabel: String?): String? {
    val suffix = stringResource(R.string.usage_data)
    return remember(secondaryLabel, suffix) { tileDataUsage(secondaryLabel, suffix) }
}

private fun tileDataUsage(label: String?, suffix: String): String? {
    if (label.isNullOrEmpty()) return null
    val end = label.lastIndexOf(" $suffix")
    if (end <= 0) return null
    // Mobile data puts the carrier first: "Carrier · 1.2 GB used today".
    return label.substring(0, end).substringAfterLast(" · ").trim().ifEmpty { null }
}

@Composable
fun TileDataUsageCaption(text: String, color: Color, width: Dp, modifier: Modifier = Modifier) {
    BasicText(
        text = text,
        modifier = modifier.width(width),
        style = TextStyle(color = color, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 11.sp, stepSize = 0.5.sp),
    )
}
