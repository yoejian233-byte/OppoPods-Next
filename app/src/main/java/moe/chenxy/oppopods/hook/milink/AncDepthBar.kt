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
 * A single extra row placed right below MiLink's original noise-control selector. It only adds
 * the OPPO noise depth choices (smart/light/medium/deep); the rest of the detail card stays the
 * stock Xiaomi UI, so the material background, spacing and widgets remain native.
 */
@SuppressLint("ViewConstructor")
internal class AncDepthBar(
    context: Context,
    private val onSelect: (Int) -> Unit,
) : LinearLayout(context) {

    private val chips = mutableListOf<TextView>()

    init {
        orientation = HORIZONTAL
        background = pill(0x1AFFFFFF, dp(20).toFloat())
        setPadding(dp(4), dp(4), dp(4), dp(4))
        listOf("自适应", "智能", "轻度", "中度", "深度").forEachIndexed { index, label ->
            val chip = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COLOR_TEXT)
                setOnClickListener { onSelect(4 + index) }
            }
            PressFeedback.attach(chip)
            val lp = LayoutParams(0, dp(34), 1f)
            if (index > 0) lp.marginStart = dp(4)
            addView(chip, lp)
            chips += chip
        }
        visibility = View.GONE
    }

    /**
     * [noiseCancelSelected] mirrors the native ANC row so the bar only appears while the stock
     * card shows noise cancellation as the active mode. [anc] highlights the depth reported by
     * the earbuds (5..8), when known.
     */
    fun render(available: List<Int>, anc: Int) {
        visibility = if (available.isNotEmpty()) View.VISIBLE else View.GONE
        chips.forEachIndexed { index, chip ->
            val status = 4 + index
            chip.visibility = if (status in available) View.VISIBLE else View.GONE
            val lp = chip.layoutParams as LayoutParams
            val margin = if (status == available.firstOrNull()) 0 else dp(4)
            if (lp.marginStart != margin) {
                lp.marginStart = margin
                chip.layoutParams = lp
            }
            val active = anc == status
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
