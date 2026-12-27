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

package com.android.wm.shell.splitscreen;

import static com.android.wm.shell.splitscreen.SplitScreen.STAGE_TYPE_C;

import android.app.ActivityManager.RunningTaskInfo;
import android.app.ActivityTaskManager;
import android.content.Context;
import android.graphics.Rect;
import android.view.SurfaceControl;
import android.window.WindowContainerTransaction;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.launcher3.icons.IconProvider;
import com.android.wm.shell.ShellTaskOrganizer;
import com.android.wm.shell.bubbles.BubbleController;
import com.android.wm.shell.common.SyncTransactionQueue;
import com.android.wm.shell.common.split.SplitLayout;
import com.android.wm.shell.windowdecor.WindowDecorViewModel;

import java.util.Optional;

/**
 * A third app in split screen on large screens, in its own stage under the split root. It shares
 * one of the two split areas: {@link #LAYOUT_ROW} is App | App | App, {@link #LAYOUT_ONE_TWO}
 * splits the second area across and {@link #LAYOUT_TWO_ONE} the first.
 */
final class PenguinThirdPane implements StageTaskListener.StageListenerCallbacks,
        PenguinInnerDivider.Callback {

    static final int LAYOUT_ROW = 0;
    static final int LAYOUT_ONE_TWO = 1;
    static final int LAYOUT_TWO_ONE = 2;

    /** Below this a third app is too small to use. */
    private static final int MIN_SMALLEST_WIDTH_DP = 600;

    private final Context mContext;
    private final StageCoordinator mCoordinator;
    final StageTaskListener mStage;

    private int mLayout = LAYOUT_ONE_TWO;
    private boolean mAttached;
    private boolean mLeaving;
    /** Set while an app is on its way in, so the layout makes room first. */
    private boolean mAdding;
    /** The area cut down last, to get its full size back. */
    @Nullable private StageTaskListener mHost;
    private final Rect mHostBounds = new Rect();
    private final Rect mThirdBounds = new Rect();
    /** The first app's share of the shared area. */
    private float mCut = 0.5f;
    private final PenguinInnerDivider mDivider;

    PenguinThirdPane(Context context, ShellTaskOrganizer taskOrganizer, int displayId,
            SyncTransactionQueue syncQueue, IconProvider iconProvider,
            Optional<WindowDecorViewModel> windowDecorViewModel,
            Optional<BubbleController> bubbleController, StageCoordinator coordinator) {
        mContext = context;
        mCoordinator = coordinator;
        mStage = new StageTaskListener(context, taskOrganizer, displayId, this, syncQueue,
                iconProvider, windowDecorViewModel, STAGE_TYPE_C, bubbleController);
        mDivider = new PenguinInnerDivider(context, this);
    }

    boolean isSupported() {
        return mContext.getResources().getConfiguration().smallestScreenWidthDp
                >= MIN_SMALLEST_WIDTH_DP;
    }

    boolean isAttached() {
        return mAttached;
    }

    boolean isActive() {
        return mAttached && !mLeaving && (mAdding || mStage.getChildCount() > 0);
    }

    /** Returns whether one was on its way until now. */
    boolean setAdding(boolean adding) {
        final boolean was = mAdding;
        mAdding = adding;
        return was;
    }

    int getLayout() {
        return mLayout;
    }

    void setLayout(int layout) {
        mLayout = layout;
        mCut = 0.5f;
    }

    @Override
    public void onCutPreview(float cut) {
        mCut = cut;
        mCoordinator.previewThirdPane();
    }

    @Override
    public void onCutDone(float cut) {
        mCut = cut;
        mCoordinator.relayoutThirdPane();
    }

    int getTopTaskId() {
        return mStage.getTopVisibleChildTaskId();
    }

    /** Also while split screen is in the background. */
    int getRecentsTaskId() {
        final int visible = getTopTaskId();
        if (visible != ActivityTaskManager.INVALID_TASK_ID) return visible;
        final int count = mStage.mChildrenTaskInfo.size();
        return count > 0 ? mStage.mChildrenTaskInfo.keyAt(count - 1)
                : ActivityTaskManager.INVALID_TASK_ID;
    }

    boolean isRootTaskId(int taskId) {
        return mStage.isRootTaskId(taskId);
    }

    boolean containsTask(int taskId) {
        return mStage.containsTask(taskId);
    }

    void attach(@NonNull RunningTaskInfo splitRoot, @NonNull WindowContainerTransaction wct) {
        if (mAttached || !mStage.mHasRootTask) return;
        wct.reparent(mStage.mRootTaskInfo.token, splitRoot.token, true /* onTop */);
        wct.setDisallowOverrideBoundsForChildren(mStage.mRootTaskInfo.token, true);
        wct.setDisallowOverrideWindowingModeForChildren(mStage.mRootTaskInfo.token, true);
        mAttached = true;
    }

    void markLeaving() {
        if (mStage.getChildCount() > 0) mLeaving = true;
    }

    boolean moveInto(@NonNull StageTaskListener stage, @NonNull WindowContainerTransaction wct) {
        if (!isActive()) return false;
        final int taskId = getTopTaskId();
        final RunningTaskInfo task = taskId != ActivityTaskManager.INVALID_TASK_ID
                ? mStage.mChildrenTaskInfo.get(taskId) : null;
        if (task == null) return false;
        stage.addTask(task, wct);
        mLeaving = true;
        return true;
    }

    /** Returns whether any bounds changed. */
    boolean applyBounds(@NonNull WindowContainerTransaction wct, @NonNull SplitLayout layout,
            @NonNull StageTaskListener topLeft, @NonNull StageTaskListener bottomRight,
            @Nullable PenguinSplitPanes panes) {
        if (!isActive()) {
            if (mHost == null) return false;
            restoreHost(wct, layout, topLeft, panes);
            mHost = null;
            mHostBounds.setEmpty();
            mThirdBounds.setEmpty();
            return true;
        }
        final Rect host = new Rect();
        final Rect third = new Rect();
        final boolean hostTopLeft = computeLayout(mLayout, mCut, layout.getTopLeftBounds(),
                layout.getBottomRightBounds(), host, third);
        final StageTaskListener hostStage = hostTopLeft ? topLeft : bottomRight;
        if (mHost != null && mHost != hostStage) {
            restoreHost(wct, layout, topLeft, panes);
        }
        final boolean changed = mHost != hostStage || !host.equals(mHostBounds)
                || !third.equals(mThirdBounds);
        mHost = hostStage;
        mHostBounds.set(host);
        mThirdBounds.set(third);
        layout.setTaskBounds(wct, hostStage.mRootTaskInfo, host);
        layout.setTaskBounds(wct, mStage.mRootTaskInfo, third);
        wct.reorder(mStage.mRootTaskInfo.token, true /* onTop */);
        if (panes != null) {
            panes.applyInsets(wct, hostStage, host);
            panes.applyInsets(wct, mStage, third);
        }
        return changed;
    }

    private void restoreHost(WindowContainerTransaction wct, SplitLayout layout,
            StageTaskListener topLeft, @Nullable PenguinSplitPanes panes) {
        if (mHost == null || mHost.mRootTaskInfo == null) return;
        final Rect full = mHost == topLeft ? layout.getTopLeftBounds()
                : layout.getBottomRightBounds();
        layout.setTaskBounds(wct, mHost.mRootTaskInfo, full);
        if (panes != null) panes.applyInsets(wct, mHost, full);
    }

    void applySurfaces(@NonNull SurfaceControl.Transaction t, @NonNull SplitLayout layout,
            @NonNull StageTaskListener topLeft, @NonNull StageTaskListener bottomRight,
            @Nullable PenguinSplitPanes panes) {
        if (!mAttached || mStage.mRootLeash == null) return;
        if (!isActive()) {
            t.hide(mStage.mRootLeash);
            if (panes != null) panes.hide(t, mStage);
            mDivider.hide(t);
            return;
        }
        final Rect host = new Rect();
        final Rect third = new Rect();
        final boolean hostTopLeft = computeLayout(mLayout, mCut, layout.getTopLeftBounds(),
                layout.getBottomRightBounds(), host, third);
        final StageTaskListener hostStage = hostTopLeft ? topLeft : bottomRight;
        if (hostStage.mRootLeash != null) {
            t.setPosition(hostStage.mRootLeash, host.left, host.top)
                    .setWindowCrop(hostStage.mRootLeash, host.width(), host.height());
        }
        t.setPosition(mStage.mRootLeash, third.left, third.top)
                .setWindowCrop(mStage.mRootLeash, third.width(), third.height())
                .show(mStage.mRootLeash);
        if (panes != null) {
            panes.position(t, hostStage, host);
            panes.position(t, mStage, third);
        }
        mDivider.place(t, mCoordinator.getSplitRootLeash(), host, third, mCut);
    }

    /** Empty without one. */
    Rect getThirdBounds() {
        return new Rect(mThirdBounds);
    }

    /**
     * The third app gets the far end of the area it shares with {@code outHost}.
     *
     * @return whether that is the top or left area.
     */
    @VisibleForTesting
    static boolean computeLayout(int layout, Rect topLeft, Rect bottomRight, Rect outHost,
            Rect outThird) {
        return computeLayout(layout, 0.5f, topLeft, bottomRight, outHost, outThird);
    }

    void paneBounds(SplitLayout layout, Rect outTopLeft, Rect outBottomRight, Rect outThird) {
        final Rect topLeft = layout.getTopLeftBounds();
        final Rect bottomRight = layout.getBottomRightBounds();
        final Rect host = new Rect();
        if (computeLayout(mLayout, mCut, topLeft, bottomRight, host, outThird)) {
            outTopLeft.set(host);
            outBottomRight.set(bottomRight);
        } else {
            outTopLeft.set(topLeft);
            outBottomRight.set(host);
        }
    }

    /** {@code cut} is the first app's share of the shared area. */
    @VisibleForTesting
    static boolean computeLayout(int layout, float cut, Rect topLeft, Rect bottomRight,
            Rect outHost, Rect outThird) {
        final boolean leftRight = topLeft.right <= bottomRight.left;
        final int gap = Math.max(0, leftRight ? bottomRight.left - topLeft.right
                : bottomRight.top - topLeft.bottom);
        final boolean hostTopLeft = layout == LAYOUT_TWO_ONE;
        final Rect area = hostTopLeft ? topLeft : bottomRight;
        // The other two layouts cut across the shared area.
        final boolean sideBySide = layout == LAYOUT_ROW ? leftRight : !leftRight;
        outHost.set(area);
        outThird.set(area);
        if (sideBySide) {
            final int w = Math.round((area.width() - gap) * cut);
            outHost.right = area.left + w;
            outThird.left = outHost.right + gap;
        } else {
            final int h = Math.round((area.height() - gap) * cut);
            outHost.bottom = area.top + h;
            outThird.top = outHost.bottom + gap;
        }
        return hostTopLeft;
    }

    @Override
    public void onRootTaskAppeared() {
        mCoordinator.attachThirdPane();
    }

    @Override
    public void onStageVisibilityChanged(StageTaskListener stageTaskListener) {}

    @Override
    public void onChildTaskStatusChanged(StageTaskListener stage, int taskId, boolean present,
            boolean visible) {
        if (present) {
            // The open transition may place the panes before the app is in.
            mCoordinator.postRelayoutThirdPane();
            mAdding = false;
        } else if (mStage.getChildCount() == 0) {
            mLeaving = false;
            mCoordinator.relayoutThirdPane();
        }
    }

    @Override
    public void onChildTaskMovedToBubble(StageTaskListener stage, int taskId) {
        if (mStage.getChildCount() == 0) {
            mLeaving = false;
            mCoordinator.relayoutThirdPane();
        }
    }

    @Override
    public void onRootTaskVanished() {
        mAttached = false;
        mHost = null;
        final SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        mDivider.release(t);
        t.apply();
    }

    @Override
    public void onNoLongerSupportMultiWindow(StageTaskListener stageTaskListener,
            RunningTaskInfo taskInfo) {
        final WindowContainerTransaction wct = new WindowContainerTransaction();
        wct.reparent(taskInfo.token, null /* parent */, true /* onTop */);
        mCoordinator.applyThirdPaneTransaction(wct);
    }
}
