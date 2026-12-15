/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */

package com.android.browser;


import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.database.DataSetObserver;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;

import com.android.browser.view.ScrollerView;

/**
 * custom view for displaying tabs in the nav screen
 */
public class NavTabScroller extends ScrollerView {

    static final int INVALID_POSITION = -1;
    static final float[] PULL_FACTOR = { 2.5f, 0.9f };

    interface OnRemoveListener {
        public void onRemovePosition(int position);
    }

    interface OnLayoutListener {
        public void onLayout(int l, int t, int r, int b);
    }

    interface OnReorderListener {
        public void onMovePosition(int fromPosition, int toPosition);
    }

    private ContentLayout mContentView;
    private BaseAdapter mAdapter;
    private OnRemoveListener mRemoveListener;
    private OnLayoutListener mLayoutListener;
    private OnReorderListener mReorderListener;

    // Long-press drag-to-reorder state
    private static final long REORDER_LONG_PRESS_MS = 320L;
    private static final long REORDER_ANIM_MS = 180L;
    private boolean mIsReordering;
    private View mPendingDragView;
    private View mDragView;
    private int mDragPosition = INVALID_POSITION;
    private float mDownTouchX;
    private float mDownTouchY;
    private float mLastTouchX;
    private float mLastTouchY;
    private float mDragStartCoord;
    private int mDragStartScroll;
    private int mReorderTouchSlop;
    private int mAutoScrollSpeed;
    private boolean mAutoScrollPosted;
    private int mGap;
    private int mGapPosition;
    private ObjectAnimator mGapAnimator;

    // after drag animation velocity in pixels/sec
    private static final float MIN_VELOCITY = 1500;
    private AnimatorSet mAnimator;

    private float mFlingVelocity;
    private boolean mNeedsScroll;
    private int mScrollPosition;

    DecelerateInterpolator mCubic;
    int mPullValue;

    public NavTabScroller(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init(context);
    }

    public NavTabScroller(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public NavTabScroller(Context context) {
        super(context);
        init(context);
    }

    private void init(Context ctx) {
        mCubic = new DecelerateInterpolator(1.5f);
        mGapPosition = INVALID_POSITION;
        setHorizontalScrollBarEnabled(false);
        setVerticalScrollBarEnabled(false);
        mContentView = new ContentLayout(ctx, this);
        mContentView.setOrientation(LinearLayout.HORIZONTAL);
        addView(mContentView);
        mContentView.setLayoutParams(
                new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        // ProGuard !
        setGap(getGap());
        mFlingVelocity = getContext().getResources().getDisplayMetrics().density
                * MIN_VELOCITY;
        mReorderTouchSlop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
    }

    public void setOnReorderListener(OnReorderListener l) {
        mReorderListener = l;
    }

    private final Runnable mLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (mPendingDragView == null || mAnimator != null || mContentView.getChildCount() <= 1) {
                return;
            }
            int idx = mContentView.indexOfChild(mPendingDragView);
            if (idx < 0) return;

            mIsReordering = true;
            mDragView = mPendingDragView;
            mDragPosition = idx;
            mDragStartCoord = mHorizontal ? mLastTouchX : mLastTouchY;
            mDragStartScroll = getScrollValue();

            // Cancel normal scroller/button touch tracking cleanly
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent cancel = android.view.MotionEvent.obtain(
                    now, now, android.view.MotionEvent.ACTION_CANCEL, 0, 0, 0);
            NavTabScroller.super.dispatchTouchEvent(cancel);
            cancel.recycle();

            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            float liftPx = 10f * getContext().getResources().getDisplayMetrics().density;
            mDragView.animate().cancel();
            mDragView.animate()
                    .scaleX(1.04f)
                    .scaleY(1.04f)
                    .alpha(0.94f)
                    .translationZ(liftPx)
                    .setDuration(140)
                    .setInterpolator(mCubic)
                    .start();
        }
    };

    private final Runnable mAutoScrollRunnable = new Runnable() {
        @Override
        public void run() {
            mAutoScrollPosted = false;
            if (!mIsReordering || mDragView == null || mAutoScrollSpeed == 0) {
                return;
            }
            int oldScroll = getScrollValue();
            if (mHorizontal) {
                scrollBy(mAutoScrollSpeed, 0);
            } else {
                scrollBy(0, mAutoScrollSpeed);
            }
            if (getScrollValue() != oldScroll) {
                updateDragPosition();
                mAutoScrollPosted = true;
                postDelayed(this, 16);
            }
        }
    };

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        final int action = ev.getActionMasked();
        switch (action) {
            case android.view.MotionEvent.ACTION_DOWN:
                removeCallbacks(mLongPressRunnable);
                removeCallbacks(mAutoScrollRunnable);
                mAutoScrollPosted = false;
                mAutoScrollSpeed = 0;
                if (!mIsReordering && mAnimator == null && mContentView.getChildCount() > 1) {
                    mPendingDragView = findViewAt((int) ev.getX(), (int) ev.getY());
                    mDownTouchX = mLastTouchX = ev.getX();
                    mDownTouchY = mLastTouchY = ev.getY();
                    if (mPendingDragView != null) {
                        postDelayed(mLongPressRunnable, REORDER_LONG_PRESS_MS);
                    }
                }
                return super.dispatchTouchEvent(ev);

            case android.view.MotionEvent.ACTION_MOVE:
                mLastTouchX = ev.getX();
                mLastTouchY = ev.getY();
                if (!mIsReordering) {
                    if (mPendingDragView != null) {
                        float dx = Math.abs(mLastTouchX - mDownTouchX);
                        float dy = Math.abs(mLastTouchY - mDownTouchY);
                        if (dx > mReorderTouchSlop || dy > mReorderTouchSlop) {
                            removeCallbacks(mLongPressRunnable);
                            mPendingDragView = null;
                        }
                    }
                    return super.dispatchTouchEvent(ev);
                }
                updateDragPosition();
                updateAutoScroll();
                return true;

            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                removeCallbacks(mLongPressRunnable);
                removeCallbacks(mAutoScrollRunnable);
                mAutoScrollPosted = false;
                mAutoScrollSpeed = 0;
                mPendingDragView = null;
                if (mIsReordering) {
                    finishReorder();
                    return true;
                }
                return super.dispatchTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    private void updateDragPosition() {
        if (mDragView == null) return;
        float currentCoord = mHorizontal ? mLastTouchX : mLastTouchY;
        float translation = (currentCoord - mDragStartCoord) + (getScrollValue() - mDragStartScroll);
        if (mHorizontal) {
            mDragView.setTranslationX(translation);
        } else {
            mDragView.setTranslationY(translation);
        }
        checkAndSwapDraggedTab();
    }

    private void checkAndSwapDraggedTab() {
        if (mDragView == null || mDragPosition < 0) return;
        int count = mContentView.getChildCount();
        float dragCenter = getViewCenter(mDragView)
                + (mHorizontal ? mDragView.getTranslationX() : mDragView.getTranslationY());

        int targetPos = INVALID_POSITION;
        if (mDragPosition < count - 1) {
            View next = mContentView.getChildAt(mDragPosition + 1);
            if (next != null && dragCenter > getViewCenter(next)) {
                targetPos = mDragPosition + 1;
            }
        }
        if (targetPos == INVALID_POSITION && mDragPosition > 0) {
            View prev = mContentView.getChildAt(mDragPosition - 1);
            if (prev != null && dragCenter < getViewCenter(prev)) {
                targetPos = mDragPosition - 1;
            }
        }
        if (targetPos == INVALID_POSITION) return;

        final View sibling = mContentView.getChildAt(targetPos);
        if (sibling == null) return;

        final int oldSiblingStart = mHorizontal ? sibling.getLeft() : sibling.getTop();
        final int oldDragStart = mHorizontal ? mDragView.getLeft() : mDragView.getTop();
        final int slotDelta = oldSiblingStart - oldDragStart;

        int fromPos = mDragPosition;
        mContentView.removeViewAt(fromPos);
        mContentView.addView(mDragView, targetPos);
        mDragPosition = targetPos;

        // Keep dragged view visually glued under the user's finger across the layout shift
        mDragStartCoord += slotDelta;
        if (mHorizontal) {
            mDragView.setTranslationX(mDragView.getTranslationX() - slotDelta);
        } else {
            mDragView.setTranslationY(mDragView.getTranslationY() - slotDelta);
        }

        // Smoothly glide the displaced sibling into the vacated slot
        sibling.animate().cancel();
        if (mHorizontal) {
            sibling.setTranslationX(slotDelta);
            sibling.animate()
                    .translationX(0f)
                    .setDuration(REORDER_ANIM_MS)
                    .setInterpolator(mCubic)
                    .start();
        } else {
            sibling.setTranslationY(slotDelta);
            sibling.animate()
                    .translationY(0f)
                    .setDuration(REORDER_ANIM_MS)
                    .setInterpolator(mCubic)
                    .start();
        }

        if (mReorderListener != null) {
            mReorderListener.onMovePosition(fromPos, targetPos);
        }
    }

    private void updateAutoScroll() {
        int size = mHorizontal ? getWidth() : getHeight();
        if (size <= 0) return;
        float pos = mHorizontal ? mLastTouchX : mLastTouchY;
        float edge = size * 0.18f;
        float maxSpeed = 12f * getContext().getResources().getDisplayMetrics().density;
        if (pos < edge) {
            float ratio = Math.min(1f, (edge - pos) / edge);
            mAutoScrollSpeed = -(int) Math.max(2f, maxSpeed * ratio);
        } else if (pos > size - edge) {
            float ratio = Math.min(1f, (pos - (size - edge)) / edge);
            mAutoScrollSpeed = (int) Math.max(2f, maxSpeed * ratio);
        } else {
            mAutoScrollSpeed = 0;
        }
        if (mAutoScrollSpeed != 0 && !mAutoScrollPosted) {
            mAutoScrollPosted = true;
            postDelayed(mAutoScrollRunnable, 16);
        }
    }

    private void finishReorder() {
        final View view = mDragView;
        mIsReordering = false;
        mDragView = null;
        mDragPosition = INVALID_POSITION;
        if (view != null) {
            view.animate().cancel();
            view.animate()
                    .translationX(0f)
                    .translationY(0f)
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .alpha(1.0f)
                    .translationZ(0f)
                    .setDuration(REORDER_ANIM_MS)
                    .setInterpolator(mCubic)
                    .start();
        }
    }

    protected int getScrollValue() {
        return mHorizontal ? getScrollX() : getScrollY();
    }

    protected void setScrollValue(int value) {
        scrollTo(mHorizontal ? value : 0, mHorizontal ? 0 : value);
    }

    protected NavTabView getTabView(int pos) {
        return (NavTabView) mContentView.getChildAt(pos);
    }

    protected boolean isHorizontal() {
        return mHorizontal;
    }

    public void setOrientation(int orientation) {
        mContentView.setOrientation(orientation);
        if (orientation == LinearLayout.HORIZONTAL) {
            mContentView.setLayoutParams(
                    new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        } else {
            mContentView.setLayoutParams(
                    new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }
        super.setOrientation(orientation);
    }

    @Override
    protected void onMeasure(int wspec, int hspec) {
        super.onMeasure(wspec, hspec);
        calcPadding();
    }

    private void calcPadding() {
        if (mAdapter.getCount() > 0) {
            View v = mContentView.getChildAt(0);
            if (mHorizontal) {
                int pad = (getMeasuredWidth() - v.getMeasuredWidth()) / 2 + 2;
                mContentView.setPadding(pad, 0, pad, 0);
            } else {
                int pad = (getMeasuredHeight() - v.getMeasuredHeight()) / 2 + 2;
                mContentView.setPadding(0, pad, 0, pad);
            }
        }
    }

    public void setAdapter(BaseAdapter adapter) {
        setAdapter(adapter, 0);
    }


    public void setOnRemoveListener(OnRemoveListener l) {
        mRemoveListener = l;
    }

    public void setOnLayoutListener(OnLayoutListener l) {
        mLayoutListener = l;
    }

    protected void setAdapter(BaseAdapter adapter, int selection) {
        mAdapter = adapter;
        mAdapter.registerDataSetObserver(new DataSetObserver() {

            @Override
            public void onChanged() {
                super.onChanged();
                handleDataChanged();
            }

            @Override
            public void onInvalidated() {
                super.onInvalidated();
            }
        });
        handleDataChanged(selection);
    }

    protected ViewGroup getContentView() {
        return mContentView;
    }

    protected int getRelativeChildTop(int ix) {
        return mContentView.getChildAt(ix).getTop() - getScrollY();
    }

    protected void handleDataChanged() {
        handleDataChanged(INVALID_POSITION);
    }

    void handleDataChanged(int newscroll) {
        int scroll = getScrollValue();
        if (mGapAnimator != null) {
            mGapAnimator.cancel();
        }
        mContentView.removeAllViews();
        for (int i = 0; i < mAdapter.getCount(); i++) {
            View v = mAdapter.getView(i, null, mContentView);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.gravity = (mHorizontal ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
            mContentView.addView(v, lp);
            if (mGapPosition > INVALID_POSITION){
                adjustViewGap(v, i);
            }
        }
        if (newscroll > INVALID_POSITION) {
            newscroll = Math.min(mAdapter.getCount() - 1, newscroll);
            mNeedsScroll = true;
            mScrollPosition = newscroll;
            requestLayout();
        } else {
            setScrollValue(scroll);
        }
    }

    protected void finishScroller() {
        mScroller.forceFinished(true);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (mNeedsScroll) {
            mScroller.forceFinished(true);
            snapToSelected(mScrollPosition, false);
            mNeedsScroll = false;
        }
        if (mLayoutListener != null) {
            mLayoutListener.onLayout(l, t, r, b);
            mLayoutListener = null;
        }
    }

    void clearTabs() {
        mContentView.removeAllViews();
    }

    void snapToSelected(int pos, boolean smooth) {
        if (pos < 0) return;
        View v = mContentView.getChildAt(pos);
        if (v == null) return;
        int sx = 0;
        int sy = 0;
        if (mHorizontal) {
            sx = (v.getLeft() + v.getRight() - getWidth()) / 2;
        } else {
            sy = (v.getTop() + v.getBottom() - getHeight()) / 2;
        }
        if ((sx != getScrollX()) || (sy != getScrollY())) {
            if (smooth) {
                smoothScrollTo(sx,sy);
            } else {
                scrollTo(sx, sy);
            }
        }
    }

    protected void animateOut(View v) {
        if (v == null) return;
        animateOut(v, -mFlingVelocity);
    }

    private void animateOut(final View v, float velocity) {
        float start = mHorizontal ? v.getTranslationY() : v.getTranslationX();
        animateOut(v, velocity, start);
    }

    private void animateOut(final View v, float velocity, float start) {
        if ((v == null) || (mAnimator != null)) return;
        final int position = mContentView.indexOfChild(v);
        int target = 0;
        if (velocity < 0) {
            target = mHorizontal ? -getHeight() :  -getWidth();
        } else {
            target = mHorizontal ? getHeight() : getWidth();
        }
        int distance = target - (mHorizontal ? v.getTop() : v.getLeft());
        long duration = (long) (Math.abs(distance) * 1000 / Math.abs(velocity));
        int scroll = 0;
        int translate = 0;
        int gap = mHorizontal ? v.getWidth() : v.getHeight();
        int centerView = getViewCenter(v);
        int centerScreen = getScreenCenter();
        int newpos = INVALID_POSITION;
        if (centerView < centerScreen - gap / 2) {
            // top view
            scroll = - (centerScreen - centerView - gap);
            translate = (position > 0) ? gap : 0;
            newpos = position;
        } else if (centerView > centerScreen + gap / 2) {
            // bottom view
            scroll = - (centerScreen + gap - centerView);
            if (position < mAdapter.getCount() - 1) {
                translate = -gap;
            }
        } else {
            // center view
            scroll = - (centerScreen - centerView);
            if (position < mAdapter.getCount() - 1) {
                translate = -gap;
            } else {
                scroll -= gap;
            }
        }
        mGapPosition = position;
        final int pos = newpos;
        ObjectAnimator trans = ObjectAnimator.ofFloat(v,
                (mHorizontal ? TRANSLATION_Y : TRANSLATION_X), start, target);
        ObjectAnimator alpha = ObjectAnimator.ofFloat(v, ALPHA, getAlpha(v,start),
                getAlpha(v,target));
        AnimatorSet set1 = new AnimatorSet();
        set1.playTogether(trans, alpha);
        set1.setDuration(duration);
        mAnimator = new AnimatorSet();
        ObjectAnimator trans2 = null;
        ObjectAnimator scroll1 = null;
        if (scroll != 0) {
            if (mHorizontal) {
                scroll1 = ObjectAnimator.ofInt(this, "scrollX", getScrollX(), getScrollX() + scroll);
            } else {
                scroll1 = ObjectAnimator.ofInt(this, "scrollY", getScrollY(), getScrollY() + scroll);
            }
        }
        if (translate != 0) {
            trans2 = ObjectAnimator.ofInt(this, "gap", 0, translate);
        }
        final int duration2 = 200;
        if (scroll1 != null) {
            if (trans2 != null) {
                AnimatorSet set2 = new AnimatorSet();
                set2.playTogether(scroll1, trans2);
                set2.setDuration(duration2);
                mAnimator.playSequentially(set1, set2);
            } else {
                scroll1.setDuration(duration2);
                mAnimator.playSequentially(set1, scroll1);
            }
        } else {
            if (trans2 != null) {
                trans2.setDuration(duration2);
                mAnimator.playSequentially(set1, trans2);
            }
        }
        mAnimator.addListener(new AnimatorListenerAdapter() {
            public void onAnimationEnd(Animator a) {
                if (mRemoveListener !=  null) {
                    mRemoveListener.onRemovePosition(position);
                    mAnimator = null;
                    mGapPosition = INVALID_POSITION;
                    mGap = 0;
                    handleDataChanged(pos);
                }
            }
        });
        mAnimator.start();
    }

    public void setGap(int gap) {
        if (mGapPosition != INVALID_POSITION) {
            mGap = gap;
            postInvalidate();
        }
    }

    public int getGap() {
        return mGap;
    }

    void adjustGap() {
        for (int i = 0; i < mContentView.getChildCount(); i++) {
            final View child = mContentView.getChildAt(i);
            adjustViewGap(child, i);
        }
    }

    private void adjustViewGap(View view, int pos) {
        if ((mGap < 0 && pos > mGapPosition)
                || (mGap > 0 && pos < mGapPosition)) {
            if (mHorizontal) {
                view.setTranslationX(mGap);
            } else {
                view.setTranslationY(mGap);
            }
        }
    }

    private int getViewCenter(View v) {
        if (mHorizontal) {
            return v.getLeft() + v.getWidth() / 2;
        } else {
            return v.getTop() + v.getHeight() / 2;
        }
    }

    private int getScreenCenter() {
        if (mHorizontal) {
            return getScrollX() + getWidth() / 2;
        } else {
            return getScrollY() + getHeight() / 2;
        }
    }

    @Override
    public void draw(Canvas canvas) {
        if (mGapPosition > INVALID_POSITION) {
            adjustGap();
        }
        super.draw(canvas);
    }

    @Override
    protected View findViewAt(int x, int y) {
        x += getScrollX();
        y += getScrollY();
        final int count = mContentView.getChildCount();
        for (int i = count - 1; i >= 0; i--) {
            View child = mContentView.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE) {
                if ((x >= child.getLeft()) && (x < child.getRight())
                        && (y >= child.getTop()) && (y < child.getBottom())) {
                    return child;
                }
            }
        }
        return null;
    }

    @Override
    protected void onOrthoDrag(View v, float distance) {
        if ((v != null) && (mAnimator == null)) {
            offsetView(v, distance);
        }
    }

    @Override
    protected void onOrthoDragFinished(View downView) {
        if (mAnimator != null) return;
        if (mIsOrthoDragged && downView != null) {
            // offset
            float diff = mHorizontal ? downView.getTranslationY() : downView.getTranslationX();
            if (Math.abs(diff) > (mHorizontal ? downView.getHeight() : downView.getWidth()) / 2) {
                // remove it
                animateOut(downView, Math.signum(diff) * mFlingVelocity, diff);
            } else {
                // snap back
                offsetView(downView, 0);
            }
        }
    }

    @Override
    protected void onOrthoFling(View v, float velocity) {
        if (v == null) return;
        if (mAnimator == null && Math.abs(velocity) > mFlingVelocity / 2) {
            animateOut(v, velocity);
        } else {
            offsetView(v, 0);
        }
    }

    private void offsetView(View v, float distance) {
        v.setAlpha(getAlpha(v, distance));
        if (mHorizontal) {
            v.setTranslationY(distance);
        } else {
            v.setTranslationX(distance);
        }
    }

    private float getAlpha(View v, float distance) {
        return 1 - (float) Math.abs(distance) / (mHorizontal ? v.getHeight() : v.getWidth());
    }

    private float ease(DecelerateInterpolator inter, float value, float start,
            float dist, float duration) {
        return start + dist * inter.getInterpolation(value / duration);
    }

    @Override
    protected void onPull(int delta) {
        boolean layer = false;
        int count = 2;
        if (delta == 0 && mPullValue == 0) return;
        if (delta == 0 && mPullValue != 0) {
            // reset
            for (int i = 0; i < count; i++) {
                View child = mContentView.getChildAt((mPullValue < 0)
                        ? i
                        : mContentView.getChildCount() - 1 - i);
                if (child == null) break;
                ObjectAnimator trans = ObjectAnimator.ofFloat(child,
                        mHorizontal ? "translationX" : "translationY",
                                mHorizontal ? getTranslationX() : getTranslationY(),
                                0);
                ObjectAnimator rot = ObjectAnimator.ofFloat(child,
                        mHorizontal ? "rotationY" : "rotationX",
                                mHorizontal ? getRotationY() : getRotationX(),
                                0);
                AnimatorSet set = new AnimatorSet();
                set.playTogether(trans, rot);
                set.setDuration(100);
                set.start();
            }
            mPullValue = 0;
        } else {
            if (mPullValue == 0) {
                layer = true;
            }
            mPullValue += delta;
        }
        final int height = mHorizontal ? getWidth() : getHeight();
        int oscroll = Math.abs(mPullValue);
        int factor = (mPullValue <= 0) ? 1 : -1;
        for (int i = 0; i < count; i++) {
            View child = mContentView.getChildAt((mPullValue < 0)
                    ? i
                    : mContentView.getChildCount() - 1 - i);
            if (child == null) break;
            if (layer) {
            }
            float k = PULL_FACTOR[i];
            float rot = -factor * ease(mCubic, oscroll, 0, k * 2, height);
            int y =  factor * (int) ease(mCubic, oscroll, 0, k*20, height);
            if (mHorizontal) {
                child.setTranslationX(y);
            } else {
                child.setTranslationY(y);
            }
            if (mHorizontal) {
                child.setRotationY(-rot);
            } else {
                child.setRotationX(rot);
            }
        }
    }

    static class ContentLayout extends LinearLayout {

        NavTabScroller mScroller;

        public ContentLayout(Context context, NavTabScroller scroller) {
            super(context);
            mScroller = scroller;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            if (mScroller.getGap() != 0) {
                View v = getChildAt(0);
                if (v != null) {
                    if (mScroller.isHorizontal()) {
                        int total = v.getMeasuredWidth() + getMeasuredWidth();
                        setMeasuredDimension(total, getMeasuredHeight());
                    } else {
                        int total = v.getMeasuredHeight() + getMeasuredHeight();
                        setMeasuredDimension(getMeasuredWidth(), total);
                    }
                }

            }
        }

    }

}