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

package com.android.wm.shell.windowdecor;

import static android.view.WindowManager.TRANSIT_CHANGE;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.IBinder;
import android.view.SurfaceControl;
import android.window.TransitionInfo;
import android.window.TransitionRequestInfo;
import android.window.WindowContainerTransaction;

import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.android.wm.shell.common.DisplayController;
import com.android.wm.shell.common.DisplayLayout;
import com.android.wm.shell.transition.Transitions;

import java.util.ArrayList;

/**
 * Moves and resizes a phone floating window. The app keeps a full screen layout scaled into the
 * window (size compat), so resizing only has to scale the task surface while the finger moves;
 * the new bounds are committed once when the gesture ends.
 */
class PenguinFloatPositioner implements TaskPositioner, Transitions.TransitionHandler {

    // Response 0.25 with 10% bounce for following the finger.
    private static final float FOLLOW_STIFFNESS = 631.65f;
    private static final float FOLLOW_DAMPING = 0.9f;
    // Response 0.28, slightly overdamped for settling back inside the limits.
    private static final float SETTLE_STIFFNESS = 503.55f;
    private static final float SETTLE_DAMPING = 1f;

    private final Transitions mTransitions;
    private final CaptionWindowDecoration mDecoration;
    private final DisplayController mDisplayController;
    private final ArrayList<DragPositioningCallbackUtility.DragEventListener> mListeners =
            new ArrayList<>();

    private final Rect mStart = new Rect();
    private final Rect mCurrent = new Rect();
    private final PointF mDown = new PointF();
    private final FloatValueHolder mScaleHolder = new FloatValueHolder(1f);
    private final SpringAnimation mScaleAnim;
    private int mCtrlType;
    private boolean mIgnore;
    private boolean mResized;
    private boolean mReleased;
    private boolean mBusy;
    private float mMinScale;
    private float mMaxScale;
    private float mTargetScale = 1f;
    private IBinder mCommit;

    PenguinFloatPositioner(Transitions transitions, CaptionWindowDecoration decoration,
            DisplayController displayController) {
        mTransitions = transitions;
        mDecoration = decoration;
        mDisplayController = displayController;
        mScaleAnim = new SpringAnimation(mScaleHolder);
        mScaleAnim.setSpring(new SpringForce(1f)
                .setStiffness(FOLLOW_STIFFNESS).setDampingRatio(FOLLOW_DAMPING));
        mScaleAnim.setMinimumVisibleChange(0.002f);
        mScaleAnim.addUpdateListener((a, value, velocity) -> applyScale(value));
        mScaleAnim.addEndListener((a, canceled, value, velocity) -> {
            if (!canceled && mReleased) commit();
        });
    }

    private boolean isResizing() {
        return mCtrlType != CTRL_TYPE_UNDEFINED;
    }

    @Override
    public Rect onDragPositioningStart(int ctrlType, int displayId, float x, float y,
            int inputMethodType) {
        // A resize that is still settling owns the surface; let it finish first.
        mIgnore = mBusy;
        if (mIgnore) return new Rect(mCurrent);
        mCtrlType = ctrlType;
        mStart.set(mDecoration.mTaskInfo.configuration.windowConfiguration.getBounds());
        mCurrent.set(mStart);
        mDown.set(x, y);
        mResized = false;
        mReleased = false;
        if (isResizing()) {
            computeLimits(displayId);
            mTargetScale = 1f;
            mScaleHolder.setValue(1f);
            mDecoration.showFloatHints(true);
        }
        return new Rect(mStart);
    }

    private void computeLimits(int displayId) {
        final DisplayLayout layout = mDisplayController.getDisplayLayout(displayId);
        final Rect stable = new Rect();
        if (layout != null) {
            layout.getStableBounds(stable);
        } else {
            stable.set(mStart);
        }
        final float density = mDecoration.mContext.getResources().getDisplayMetrics().density;
        final int margin = Math.round(8 * density);
        final int shortSide = layout != null ? Math.min(layout.width(), layout.height())
                : mStart.width();
        final float w = mStart.width();
        final float h = mStart.height();
        mMinScale = Math.min(1f, shortSide * 0.3f / w);
        // Grow toward the dragged corner without leaving the stable area.
        final float room = (mCtrlType & CTRL_TYPE_LEFT) != 0
                ? mStart.right - stable.left - margin
                : stable.right - margin - mStart.left;
        final float roomY = (mCtrlType & CTRL_TYPE_TOP) != 0
                ? mStart.bottom - stable.top - margin
                : stable.bottom - margin - mStart.top;
        mMaxScale = Math.max(1f, Math.min(Math.min(room / w, roomY / h),
                (shortSide - 48 * density) / w));
    }

    @Override
    public Rect onDragPositioningMove(int displayId, float x, float y) {
        if (mIgnore) return new Rect(mCurrent);
        final float dx = x - mDown.x;
        final float dy = y - mDown.y;
        if (!isResizing()) {
            mCurrent.set(mStart);
            mCurrent.offset(Math.round(dx), Math.round(dy));
            final SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            mDecoration.applyFloatTransform(t, mCurrent.left, mCurrent.top, 1f);
            t.apply();
            return new Rect(mCurrent);
        }
        if (!mResized) {
            mResized = true;
            mBusy = true;
            for (DragPositioningCallbackUtility.DragEventListener l : mListeners) {
                l.onDragMove(mDecoration.mTaskInfo.taskId);
            }
        }
        mTargetScale = resist(projectScale(dx, dy));
        mScaleAnim.getSpring().setStiffness(FOLLOW_STIFFNESS).setDampingRatio(FOLLOW_DAMPING);
        mScaleAnim.animateToFinalPosition(mTargetScale);
        return rectFor(mTargetScale);
    }

    /** Projects the finger travel onto the window diagonal: the window keeps its aspect. */
    private float projectScale(float dx, float dy) {
        final float w = mStart.width();
        final float h = mStart.height();
        final float sx = (mCtrlType & CTRL_TYPE_LEFT) != 0 ? -1f
                : (mCtrlType & CTRL_TYPE_RIGHT) != 0 ? 1f : 0f;
        final float sy = (mCtrlType & CTRL_TYPE_TOP) != 0 ? -1f
                : (mCtrlType & CTRL_TYPE_BOTTOM) != 0 ? 1f : 0f;
        final float ax = sx * w;
        final float ay = sy * h;
        final float len = ax * ax + ay * ay;
        if (len == 0f) return 1f;
        return 1f + (dx * ax + dy * ay) / len;
    }

    /** Rubber-bands past the limits instead of stopping dead. */
    private float resist(float scale) {
        if (scale > mMaxScale) {
            final float range = mMaxScale * 0.1f;
            final float over = scale - mMaxScale;
            return mMaxScale + range * over / (over + range);
        }
        if (scale < mMinScale) {
            final float range = mMinScale * 0.2f;
            final float under = mMinScale - scale;
            return mMinScale - range * under / (under + range);
        }
        return scale;
    }

    private Rect rectFor(float scale) {
        final int w = Math.round(mStart.width() * scale);
        final int h = Math.round(mStart.height() * scale);
        final int left = (mCtrlType & CTRL_TYPE_LEFT) != 0 ? mStart.right - w : mStart.left;
        final int top = (mCtrlType & CTRL_TYPE_TOP) != 0 ? mStart.bottom - h : mStart.top;
        return new Rect(left, top, left + w, top + h);
    }

    private void applyScale(float scale) {
        final float w = mStart.width() * scale;
        final float h = mStart.height() * scale;
        final float left = (mCtrlType & CTRL_TYPE_LEFT) != 0 ? mStart.right - w : mStart.left;
        final float top = (mCtrlType & CTRL_TYPE_TOP) != 0 ? mStart.bottom - h : mStart.top;
        mCurrent.set(Math.round(left), Math.round(top), Math.round(left + w),
                Math.round(top + h));
        final SurfaceControl.Transaction t = new SurfaceControl.Transaction();
        mDecoration.applyFloatTransform(t, left, top, scale);
        t.apply();
    }

    @Override
    public Rect onDragPositioningEnd(int displayId, float x, float y) {
        if (mIgnore) {
            mIgnore = false;
            return new Rect(mCurrent);
        }
        if (!isResizing()) {
            mCurrent.set(mStart);
            mCurrent.offset(Math.round(x - mDown.x), Math.round(y - mDown.y));
            return new Rect(mCurrent);
        }
        mDecoration.showFloatHints(false);
        if (!mResized) {
            mCtrlType = CTRL_TYPE_UNDEFINED;
            return new Rect(mStart);
        }
        final float end = Math.max(mMinScale, Math.min(mMaxScale, mTargetScale));
        mTargetScale = end;
        mReleased = true;
        mScaleAnim.getSpring().setStiffness(SETTLE_STIFFNESS).setDampingRatio(SETTLE_DAMPING);
        mScaleAnim.animateToFinalPosition(end);
        if (!mScaleAnim.isRunning() && mReleased) {
            commit();
        }
        return rectFor(end);
    }

    private void commit() {
        mReleased = false;
        final Rect end = rectFor(mTargetScale);
        if (end.equals(mStart)) {
            final SurfaceControl.Transaction t = new SurfaceControl.Transaction();
            mDecoration.applyFloatTransform(t, mStart.left, mStart.top, 1f);
            t.apply();
            finishResize();
            return;
        }
        final WindowContainerTransaction wct = new WindowContainerTransaction();
        wct.setBounds(mDecoration.mTaskInfo.token, end);
        mCommit = mTransitions.startTransition(TRANSIT_CHANGE, wct, this);
    }

    private void finishResize() {
        mBusy = false;
        mCtrlType = CTRL_TYPE_UNDEFINED;
        mCommit = null;
    }

    @Override
    public boolean startAnimation(@NonNull IBinder transition, @NonNull TransitionInfo info,
            @NonNull SurfaceControl.Transaction startTransaction,
            @NonNull SurfaceControl.Transaction finishTransaction,
            @NonNull Transitions.TransitionFinishCallback finishCallback) {
        for (TransitionInfo.Change change : info.getChanges()) {
            if (change.getSnapshot() != null) {
                startTransaction.hide(change.getSnapshot());
            }
            if (change.getTaskInfo() == null
                    || change.getTaskInfo().taskId != mDecoration.mTaskInfo.taskId) {
                continue;
            }
            // Swap the scaled surface for the resized task in the same frame.
            final Rect end = change.getEndAbsBounds();
            startTransaction.setWindowCrop(change.getLeash(), end.width(), end.height());
            mDecoration.applyFloatTransform(startTransaction, change.getEndRelOffset().x,
                    change.getEndRelOffset().y, 1f);
            finishTransaction.setWindowCrop(change.getLeash(), end.width(), end.height())
                    .setMatrix(change.getLeash(), 1, 0, 0, 1)
                    .setPosition(change.getLeash(), change.getEndRelOffset().x,
                            change.getEndRelOffset().y);
        }
        startTransaction.apply();
        if (transition.equals(mCommit)) finishResize();
        finishCallback.onTransitionFinished(null);
        return true;
    }

    @Nullable
    @Override
    public WindowContainerTransaction handleRequest(@NonNull IBinder transition,
            @NonNull TransitionRequestInfo request) {
        return null;
    }

    @Override
    public void onTransitionConsumed(@NonNull IBinder transition, boolean aborted,
            @Nullable SurfaceControl.Transaction finishTransaction) {
        if (transition.equals(mCommit)) finishResize();
    }

    @Override
    public boolean isResizingOrAnimating() {
        return false;
    }

    @Override
    public void addDragEventListener(
            DragPositioningCallbackUtility.DragEventListener dragEventListener) {
        mListeners.add(dragEventListener);
    }

    @Override
    public void removeDragEventListener(
            DragPositioningCallbackUtility.DragEventListener dragEventListener) {
        mListeners.remove(dragEventListener);
    }

    @Override
    public void close() {
        mScaleAnim.cancel();
    }
}
