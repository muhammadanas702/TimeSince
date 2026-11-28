package com.timesince.app

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate

/**
 * Settings for one Assignment Deadlines widget: the assignments (one per line, with the due date), colors and
 * transparency. A line under the box says how many assignments were read and which line has no date.
 */
class DeadlineConfigActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    /** The assignments ticked off so far. Ticking happens on the home screen; settings keep them. */
    private var done: Set<String> = emptySet()

    private lateinit var panel: LookPanel
    private lateinit var host: FrameLayout
    private lateinit var etText: EditText
    private lateinit var tvStatus: TextView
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
        setContentView(R.layout.activity_config_deadlines)

        host = findViewById(R.id.preview_host)
        etText = findViewById(R.id.et_deadlines)
        tvStatus = findViewById(R.id.tv_dl_status)

        val cfg = ExtraStore.readDeadlines(this, widgetId)
        done = cfg.done
        etText.setText(cfg.text)
        etText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshStatus()
                renderPreview()
            }
        })

        panel = LookPanel(this, findViewById<View>(android.R.id.content), cfg.look) { renderPreview() }

        findViewById<Button>(R.id.btn_dl_clear).setOnClickListener { removeTicked() }
        findViewById<Button>(R.id.btn_save).setOnClickListener { save() }

        refreshStatus()
        renderPreview()
    }

    private fun currentConfig() = DeadlineCfg(look = panel.look, text = etText.text.toString(), done = done)

    private fun save() {
        ExtraStore.writeDeadlines(this, widgetId, currentConfig())
        DeadlineWidget.updateAll(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    private fun renderPreview() {
        if (!::panel.isInitialized) return
        val views = DeadlineWidget.build(this, widgetId, currentConfig(), true)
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

    /** "3 assignments read", or which line has no date the app can read. */
    private fun refreshStatus() {
        val read = DeadlineMath.parse(etText.text.toString(), LocalDate.now())
        val n = read.items.size
        var text = n.toString() + (if (n == 1) " assignment read" else " assignments read")
        if (read.unread.isNotEmpty()) {
            val first = read.unread[0].let { if (it.length > 22) it.substring(0, 22) + "…" else it }
            val more = if (read.unread.size > 1) " (+" + (read.unread.size - 1) + " more)" else ""
            text += " · no date found in: $first$more"
        }
        tvStatus.text = text
        tvStatus.setTextColor(getColor(if (read.unread.isEmpty()) R.color.accent else R.color.danger))
    }

    /** Takes the lines of the ticked assignments out of the text. */
    private fun removeTicked() {
        val today = LocalDate.now()
        val lines = etText.text.toString().lines()
        var removed = 0
        val kept = lines.filter { line ->
            val d = DeadlineMath.parseLine(line, today)
            val drop = d != null && DeadlineMath.key(d) in done
            if (drop) removed++
            !drop
        }
        if (removed == 0) {
            Toast.makeText(this, "No assignment is ticked off yet.", Toast.LENGTH_SHORT).show()
            return
        }
        etText.setText(kept.joinToString("\n"))
        Toast.makeText(this, if (removed == 1) "Removed 1 assignment." else "Removed $removed assignments.", Toast.LENGTH_SHORT).show()
    }
}
