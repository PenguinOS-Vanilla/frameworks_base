/*
 * Copyright (C) 2026 The PenguinOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.wm.shell.splitscreen

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.wm.shell.common.split.SplitLayout
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/** Expand and handle space rules of the ColorOS style split screen panes. */
@SmallTest
@RunWith(AndroidJUnit4::class)
class PenguinSplitTest {

    private val span = 3168
    private val middle = 1560
    private val SCREEN = Rect(0, 0, 1440, 3168)
    private val LAND = Rect(0, 0, 3168, 1440)

    @Test
    fun expand_onlyMiddleTarget_topGetsTwoThirds() {
        assertThat(SplitLayout.expandPosition(middle, middle, span, true))
            .isEqualTo(middle + span / 6)
    }

    @Test
    fun expand_onlyMiddleTarget_bottomGetsTwoThirds() {
        assertThat(SplitLayout.expandPosition(middle, middle, span, false))
            .isEqualTo(middle - span / 6)
    }

    @Test
    fun expand_usesLargerSnapTargetWhenThereIsOne() {
        assertThat(SplitLayout.expandPosition(middle, 2100, span, true)).isEqualTo(2100)
    }

    @Test
    fun expanded_topPaneLarger_offersShrink() {
        val top = Rect(0, 0, 1440, 2100)
        val bottom = Rect(0, 2148, 1440, 3168)
        assertThat(PenguinSplitPanes.isExpanded(top, bottom, SCREEN, 76)).isTrue()
        assertThat(PenguinSplitPanes.isExpanded(bottom, top, SCREEN, 76)).isFalse()
    }

    @Test
    fun expanded_evenSplit_offersExpandToBoth() {
        val top = Rect(0, 0, 1440, 1560)
        val bottom = Rect(0, 1608, 1440, 3168)
        assertThat(PenguinSplitPanes.isExpanded(top, bottom, SCREEN, 76)).isFalse()
        assertThat(PenguinSplitPanes.isExpanded(bottom, top, SCREEN, 76)).isFalse()
    }

    @Test
    fun expanded_leftRightPanes_compareWidths() {
        val left = Rect(0, 0, 2100, 1440)
        val right = Rect(2148, 0, 3168, 1440)
        assertThat(PenguinSplitPanes.isExpanded(left, right, LAND, 76)).isTrue()
        assertThat(PenguinSplitPanes.isExpanded(right, left, LAND, 76)).isFalse()
    }

    @Test
    fun expanded_shrunkPaneOffScreen_comparesVisibleParts() {
        // Expand keeps both stages 2676 px tall and pushes the other one off the top.
        val top = Rect(0, -2216, 1440, 460)
        val bottom = Rect(0, 492, 1440, 3168)
        assertThat(PenguinSplitPanes.isExpanded(bottom, top, SCREEN, 76)).isTrue()
        assertThat(PenguinSplitPanes.isExpanded(top, bottom, SCREEN, 76)).isFalse()
    }

    @Test
    fun topInset_paneAtTop_coversStatusBar() {
        assertThat(PenguinSplitPanes.topInset(120, 0)).isEqualTo(120)
    }

    @Test
    fun topInset_lowerPane_hasNone() {
        assertThat(PenguinSplitPanes.topInset(120, 1600)).isEqualTo(0)
    }

    @Test
    fun topInset_leftRightPanes_bothCoverStatusBar() {
        assertThat(PenguinSplitPanes.topInset(84, 0)).isEqualTo(84)
    }

    private fun third(layout: Int, tl: Rect, br: Rect): Triple<Boolean, Rect, Rect> {
        val host = Rect()
        val third = Rect()
        val hostTopLeft = PenguinThirdPane.computeLayout(layout, tl, br, host, third)
        return Triple(hostTopLeft, host, third)
    }

    @Test
    fun threeApps_rowInLandscape_threeEqualColumns() {
        val (hostTopLeft, host, third) = third(PenguinThirdPane.LAYOUT_ROW,
            Rect(0, 0, 989, 2120), Rect(1005, 0, 3000, 2120))
        assertThat(hostTopLeft).isFalse()
        assertThat(host).isEqualTo(Rect(1005, 0, 1994, 2120))
        assertThat(third).isEqualTo(Rect(2010, 0, 3000, 2120))
    }

    @Test
    fun threeApps_rowInPortrait_threeRows() {
        val (_, host, third) = third(PenguinThirdPane.LAYOUT_ROW,
            Rect(0, 0, 2120, 1492), Rect(0, 1508, 2120, 3000))
        assertThat(host).isEqualTo(Rect(0, 1508, 2120, 2246))
        assertThat(third).isEqualTo(Rect(0, 2262, 2120, 3000))
    }

    @Test
    fun threeApps_oneOnTopInPortrait_twoSideBySideBelow() {
        val (hostTopLeft, host, third) = third(PenguinThirdPane.LAYOUT_ONE_TWO,
            Rect(0, 0, 2120, 1492), Rect(0, 1508, 2120, 3000))
        assertThat(hostTopLeft).isFalse()
        assertThat(host).isEqualTo(Rect(0, 1508, 1052, 3000))
        assertThat(third).isEqualTo(Rect(1068, 1508, 2120, 3000))
    }

    @Test
    fun threeApps_oneAtBottomInPortrait_twoSideBySideAbove() {
        val (hostTopLeft, host, third) = third(PenguinThirdPane.LAYOUT_TWO_ONE,
            Rect(0, 0, 2120, 1492), Rect(0, 1508, 2120, 3000))
        assertThat(hostTopLeft).isTrue()
        assertThat(host).isEqualTo(Rect(0, 0, 1052, 1492))
        assertThat(third).isEqualTo(Rect(1068, 0, 2120, 1492))
    }

    @Test
    fun threeApps_oneOnLeftInLandscape_twoStackedOnRight() {
        val (_, host, third) = third(PenguinThirdPane.LAYOUT_ONE_TWO,
            Rect(0, 0, 1492, 2120), Rect(1508, 0, 3000, 2120))
        assertThat(host).isEqualTo(Rect(1508, 0, 3000, 1052))
        assertThat(third).isEqualTo(Rect(1508, 1068, 3000, 2120))
    }

    @Test
    fun handleTop_topPane_belowStatusBar() {
        assertThat(PenguinSplitPanes.handleTop(110, 0, 85)).isEqualTo(110)
    }

    @Test
    fun handleTop_lowerPane_belowAppHandle() {
        assertThat(PenguinSplitPanes.handleTop(110, 1512, 85)).isEqualTo(85)
    }
}
