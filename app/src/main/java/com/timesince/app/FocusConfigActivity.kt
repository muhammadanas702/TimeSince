package com.timesince.app

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

/**
 * Settings for one Focus Timer widget: how long a focus session and a short break last, how the end of a
 * session is announced (nothing, a notification, or a ringing one), colors and transparency.
 */
class FocusConfigActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    private var focusMin = 25
    private var breakMin = 5
    private var alert = EventAlerts.MODE_NOTIFY

    private lateinit var panel: LookPanel
    private lateinit var host: FrameLayout
    private lateinit var btnFocus: Button
    private lateinit var btnBreak: Button
    private lateinit var btnAlert: Button
    private var previewView: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        widgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        // If the user backs out while adding a widget, the widget must not be placed.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        setContentView(R.layout.activity_config_focus)

        host = findViewById(R.id.preview_host)
        btnFocus = findViewById(R.id.btn_focus_len)
        btnBreak = findViewById(R.id.btn_break_len)
        btnAlert = findViewById(R.id.btn_focus_alert)

        val cfg = ExtraStore.readFocus(this, widgetId)
        focusMin = cfg.focusMin
        breakMin = cfg.breakMin
        alert = cfg.alert

        panel = LookPanel(this, findViewById<View>(android.R.id.content), cfg.look) { renderPreview() }

        btnFocus.setOnClickListener {
            pickMinutes("Focus session", FocusMath.FOCUS_CHOICES, focusMin, 180) {
                focusMin = it
                refresh()
            }
        }
        btnBreak.setOnClickListener {
            pickMinutes("Short break", FocusMath.BREAK_CHOICES, breakMin, 60) {
                breakMin = it
                refresh()
            }
        }
        btnAlert.setOnClickListener {
            alert = (alert + 1) % 3
            if (alert != EventAlerts.MODE_OFF) EventAlerts.askNotificationPermission(this)
            refresh()
        }
        findViewById<Button>(R.id.btn_focus_test).setOnClickListener { sendTestAlert() }
        findViewById<Button>(R.id.btn_focus_sound).setOnClickListener { chooseSound() }
        findViewById<Button>(R.id.btn_focus_background).setOnClickListener { EventAlerts.openBackgroundSettings(this) }
        findViewById<Button>(R.id.btn_save).setOnClickListener { save() }

        refresh()
    }

    private fun currentConfig() = FocusCfg(look = panel.look, focusMin = focusMin, breakMin = breakMin, alert = alert)

    private fun save() {
        val old = ExtraStore.readFocus(this, widgetId)
        val cfg = currentConfig()
        ExtraStore.writeFocus(this, widgetId, cfg)
        if (old.focusMin != cfg.focusMin || old.breakMin != cfg.breakMin) {
            // New lengths: the timer starts again from a ready focus session. Today's count is kept.
            val state = ExtraStore.readFocusState(this, widgetId)
            ExtraStore.writeFocusState(this, widgetId, FocusState(done = state.done, doneDay = state.doneDay))
        }
        FocusWidget.updateAll(this)
        if (cfg.alert != EventAlerts.MODE_OFF) EventAlerts.warnIfBlocked(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    /** Updates the texts of the buttons and the preview. */
    private fun refresh() {
        btnFocus.text = "Focus session: " + EventAlerts.leadText(focusMin)
        btnBreak.text = "Short break: " + EventAlerts.leadText(breakMin)
        val on = alert != EventAlerts.MODE_OFF
        btnAlert.text = "When a session ends: " + EventAlerts.modeLabel(alert)
        btnAlert.setBackgroundResource(if (on) R.drawable.bg_button_primary else R.drawable.bg_button_outline)
        btnAlert.setTextColor(getColor(if (on) R.color.on_accent else R.color.fg))
        renderPreview()
    }

    private fun renderPreview() {
        if (!::panel.isInitialized) return
        // The preview is always a ready timer, so it shows the length that was just chosen.
        val saved = ExtraStore.readFocusState(this, widgetId)
        val views = FocusWidget.build(
            this, widgetId, currentConfig(),
            FocusState(done = saved.done, doneDay = saved.doneDay), true
        )
        val existing = previewView
        if (existing == null) {
            host.removeAllViews()
            val v = views.apply(this, host)
            host.addView(v)
            previewView = v
        } else {
            views.reapply(this, existing)
        }
    }

    /** A list of ready-made lengths and a Custom choice that asks for any number of minutes up to [max]. */
    private fun pickMinutes(title: String, choices: IntArray, current: Int, max: Int, onPicked: (Int) -> Unit) {
        val labels = ArrayList<String>()
        for (m in choices) labels.add(EventAlerts.leadText(m))
        labels.add("Custom…")
        val listed = choices.indexOf(current)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), if (listed >= 0) listed else choices.size) { dialog, which ->
                dialog.dismiss()
                if (which < choices.size) onPicked(choices[which]) else askCustom(title, current, max, onPicked)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askCustom(title: String, current: Int, max: Int, onPicked: (Int) -> Unit) {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_NUMBER
        input.setText(current.toString())
        input.setSelectAllOnFocus(true)
        input.hint = "Minutes (1 to $max)"
        val box = FrameLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(input)
        AlertDialog.Builder(this)
            .setTitle("$title in minutes")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Set") { _, _ ->
                val value = input.text.toString().toIntOrNull() ?: 0
                if (value < 1) {
                    Toast.makeText(this, "Enter at least 1 minute.", Toast.LENGTH_SHORT).show()
                } else {
                    if (value > max) Toast.makeText(this, "The longest is $max minutes.", Toast.LENGTH_SHORT).show()
                    onPicked(value.coerceAtMost(max))
                }
            }
            .show()
    }

    /** Shows one alert now, in the style chosen above (a notification when it is off), so the sound can be checked. */
    private fun sendTestAlert() {
        if (!EventAlerts.notificationsAllowed(this)) {
            EventAlerts.askNotificationPermission(this)
            Toast.makeText(
                this,
                "Allow notifications for Time Since (in the box that appears, or in the phone's app settings), then tap the test again.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val mode = if (alert == EventAlerts.MODE_OFF) EventAlerts.MODE_NOTIFY else alert
        EventAlerts.post(this, "Focus session done", mode, "Nice work! This is how the end of a session looks and sounds.")
        val problem = EventAlerts.soundProblem(this, mode == EventAlerts.MODE_RINGTONE)
        if (problem != null) {
            Toast.makeText(this, "$problem Tap Choose the alert sound to fix it.", Toast.LENGTH_LONG).show()
        }
    }

    /** One list for the two kinds of alert; each opens the phone's own sound page for it. */
    private fun chooseSound() {
        AlertDialog.Builder(this)
            .setTitle("Choose the alert sound")
            .setItems(arrayOf("Notification sound", "Ringtone alert sound")) { _, which ->
                EventAlerts.openSoundSettings(this, which == 1)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
