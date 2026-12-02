/*
 * Copyright (C) 2013 The Android Open Source Project
 * Modifications Copyright (C) 2026 Involta Keyboard: swipe-down detection for hiding the keyboard.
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

package rkr.simplekeyboard.inputmethod.latin;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.FrameLayout;

public final class InputView extends FrameLayout {
    /** Receives a deliberate downward swipe across the keyboard (ТЗ p.5, p.8). */
    public interface SwipeDownListener {
        boolean onSwipeDown();
    }

    private static final float MIN_DISTANCE_DP = 72f;
    private static final float DOMINANCE = 1.3f;

    private SwipeDownListener mSwipeDownListener;
    private float mDownX;
    private float mDownY;
    private boolean mTracking;

    public InputView(final Context context, final AttributeSet attrs) {
        super(context, attrs, 0);
    }

    public void setSwipeDownListener(final SwipeDownListener listener) {
        mSwipeDownListener = listener;
    }

    @Override
    public boolean onInterceptTouchEvent(final MotionEvent ev) {
        if (mSwipeDownListener == null) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = ev.getX();
                mDownY = ev.getY();
                mTracking = true;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                mTracking = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!mTracking) {
                    break;
                }
                final float dy = ev.getY() - mDownY;
                final float dx = Math.abs(ev.getX() - mDownX);
                final float min = MIN_DISTANCE_DP * getResources().getDisplayMetrics().density;
                if (dy > min && dy > dx * DOMINANCE) {
                    mTracking = false;
                    return mSwipeDownListener.onSwipeDown();
                }
                break;
            default:
                mTracking = false;
        }
        return false;
    }
}
