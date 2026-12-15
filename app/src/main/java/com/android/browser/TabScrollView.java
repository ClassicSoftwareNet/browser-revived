/*
 * Copyright (C) 2010 The Android Open Source Project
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

import com.android.browser.TabBar.TabView;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

/**
 * custom view for displaying tabs in the tabbed title bar
 */
public class TabScrollView extends HorizontalScrollView {

    public interface OnTabReorderListener {
        void onMoveTab(int fromPosition, int toPosition);
    }

    private LinearLayout mContentView;
    private int mSelected;
    private int mAnimationDuration;
    private int mTabOverlap;
    private OnTabReorderListener mReorderListener;

    // Long-press drag-to-reorder state for desktop/tablet top tab bar
    private static final long REORDER_LONG_PRESS_MS = 300L;
    private static final long REORDER_ANIM_MS = 160L;
    private final android.view.animation.DecelerateInterpolator mInterpolator =
            new android.view.animation.DecelerateInterpolator(1.5f);
    private boolean mIsReordering;
    private View mPendingDragView;
    private View mDragView;
    private int mDragPosition = -1;
    private float mDownX;
    private float mDownY;
    private float mLastX;
    private float mDragStartX;
    private int mDragStartScrollX;
    private int mTouchSlop;
    private int mAutoScrollSpeed;
    private boolean mAutoScrollPosted;

    /**
     * @param context
     * @param attrs
     * @param defStyle
     */
    public TabScrollView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        init(context);
    }

    /**
     * @param context
     * @param attrs
     */
    public TabScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    /**
     * @param context
     */
    public TabScrollView(Context context) {
        super(context);
        init(context);
    }

    private void init(Context ctx) {
        mAnimationDuration = ctx.getResources().getInteger(
                R.integer.tab_animation_duration);
        mTabOverlap = (int) ctx.getResources().getDimension(R.dimen.tab_overlap);
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        mContentView = new TabLayout(ctx);
        mContentView.setOrientation(LinearLayout.HORIZONTAL);
        mContentView.setLayoutParams(
                new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        mContentView.setPadding(
                (int) ctx.getResources().getDimension(R.dimen.tab_first_padding_left),
                0, 0, 0);
        addView(mContentView);
        mSelected = -1;
        // prevent ProGuard from removing the property methods
        setScroll(getScroll());
        mTouchSlop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
    }

    public void setOnTabReorderListener(OnTabReorderListener listener) {
        mReorderListener = listener;
    }

    private View findTabAt(float x) {
        float contentX = x + getScrollX();
        int count = mContentView.getChildCount();
        // Check selected tab first since it draws on top of overlaps
        if (mSelected >= 0 && mSelected < count) {
            View sel = mContentView.getChildAt(mSelected);
            if (sel != null && contentX >= sel.getLeft() && contentX < sel.getRight()) {
                return sel;
            }
        }
        for (int i = 0; i < count; i++) {
            View child = mContentView.getChildAt(i);
            if (contentX >= child.getLeft() && contentX < child.getRight()) {
                return child;
            }
        }
        return null;
    }

    private final Runnable mLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (mPendingDragView == null || mContentView.getChildCount() <= 1) return;
            int idx = mContentView.indexOfChild(mPendingDragView);
            if (idx < 0) return;

            mIsReordering = true;
            mDragView = mPendingDragView;
            mDragPosition = idx;
            mDragStartX = mLastX;
            mDragStartScrollX = getScrollX();

            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent cancel = android.view.MotionEvent.obtain(
                    now, now, android.view.MotionEvent.ACTION_CANCEL, 0, 0, 0);
            TabScrollView.super.dispatchTouchEvent(cancel);
            cancel.recycle();

            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            mContentView.invalidate();
            mDragView.animate().cancel();
            mDragView.animate()
                    .scaleX(1.04f)
                    .scaleY(1.04f)
                    .alpha(0.95f)
                    .setDuration(130)
                    .setInterpolator(mInterpolator)
                    .start();
        }
    };

    private final Runnable mAutoScrollRunnable = new Runnable() {
        @Override
        public void run() {
            mAutoScrollPosted = false;
            if (!mIsReordering || mDragView == null || mAutoScrollSpeed == 0) return;
            int oldScroll = getScrollX();
            scrollBy(mAutoScrollSpeed, 0);
            if (getScrollX() != oldScroll) {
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
                if (!mIsReordering && mContentView.getChildCount() > 1) {
                    mPendingDragView = findTabAt(ev.getX());
                    mDownX = mLastX = ev.getX();
                    mDownY = ev.getY();
                    if (mPendingDragView != null) {
                        postDelayed(mLongPressRunnable, REORDER_LONG_PRESS_MS);
                    }
                }
                return super.dispatchTouchEvent(ev);

            case android.view.MotionEvent.ACTION_MOVE:
                mLastX = ev.getX();
                if (!mIsReordering) {
                    if (mPendingDragView != null) {
                        if (Math.abs(ev.getX() - mDownX) > mTouchSlop
                                || Math.abs(ev.getY() - mDownY) > mTouchSlop) {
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
        float translationX = (mLastX - mDragStartX) + (getScrollX() - mDragStartScrollX);
        mDragView.setTranslationX(translationX);
        checkAndSwapTab();
    }

    private void checkAndSwapTab() {
        if (mDragView == null || mDragPosition < 0) return;
        int count = mContentView.getChildCount();
        float dragCenter = (mDragView.getLeft() + mDragView.getRight()) * 0.5f
                + mDragView.getTranslationX();

        int targetPos = -1;
        if (mDragPosition < count - 1) {
            View next = mContentView.getChildAt(mDragPosition + 1);
            if (next != null && dragCenter > (next.getLeft() + next.getRight()) * 0.5f) {
                targetPos = mDragPosition + 1;
            }
        }
        if (targetPos == -1 && mDragPosition > 0) {
            View prev = mContentView.getChildAt(mDragPosition - 1);
            if (prev != null && dragCenter < (prev.getLeft() + prev.getRight()) * 0.5f) {
                targetPos = mDragPosition - 1;
            }
        }
        if (targetPos == -1) return;

        final View sibling = mContentView.getChildAt(targetPos);
        if (sibling == null) return;

        final int slotDelta = sibling.getLeft() - mDragView.getLeft();
        int fromPos = mDragPosition;

        // Keep mSelected tracking the same active tab across swaps
        if (mSelected == fromPos) {
            mSelected = targetPos;
        } else if (mSelected == targetPos) {
            mSelected = fromPos;
        }

        mContentView.removeViewAt(fromPos);
        mContentView.addView(mDragView, targetPos);
        mDragPosition = targetPos;

        mDragStartX += slotDelta;
        mDragView.setTranslationX(mDragView.getTranslationX() - slotDelta);

        sibling.animate().cancel();
        sibling.setTranslationX(slotDelta);
        sibling.animate()
                .translationX(0f)
                .setDuration(REORDER_ANIM_MS)
                .setInterpolator(mInterpolator)
                .start();

        if (mReorderListener != null) {
            mReorderListener.onMoveTab(fromPos, targetPos);
        }
    }

    private void updateAutoScroll() {
        int width = getWidth();
        if (width <= 0) return;
        float edge = width * 0.14f;
        float maxSpeed = 12f * getContext().getResources().getDisplayMetrics().density;
        if (mLastX < edge) {
            float ratio = Math.min(1f, (edge - mLastX) / edge);
            mAutoScrollSpeed = -(int) Math.max(2f, maxSpeed * ratio);
        } else if (mLastX > width - edge) {
            float ratio = Math.min(1f, (mLastX - (width - edge)) / edge);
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
        mDragPosition = -1;
        mContentView.invalidate();
        if (view != null) {
            view.animate().cancel();
            view.animate()
                    .translationX(0f)
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .alpha(1.0f)
                    .setDuration(REORDER_ANIM_MS)
                    .setInterpolator(mInterpolator)
                    .start();
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        ensureChildVisible(getSelectedTab());
    }

    // in case of a configuration change, adjust tab width
    protected void updateLayout() {
        final int count = mContentView.getChildCount();
        for (int i = 0; i < count; i++) {
            final TabView tv = (TabView) mContentView.getChildAt(i);
            tv.updateLayoutParams();
        }
        ensureChildVisible(getSelectedTab());
    }

    void setSelectedTab(int position) {
        View v = getSelectedTab();
        if (v != null) {
            v.setActivated(false);
        }
        mSelected = position;
        v = getSelectedTab();
        if (v != null) {
            v.setActivated(true);
        }
        requestLayout();
    }

    int getChildIndex(View v) {
        return mContentView.indexOfChild(v);
    }

    View getSelectedTab() {
        if ((mSelected >= 0) && (mSelected < mContentView.getChildCount())) {
            return mContentView.getChildAt(mSelected);
        } else {
            return null;
        }
    }

    void clearTabs() {
        mContentView.removeAllViews();
    }

    void addTab(View tab) {
        mContentView.addView(tab);
        tab.setActivated(false);
    }

    void removeTab(View tab) {
        int ix = mContentView.indexOfChild(tab);
        if (ix == mSelected) {
            mSelected = -1;
        } else if (ix < mSelected) {
            mSelected--;
        }
        mContentView.removeView(tab);
    }

    private void ensureChildVisible(View child) {
        if (child != null) {
            int childl = child.getLeft();
            int childr = childl + child.getWidth();
            int viewl = getScrollX();
            int viewr = viewl + getWidth();
            if (childl < viewl) {
                // need scrolling to left
                animateScroll(childl);
            } else if (childr > viewr) {
                // need scrolling to right
                animateScroll(childr - viewr + viewl);
            }
        }
    }

// TODO: These animations are broken and don't work correctly, removing for now
//       as animateOut is actually causing issues
//    private void animateIn(View tab) {
//        ObjectAnimator animator = ObjectAnimator.ofInt(tab, "TranslationX", 500, 0);
//        animator.setDuration(mAnimationDuration);
//        animator.start();
//    }
//
//    private void animateOut(final View tab) {
//        ObjectAnimator animator = ObjectAnimator.ofInt(
//                tab, "TranslationX", 0, getScrollX() - tab.getRight());
//        animator.setDuration(mAnimationDuration);
//        animator.addListener(new AnimatorListenerAdapter() {
//            @Override
//            public void onAnimationEnd(Animator animation) {
//                mContentView.removeView(tab);
//            }
//        });
//        animator.setInterpolator(new AccelerateInterpolator());
//        animator.start();
//    }

    private void animateScroll(int newscroll) {
        ObjectAnimator animator = ObjectAnimator.ofInt(this, "scroll", getScrollX(), newscroll);
        animator.setDuration(mAnimationDuration);
        animator.start();
    }

    /**
     * required for animation
     */
    public void setScroll(int newscroll) {
        scrollTo(newscroll, getScrollY());
    }

    /**
     * required for animation
     */
    public int getScroll() {
        return getScrollX();
    }

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);

        // TabViews base their drawing based on their absolute position within the
        // window. When hardware accelerated, we need to recreate their display list
        // when they scroll
        if (isHardwareAccelerated()) {
            int count = mContentView.getChildCount();
            for (int i = 0; i < count; i++) {
                mContentView.getChildAt(i).invalidate();
            }
        }
    }

    class TabLayout extends LinearLayout {

        public TabLayout(Context context) {
            super(context);
            setChildrenDrawingOrderEnabled(true);
        }

        @Override
        protected void onMeasure(int hspec, int vspec) {
            super.onMeasure(hspec, vspec);
            int w = getMeasuredWidth();
            w -= Math.max(0, mContentView.getChildCount() - 1) * mTabOverlap;
            setMeasuredDimension(w, getMeasuredHeight());
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (getChildCount() > 1) {
                int nextLeft = getChildAt(0).getRight() - mTabOverlap;
                for (int i = 1; i < getChildCount(); i++) {
                    View tab = getChildAt(i);
                    int w = tab.getRight() - tab.getLeft();
                    tab.layout(nextLeft, tab.getTop(), nextLeft + w, tab.getBottom());
                    nextLeft += w - mTabOverlap;
                }
            }
        }

        @Override
        protected int getChildDrawingOrder(int count, int i) {
            int topIndex = (mIsReordering && mDragPosition >= 0 && mDragPosition < count)
                    ? mDragPosition : mSelected;
            int next = -1;
            if ((i == (count - 1)) && (topIndex >= 0) && (topIndex < count)) {
                next = topIndex;
            } else {
                next = count - i - 1;
                if (next <= topIndex && next > 0) {
                    next--;
                }
            }
            return next;
        }

    }

}
