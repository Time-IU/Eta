package io.github.mangi.eta.agent.voice

import android.content.Context
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import kotlin.math.abs

/** Keep Back handling at the window root, even when a descendant owns input focus. */
internal class EtaAssistantWindowView(
    context: Context,
    val content: ComposeView,
    private val onFocusReady: (EtaAssistantWindowView) -> Unit,
    private val onBack: (EtaAssistantWindowView) -> Unit,
) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private var edge = 0
    private var downX = 0f
    private var downY = 0f
    private var trackingBackKey = false

    init {
        isFocusableInTouchMode = true
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) onFocusReady(this) else trackingBackKey = false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) trackingBackKey = true
            KeyEvent.ACTION_UP -> {
                val dismiss = trackingBackKey && !event.isCanceled
                trackingBackKey = false
                if (dismiss) onBack(this)
            }
        }
        return true
    }

    /** Fallback only for a side swipe delivered to this window, not an Android system-gesture hook. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                // Don't steal swipes in the composer / horizontally scrolling suggestion strip.
                edge = if (downY > height - 190 * density) 0
                    else if (downX <= 24 * density) 1
                    else if (downX >= width - 24 * density) -1 else 0
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> edge = 0
            MotionEvent.ACTION_UP -> {
                val inward = (event.x - downX) * edge
                val vertical = abs(event.y - downY)
                val dismiss = edge != 0 && inward >= 56 * density && inward > 2 * vertical &&
                    event.eventTime - event.downTime <= 850
                edge = 0
                if (dismiss) {
                    val cancel = MotionEvent.obtain(event)
                    try {
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                    } finally { cancel.recycle() }
                    onBack(this)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
