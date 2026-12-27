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

import static android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
import static android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
import static android.view.WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION;
import static android.view.WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY;
import static android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Binder;
import android.view.IWindow;
import android.view.MotionEvent;
import android.view.SurfaceControl;
import android.view.SurfaceControlViewHost;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowlessWindowManager;

import androidx.annotation.NonNull;

import com.android.internal.annotations.VisibleForTesting;
import com.android.wm.shell.R;

/** The divider between the two apps that share one split area. */
final class PenguinInnerDivider extends WindowlessWindowManager {

    interface Callback {
        /** {@code cut} is the first app's share of the area. */
        void onCutPreview(float cut);

        void onCutDone(float cut);
    }

    private static final String TAG = "PenguinInnerDivider";

    /** Touch target, wider than the gap. */
    private static final float TOUCH_DP = 32f;
    static final float MIN_CUT = 0.25f;
    static final float MAX_CUT = 0.75f;
    /** Snaps to the middle when let go this close to it. */
    private static final float MIDDLE_SNAP = 0.04f;

    private final Context mContext;
    private final Callback mCallback;
    private SurfaceControl mParent;
    private SurfaceControl mLeash;
    private SurfaceControlViewHost mViewHost;
    private HandleView mView;
    private final Rect mFrame = new Rect();
    private boolean mAlongX;
    /** Pixels the two panes share, without the gap. */
    private int mSpan = 1;
    private float mCut = 0.5f;
    private boolean mDragging;
    private float mDownPos;
    private float mDownCut;

    PenguinInnerDivider(Context context, Callback callback) {
        super(context.getResources().getConfiguration(), null /* rootSurface */,
                null /* hostInputToken */);
        mContext = context;
        mCallback = callback;
    }

    @Override
    protected SurfaceControl getParentSurface(IWindow window, WindowManager.LayoutParams attrs) {
        mLeash = new SurfaceControl.Builder()
                .setContainerLayer()
                .setName(TAG)
                .setHidden(true)
                .setParent(mParent)
                .setCallsite("PenguinInnerDivider")
                .build();
        return mLeash;
    }

    void place(@NonNull SurfaceControl.Transaction t, SurfaceControl parent, @NonNull Rect first,
            @NonNull Rect second, float cut) {
        if (parent == null || !parent.isValid()) return;
        if (mParent != parent) {
            release(t);
            mParent = parent;
        }
        final boolean alongX = second.left >= first.right;
        final int touch = Math.round(TOUCH_DP * mContext.getResources().getDisplayMetrics().density);
        final Rect frame = frame(first, second, alongX, touch);
        mSpan = Math.max(1, alongX ? first.width() + second.width()
                : first.height() + second.height());
        if (!mDragging) mCut = cut;
        if (mViewHost == null) {
            mAlongX = alongX;
            inflate(frame);
        } else if (alongX != mAlongX || frame.width() != mFrame.width()
                || frame.height() != mFrame.height()) {
            mAlongX = alongX;
            mView.invalidate();
            mViewHost.relayout(frame.width(), frame.height());
        }
        mFrame.set(frame);
        if (mLeash != null) {
            t.setPosition(mLeash, frame.left, frame.top);
            t.setLayer(mLeash, Integer.MAX_VALUE - 2);
            t.show(mLeash);
        }
    }

    /** {@code parent} coordinates. */
    @VisibleForTesting
    static Rect frame(Rect first, Rect second, boolean alongX, int touch) {
        if (alongX) {
            final int left = (first.right + second.left) / 2 - touch / 2;
            return new Rect(left, first.top, left + touch, first.bottom);
        }
        final int top = (first.bottom + second.top) / 2 - touch / 2;
        return new Rect(first.left, top, first.right, top + touch);
    }

    @VisibleForTesting
    static float dragCut(float downCut, float delta, int span) {
        return Math.max(MIN_CUT, Math.min(MAX_CUT, downCut + delta / Math.max(1, span)));
    }

    @VisibleForTesting
    static float releaseCut(float cut) {
        return Math.abs(cut - 0.5f) < MIDDLE_SNAP ? 0.5f : cut;
    }

    void hide(@NonNull SurfaceControl.Transaction t) {
        if (mLeash != null) t.hide(mLeash);
    }

    void release(@NonNull SurfaceControl.Transaction t) {
        if (mViewHost != null) {
            mViewHost.release();
            mViewHost = null;
        }
        if (mLeash != null) {
            t.remove(mLeash);
            mLeash = null;
        }
        mView = null;
        mParent = null;
        mDragging = false;
    }

    private void inflate(Rect frame) {
        final Context context = mContext.createWindowContext(mContext.getDisplay(),
                TYPE_APPLICATION_OVERLAY, null /* options */);
        mViewHost = new SurfaceControlViewHost(context, context.getDisplay(), this, TAG);
        mView = new HandleView(context);
        mView.setContentDescription(context.getString(R.string.accessibility_divider));
        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(frame.width(),
                frame.height(), TYPE_APPLICATION_OVERLAY,
                FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT);
        lp.token = new Binder();
        lp.setTitle(TAG);
        lp.privateFlags |= PRIVATE_FLAG_NO_MOVE_ANIMATION | PRIVATE_FLAG_TRUSTED_OVERLAY;
        mViewHost.setView(mView, lp);
    }

    private final class HandleView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();
        private final int mLength;
        private final int mThickness;

        HandleView(Context context) {
            super(context);
            mPaint.setColor(context.getColor(R.color.docked_divider_handle));
            mLength = context.getResources().getDimensionPixelSize(
                    R.dimen.split_divider_handle_width);
            mThickness = context.getResources().getDimensionPixelSize(
                    R.dimen.split_divider_handle_height);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            // As the main divider's handle does.
            final float scale = mDragging ? 0.5f : 1f;
            final float length = mLength * scale;
            final float w = mAlongX ? mThickness : length;
            final float h = mAlongX ? length : mThickness;
            final float cx = getWidth() / 2f;
            final float cy = getHeight() / 2f;
            mRect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            final float r = Math.min(w, h) / 2f;
            canvas.drawRoundRect(mRect, r, r, mPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            final float pos = mAlongX ? event.getRawX() : event.getRawY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDragging = true;
                    mDownPos = pos;
                    mDownCut = mCut;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!mDragging) return false;
                    mCut = dragCut(mDownCut, pos - mDownPos, mSpan);
                    mCallback.onCutPreview(mCut);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!mDragging) return false;
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        mCut = releaseCut(dragCut(mDownCut, pos - mDownPos, mSpan));
                    }
                    mDragging = false;
                    invalidate();
                    mCallback.onCutDone(mCut);
                    return true;
                default:
                    return mDragging;
            }
        }
    }
}
