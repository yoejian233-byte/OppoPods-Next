package moe.chenxy.oppopods.hook.milink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Restores the "find my earphones" action for OPPO buds. MiLink's stock row is reused by the
 * module for the game-mode toggle, so this row adds the missing ring action above the native
 * "more settings" button.
 */
@SuppressLint("ViewConstructor")
internal class FindDeviceBar(
    context: Context,
    private val onToggle: () -> Unit,
) : LinearLayout(context) {

    private val icon = ImageView(context)
    private val label = TextView(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            setColor(0x1AFFFFFF)
            cornerRadius = dp(20).toFloat()
        }
        setPadding(dp(16), dp(12), dp(16), dp(12))

        icon.layoutParams = LayoutParams(dp(22), dp(22))
        addView(icon)

        label.textSize = 14f
        label.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        label.setTextColor(0xFFFFFFFF.toInt())
        val lp = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        lp.marginStart = dp(10)
        addView(label, lp)

        setOnClickListener { onToggle() }
        PressFeedback.attach(this)
    }

    fun render(ringing: Boolean) {
        label.text = if (ringing) "停止查找" else "查找耳机"
        icon.setImageDrawable(hostDrawable(if (ringing) "circulate_ring_find_icon_active" else "circulate_ring_find_icon"))
    }

    private fun hostDrawable(name: String) = runCatching {
        val id = resources.getIdentifier(name, "drawable", context.packageName)
        if (id != 0) resources.getDrawable(id, context.theme) else null
    }.getOrNull()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
