package moe.chenxy.oppopods.hook.milink

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.Switch

/**
 * MiLink's stock card buttons switch state with no press feedback at all, which feels stiff.
 * Attach a small press scale animation to the card's own clickables. The touch listener always
 * returns false, so normal click handling is untouched.
 */
internal object PressFeedback {
    private const val ATTACHED_KEY = 0x4F504F50

    fun attach(view: View) {
        if (!view.isClickable) return
        if (view is SeekBar || view is Switch) return
        if (view.getTag(ATTACHED_KEY) != null) return
        view.setTag(ATTACHED_KEY, true)
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> target.animate()
                    .scaleX(0.94f)
                    .scaleY(0.94f)
                    .setDuration(70)
                    .start()

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> target.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(110)
                    .start()
            }
            false
        }
    }

    fun attachTree(root: View) {
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) attachTree(root.getChildAt(index))
        }
        attach(root)
    }
}
