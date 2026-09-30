package com.fengyu.coursewatch;

import android.content.Context;

/** Uses the device configuration instead of guessing shape from width and height. */
final class ScreenShape {
    private ScreenShape() {}

    static boolean isRound(Context context) {
        return context.getResources().getConfiguration().isScreenRound();
    }

    static int edgeInset(Context context, float width, float height) {
        if (!isRound(context)) return Math.round(16f * context.getResources().getDisplayMetrics().density);
        return Math.round(Math.min(width, height) * 0.12f);
    }

    static float safeWidth(Context context, float width, float height, float centerY, float padding) {
        if (!isRound(context)) return Math.max(1f, width - padding);
        float radius = Math.min(width, height) / 2f;
        float dy = centerY - height / 2f;
        float chord = 2f * (float) Math.sqrt(Math.max(0f, radius * radius - dy * dy));
        return Math.max(1f, Math.min(width, chord) - padding);
    }
}
