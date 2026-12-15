package com.shortvideo.counter.ui

import android.content.Context
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.shortvideo.counter.R

class SegmentedControlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    var onSelectedChanged: ((Int) -> Unit)? = null

    private val thumbView: View
    private val tabsRow: LinearLayout
    private val tabViews = ArrayList<TextView>()
    private var selectedIndex: Int = 0
    private val insetPx: Int = (3f * resources.displayMetrics.density).toInt()

    init {
        setBackgroundResource(R.drawable.bg_segmented_track)
        setPadding(insetPx, insetPx, insetPx, insetPx)
        clipToPadding = false
        clipChildren = false

        thumbView = View(context).apply {
            setBackgroundResource(R.drawable.bg_segmented_thumb)
            elevation = 1.5f * resources.displayMetrics.density
            visibility = View.INVISIBLE
        }
        addView(thumbView, LayoutParams(0, 0))

        tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = 3f * resources.displayMetrics.density
        }
        addView(tabsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setItems(items: List<String>) {
        tabsRow.removeAllViews()
        tabViews.clear()

        for (i in items.indices) {
            val tv = TextView(context).apply {
                text = items[i]
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, (7f * resources.displayMetrics.density).toInt(), 0, (7f * resources.displayMetrics.density).toInt())
                setOnClickListener {
                    if (selectedIndex != i) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        setSelectedIndex(i, animate = true)
                        onSelectedChanged?.invoke(i)
                    }
                }
            }
            UiMotion.attachPressScale(tv, pressedScale = 0.96f)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            tabsRow.addView(tv, lp)
            tabViews.add(tv)
        }

        if (selectedIndex >= tabViews.size) {
            selectedIndex = 0
        }
        updateTabTextStyles()
        requestLayout()
    }

    fun setSelectedIndex(index: Int, animate: Boolean = true) {
        if (index < 0 || index >= tabViews.size) return
        selectedIndex = index
        updateTabTextStyles()
        moveThumbToSelected(animate && !UiMotion.isReducedMotion(context))
    }

    fun getSelectedIndex(): Int = selectedIndex

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val count = tabViews.size
        if (count <= 0) return

        val availableWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val availableHeight = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        val tabWidth = availableWidth / count

        val lp = thumbView.layoutParams
        if (lp.width != tabWidth || lp.height != availableHeight) {
            lp.width = tabWidth
            lp.height = availableHeight
            thumbView.layoutParams = lp
        }
        if (thumbView.visibility != View.VISIBLE && tabWidth > 0) {
            thumbView.visibility = View.VISIBLE
            thumbView.translationX = (selectedIndex * tabWidth).toFloat()
        } else if (changed && tabWidth > 0) {
            thumbView.animate().cancel()
            thumbView.translationX = (selectedIndex * tabWidth).toFloat()
        }
    }

    private fun moveThumbToSelected(animate: Boolean) {
        val count = tabViews.size
        if (count <= 0) return
        val availableWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        if (availableWidth <= 0) return
        val tabWidth = availableWidth / count
        val targetX = (selectedIndex * tabWidth).toFloat()

        thumbView.animate().cancel()
        if (animate) {
            thumbView.animate()
                .translationX(targetX)
                .setDuration(220L)
                .setInterpolator(UiMotion.EASE_OUT_STRONG)
                .start()
        } else {
            thumbView.translationX = targetX
        }
    }

    private fun updateTabTextStyles() {
        val activeColor = ContextCompat.getColor(context, R.color.text_primary)
        val idleColor = ContextCompat.getColor(context, R.color.text_secondary)
        for (i in tabViews.indices) {
            val tv = tabViews[i]
            val selected = i == selectedIndex
            tv.setTextColor(if (selected) activeColor else idleColor)
            tv.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
    }
}
