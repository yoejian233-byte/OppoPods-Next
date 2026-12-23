package moe.chenxy.oppopods.hook.milink

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * OPPO transparency has two levels: plain transparency and transparency with vocal enhancement.
 * MiLink only exposes a single transparency button, so this extra row appears below the stock
 * noise-control selector while transparency is active.
 */
@SuppressLint("ViewConstructor")
internal class TransparencyBar(
    context: Context,
    private val onSelect: (Boolean) -> Unit,
) : LinearLayout(context) {

    private val chips = mutableListOf<TextView>()

    init {
        orientation = HORIZONTAL
        background = pill(0x1AFFFFFF, dp(20).toFloat())
        setPadding(dp(4), dp(4), dp(4), dp(4))
        listOf("标准", "人声增强").forEachIndexed { index, label ->
            val chip = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COLOR_TEXT)
                setOnClickListener { onSelect(index == 1) }
            }
            PressFeedback.attach(chip)
            val lp = LayoutParams(0, dp(34), 1f)
            if (index > 0) lp.marginStart = dp(4)
            addView(chip, lp)
            chips += chip
        }
        visibility = View.GONE
    }

    fun render(vocalEnhancement: Boolean) {
        chips.forEachIndexed { index, chip ->
            val active = (index == 1) == vocalEnhancement
            chip.background = if (active) pill(Color.WHITE, dp(16).toFloat()) else null
            chip.setTextColor(if (active) COLOR_ACCENT else COLOR_TEXT)
        }
    }

    private fun pill(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val COLOR_TEXT = 0xFFFFFFFF.toInt()
        const val COLOR_ACCENT = 0xFF3482FF.toInt()
    }
}
