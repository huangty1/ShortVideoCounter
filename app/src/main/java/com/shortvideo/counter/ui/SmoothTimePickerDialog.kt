package com.shortvideo.counter.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.Window
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.shortvideo.counter.R
import com.shortvideo.counter.databinding.DialogSmoothTimePickerBinding
import java.util.Locale

object SmoothTimePickerDialog {

    fun show(
        context: Context,
        title: String,
        initialMinuteOfDay: Int,
        onConfirm: (Int) -> Unit
    ) {
        val safe = ((initialMinuteOfDay % 1440) + 1440) % 1440
        var selectedHour = safe / 60
        var selectedMinute = safe % 60

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val binding = DialogSmoothTimePickerBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val handler = Handler(Looper.getMainLooper())
        val autoSwitchToMinute = Runnable {
            binding.radialClockView.setMode(RadialClockView.Mode.MINUTE, animate = true)
            updateModeTabs(context, binding.tvPickerHour, binding.tvPickerMinute, RadialClockView.Mode.MINUTE)
        }

        binding.tvPickerTitle.text = title
        binding.tvPickerHour.text = String.format(Locale.US, "%02d", selectedHour)
        binding.tvPickerMinute.text = String.format(Locale.US, "%02d", selectedMinute)
        binding.radialClockView.setTime(selectedHour, selectedMinute)
        binding.radialClockView.setMode(RadialClockView.Mode.HOUR, animate = false)
        updateModeTabs(context, binding.tvPickerHour, binding.tvPickerMinute, RadialClockView.Mode.HOUR)

        UiMotion.attachPressScale(binding.btnPickerCancel)
        UiMotion.attachPressScale(binding.btnPickerConfirm)
        UiMotion.attachPressScale(binding.tvPickerHour, pressedScale = 0.96f)
        UiMotion.attachPressScale(binding.tvPickerMinute, pressedScale = 0.96f)

        binding.radialClockView.onDialInteractionStarted = {
            handler.removeCallbacks(autoSwitchToMinute)
        }
        binding.radialClockView.onTimeChanged = { h, m ->
            selectedHour = h
            selectedMinute = m
            binding.tvPickerHour.text = String.format(Locale.US, "%02d", h)
            binding.tvPickerMinute.text = String.format(Locale.US, "%02d", m)
        }
        binding.radialClockView.onHourSelectionCommitted = {
            handler.removeCallbacks(autoSwitchToMinute)
            handler.postDelayed(autoSwitchToMinute, 180L)
        }

        binding.tvPickerHour.setOnClickListener {
            handler.removeCallbacks(autoSwitchToMinute)
            binding.radialClockView.setMode(RadialClockView.Mode.HOUR, animate = true)
            updateModeTabs(context, binding.tvPickerHour, binding.tvPickerMinute, RadialClockView.Mode.HOUR)
        }
        binding.tvPickerMinute.setOnClickListener {
            handler.removeCallbacks(autoSwitchToMinute)
            binding.radialClockView.setMode(RadialClockView.Mode.MINUTE, animate = true)
            updateModeTabs(context, binding.tvPickerHour, binding.tvPickerMinute, RadialClockView.Mode.MINUTE)
        }

        binding.btnPickerCancel.setOnClickListener {
            handler.removeCallbacksAndMessages(null)
            dialog.dismiss()
        }
        binding.btnPickerConfirm.setOnClickListener {
            handler.removeCallbacksAndMessages(null)
            dialog.dismiss()
            onConfirm(selectedHour * 60 + selectedMinute)
        }
        dialog.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
        }
        dialog.show()
    }

    private fun updateModeTabs(
        context: Context,
        hourView: TextView,
        minuteView: TextView,
        activeMode: RadialClockView.Mode
    ) {
        val accent = ContextCompat.getColor(context, R.color.accent_primary)
        val activeBg = ColorUtils.setAlphaComponent(accent, 28)
        val inactiveBg = ContextCompat.getColor(context, R.color.bg_segmented_track)
        val primaryText = ContextCompat.getColor(context, R.color.text_primary)

        val hourActive = activeMode == RadialClockView.Mode.HOUR
        hourView.background?.mutate()?.setTint(if (hourActive) activeBg else inactiveBg)
        hourView.setTextColor(if (hourActive) accent else primaryText)

        minuteView.background?.mutate()?.setTint(if (!hourActive) activeBg else inactiveBg)
        minuteView.setTextColor(if (!hourActive) accent else primaryText)
    }
}
