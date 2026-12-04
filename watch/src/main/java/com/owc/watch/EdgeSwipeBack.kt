package com.owc.watch

import android.content.Context
import android.view.MotionEvent
import kotlin.math.abs

internal class EdgeSwipeBack(private val context: Context, private val onBack: () -> Unit) {
    private var tracking = false
    private var downX = 0f
    private var downY = 0f

    fun handle(event: MotionEvent, dispatch: (MotionEvent) -> Boolean): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                tracking = downX <= context.dp(32)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> tracking = false
            MotionEvent.ACTION_UP -> if (tracking) {
                tracking = false
                val dx = event.x - downX
                if (dx >= context.dp(44) && dx > abs(event.y - downY) * 1.5f) {
                    event.cancelTouch(dispatch)
                    onBack()
                    return true
                }
            }
        }
        return false
    }
}

internal inline fun MotionEvent.cancelTouch(dispatch: (MotionEvent) -> Boolean) {
    val cancel = MotionEvent.obtain(this)
    try {
        cancel.action = MotionEvent.ACTION_CANCEL
        dispatch(cancel)
    } finally {
        cancel.recycle()
    }
}
