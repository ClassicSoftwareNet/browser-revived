package com.android.browser.view;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import androidx.swiperefreshlayout.widget.CircularProgressDrawable;

/**
 * Pull-to-refresh container with real-time WebView/game gesture coordination
 * and official Material CircularProgressDrawable indicator.
 */
public class BrowserSwipeRefreshLayout extends FrameLayout {

    public interface CanPullCallback {
        boolean canStartPull(float downX, float downY);
    }

    public interface OnRefreshListener {
        void onRefresh();
    }

    private static final long MIN_REFRESH_DISPLAY_MS = 450L;

    private CanPullCallback mCanPullCallback;
    private OnRefreshListener mOnRefreshListener;

    private final int mTouchSlop;
    private final float mDensity;
    private final float mStartPullSlopPx;
    private final float mTriggerDistancePx;
    private final float mMaxPullPx;

    private volatile boolean mGestureBlockedByWeb;
    private boolean mCanPullThisGesture;
    private boolean mIsPulling;
    private boolean mRefreshing;
    private long mRefreshStartTime;
    private float mDownX;
    private float mDownY;
    private float mPullStartY;
    private float mPullDistance;

    private ImageView mIndicator;
    private CircularProgressDrawable mProgressDrawable;
    private ValueAnimator mReturnAnimator;
    private final Runnable mDelayedHideRunnable = new Runnable() {
        @Override
        public void run() {
            finishRefreshNow();
        }
    };

    public BrowserSwipeRefreshLayout(Context context) {
        this(context, null);
    }

    public BrowserSwipeRefreshLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        mDensity = context.getResources().getDisplayMetrics().density;
        mStartPullSlopPx = Math.max(28f * mDensity, mTouchSlop * 2.2f);
        mTriggerDistancePx = 105f * mDensity;
        mMaxPullPx = 155f * mDensity;
        initIndicator(context);
    }

    private void initIndicator(Context context) {
        mProgressDrawable = new CircularProgressDrawable(context);
        mProgressDrawable.setStyle(CircularProgressDrawable.DEFAULT);
        mProgressDrawable.setColorSchemeColors(0xFF33B5E5);
        mProgressDrawable.setArrowEnabled(true);

        GradientDrawable circleBg = new GradientDrawable();
        circleBg.setShape(GradientDrawable.OVAL);
        circleBg.setColor(0xFFFFFFFF);
        circleBg.setStroke(Math.max(1, (int) (0.75f * mDensity)), 0x1F000000);

        mIndicator = new ImageView(context);
        int size = (int) (42f * mDensity);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        mIndicator.setLayoutParams(lp);
        mIndicator.setBackground(circleBg);
        mIndicator.setImageDrawable(mProgressDrawable);
        mIndicator.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        mIndicator.setVisibility(View.GONE);
        mIndicator.setElevation(6f * mDensity);
        addView(mIndicator);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        if (mIndicator != null) {
            mIndicator.bringToFront();
        }
    }

    @Override
    public void onViewAdded(View child) {
        super.onViewAdded(child);
        if (mIndicator != null && child != mIndicator) {
            mIndicator.bringToFront();
        }
    }

    public void setCanPullCallback(CanPullCallback callback) {
        mCanPullCallback = callback;
    }

    public void setOnRefreshListener(OnRefreshListener listener) {
        mOnRefreshListener = listener;
    }

    public void setAccentColor(int color) {
        if (mProgressDrawable != null) {
            mProgressDrawable.setColorSchemeColors(color);
        }
    }

    public boolean isRefreshing() {
        return mRefreshing;
    }

    public void setRefreshing(boolean refreshing) {
        removeCallbacks(mDelayedHideRunnable);
        if (refreshing) {
            if (mRefreshing) return;
            mRefreshing = true;
            mRefreshStartTime = SystemClock.uptimeMillis();
            cancelAnimator();
            mIndicator.setVisibility(View.VISIBLE);
            mIndicator.setAlpha(1f);
            mIndicator.setTranslationY(mTriggerDistancePx * 0.56f);
            mProgressDrawable.setArrowEnabled(false);
            mProgressDrawable.start();
            mIndicator.bringToFront();
        } else {
            if (!mRefreshing) return;
            long elapsed = SystemClock.uptimeMillis() - mRefreshStartTime;
            if (elapsed < MIN_REFRESH_DISPLAY_MS) {
                postDelayed(mDelayedHideRunnable, MIN_REFRESH_DISPLAY_MS - elapsed);
            } else {
                finishRefreshNow();
            }
        }
    }

    private void finishRefreshNow() {
        mRefreshing = false;
        if (mProgressDrawable != null) {
            mProgressDrawable.stop();
        }
        animateHide();
    }

    /**
     * Thread-safe: may be called from WebView's @JavascriptInterface binder thread or UI thread.
     */
    public void blockCurrentGesture() {
        mGestureBlockedByWeb = true;
    }

    public void cancelPull() {
        mCanPullThisGesture = false;
        mGestureBlockedByWeb = true;
        if (mIsPulling) {
            mIsPulling = false;
            animateHide();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                if (!mRefreshing) {
                    cancelAnimator();
                }
                mDownX = ev.getX();
                mDownY = ev.getY();
                mPullDistance = 0f;
                mIsPulling = false;
                mGestureBlockedByWeb = false;
                mCanPullThisGesture = !mRefreshing
                        && mCanPullCallback != null
                        && mCanPullCallback.canStartPull(mDownX, mDownY);
                return false;

            case MotionEvent.ACTION_POINTER_DOWN:
                cancelPull();
                return false;

            case MotionEvent.ACTION_MOVE:
                if (!mCanPullThisGesture || mGestureBlockedByWeb || mRefreshing || ev.getPointerCount() > 1) {
                    return false;
                }
                float dx = Math.abs(ev.getX() - mDownX);
                float dy = ev.getY() - mDownY;

                // Cancel for upward scrolls or horizontal/diagonal swipes
                if (dy < -mTouchSlop || (dx > mTouchSlop && dy < dx * 2.2f)) {
                    mCanPullThisGesture = false;
                    return false;
                }

                // Wait for a deliberate straight-down pull so WebView gets initial touchmove events
                if (dy >= mStartPullSlopPx && dy >= dx * 2.2f) {
                    mIsPulling = true;
                    mPullStartY = ev.getY();
                    mPullDistance = 0f;
                    return true;
                }
                return false;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mCanPullThisGesture = false;
                mIsPulling = false;
                return false;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!mIsPulling) {
            return super.onTouchEvent(ev);
        }
        final int action = ev.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_POINTER_DOWN:
                cancelPull();
                return false;

            case MotionEvent.ACTION_MOVE:
                if (mGestureBlockedByWeb || ev.getPointerCount() > 1) {
                    cancelPull();
                    return false;
                }
                float rawDy = ev.getY() - mPullStartY;
                if (rawDy <= 0f) {
                    mPullDistance = 0f;
                    mIndicator.setVisibility(View.GONE);
                } else {
                    float damped = rawDy * 0.55f;
                    if (damped > mTriggerDistancePx) {
                        float extra = damped - mTriggerDistancePx;
                        damped = mTriggerDistancePx + extra * 0.35f;
                    }
                    mPullDistance = Math.min(mMaxPullPx, damped);
                    updateIndicatorPosition();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean trigger = (action == MotionEvent.ACTION_UP)
                        && !mGestureBlockedByWeb
                        && (mPullDistance >= mTriggerDistancePx);
                mIsPulling = false;
                mCanPullThisGesture = false;
                if (trigger && mOnRefreshListener != null) {
                    setRefreshing(true);
                    mOnRefreshListener.onRefresh();
                } else {
                    animateHide();
                }
                return true;
        }
        return true;
    }

    private void updateIndicatorPosition() {
        if (mIndicator == null || mProgressDrawable == null) return;
        float progress = Math.min(1f, mPullDistance / mTriggerDistancePx);
        if (mIndicator.getVisibility() != View.VISIBLE) {
            mIndicator.setVisibility(View.VISIBLE);
            mIndicator.bringToFront();
        }
        float startY = -44f * mDensity;
        float endY = mTriggerDistancePx * 0.62f;
        mIndicator.setTranslationY(startY + (endY - startY) * Math.min(1.25f, progress));
        mIndicator.setAlpha(Math.min(1f, progress * 1.8f));

        mProgressDrawable.stop();
        mProgressDrawable.setArrowEnabled(true);
        mProgressDrawable.setArrowScale(Math.min(1f, progress));
        mProgressDrawable.setStartEndTrim(0f, Math.min(0.8f, progress * 0.8f));
        mProgressDrawable.setProgressRotation(progress * 0.5f);
    }

    private void animateHide() {
        cancelAnimator();
        if (mIndicator == null || mIndicator.getVisibility() != View.VISIBLE) return;
        final float startY = mIndicator.getTranslationY();
        final float targetY = -48f * mDensity;
        final float startAlpha = mIndicator.getAlpha();
        mReturnAnimator = ValueAnimator.ofFloat(0f, 1f);
        mReturnAnimator.setDuration(180);
        mReturnAnimator.setInterpolator(new DecelerateInterpolator());
        mReturnAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float f = (Float) animation.getAnimatedValue();
                mIndicator.setTranslationY(startY + (targetY - startY) * f);
                mIndicator.setAlpha(startAlpha * (1f - f));
                if (f >= 1f) {
                    mIndicator.setVisibility(View.GONE);
                    mPullDistance = 0f;
                }
            }
        });
        mReturnAnimator.start();
    }

    private void cancelAnimator() {
        if (mReturnAnimator != null) {
            mReturnAnimator.cancel();
            mReturnAnimator = null;
        }
    }
}
