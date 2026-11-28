package com.timesince.app

import android.app.Activity
import android.app.DatePickerDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Settings for one Exam Countdown widget: the name and the date of the exam, the day the ring starts from,
 * colors and transparency.
 */
class ExamConfigActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var examDay = 0L
    private var startDay = 0L

    private lateinit var panel: LookPanel
    private lateinit var host: FrameLayout
    private lateinit var etName: EditText
    private lateinit var btnDate: Button
    private lateinit var btnStart: Button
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
        setContentView(R.layout.activity_config_exam)

        host = findViewById(R.id.preview_host)
        etName = findViewById(R.id.et_exam_name)
        btnDate = findViewById(R.id.btn_exam_date)
        btnStart = findViewById(R.id.btn_exam_start)

        val cfg = ExtraStore.readExam(this, widgetId)
        val today = LocalDate.now().toEpochDay()
        // A new widget starts with an exam in 30 days and a ring that starts today.
        examDay = if (cfg.examDay != 0L) cfg.examDay else today + 30
        startDay = if (cfg.startDay != 0L) cfg.startDay else today
        etName.setText(cfg.name)
        etName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                renderPreview()
            }
        })

        panel = LookPanel(this, findViewById<View>(android.R.id.content), cfg.look) { renderPreview() }

        btnDate.setOnClickListener {
            pickDate(examDay) {
                examDay = it
                refresh()
            }
        }
        btnStart.setOnClickListener {
            pickDate(startDay) {
                startDay = it
                refresh()
            }
        }
        findViewById<Button>(R.id.btn_save).setOnClickListener { save() }

        refresh()
    }

    private fun currentConfig() = ExamCfg(
        look = panel.look,
        name = etName.text.toString().trim(),
        examDay = examDay,
        startDay = startDay
    )

    private fun save() {
        ExtraStore.writeExam(this, widgetId, currentConfig())
        ExamWidget.updateAll(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    private fun refresh() {
        btnDate.text = "Exam date: " + DATE_FMT.format(LocalDate.ofEpochDay(examDay))
        btnStart.text = "Ring starts on: " + DATE_FMT.format(LocalDate.ofEpochDay(startDay))
        renderPreview()
    }

    private fun renderPreview() {
        if (!::panel.isInitialized) return
        val views = ExamWidget.build(this, widgetId, currentConfig(), true)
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

    private fun pickDate(day: Long, onPicked: (Long) -> Unit) {
        val date = LocalDate.ofEpochDay(day)
        DatePickerDialog(
            this,
            { _, y, m, d -> onPicked(LocalDate.of(y, m + 1, d).toEpochDay()) },
            date.year, date.monthValue - 1, date.dayOfMonth
        ).show()
    }

    companion object {
        private val DATE_FMT = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
    }
}
