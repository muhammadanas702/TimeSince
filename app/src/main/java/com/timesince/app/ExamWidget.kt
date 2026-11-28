package com.timesince.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Exam Countdown: a ring that fills from the day the student started studying to the day of the exam, the days
 * left in its middle, and the name and date of the exam beside it. It only changes at midnight, so it needs one
 * quiet alarm a day (and a redraw after a reboot, an update, or a change of date or time zone).
 */
class ExamWidget : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAll(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            ACTION_TICK,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> updateAll(context)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { ExtraStore.remove(context, it) }
    }

    override fun onDisabled(context: Context) {
        DailyTick.cancel(context, ExamWidget::class.java, ACTION_TICK)
    }

    companion object {
        const val ACTION_TICK = "com.timesince.app.EXAM_TICK"

        private val DATE_FMT = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ExamWidget::class.java))
            if (ids.isEmpty()) {
                DailyTick.cancel(context, ExamWidget::class.java, ACTION_TICK)
                return
            }
            for (id in ids) {
                manager.updateAppWidget(
                    id,
                    if (ExtraStore.isRemoved(context, id)) {
                        RemovedWidget.build(context, id, ExamConfigActivity::class.java)
                    } else {
                        build(context, id, ExtraStore.readExam(context, id), false)
                    }
                )
            }
            DailyTick.schedule(context, ExamWidget::class.java, ACTION_TICK)
        }

        /** "Final exam: 42 days to go", for the app's list. */
        fun summary(cfg: ExamCfg): String {
            if (cfg.examDay == 0L) return "Tap to set the exam date."
            val left = cfg.examDay - LocalDate.now().toEpochDay()
            val text = when {
                left > 1L -> "$left days to go"
                left == 1L -> "Tomorrow"
                left == 0L -> "Today"
                else -> "Over"
            }
            return cfg.name.ifBlank { "Exam" } + ": " + text + " · " + DATE_FMT.format(LocalDate.ofEpochDay(cfg.examDay))
        }

        /** Also used by the settings screen with preview = true. */
        fun build(context: Context, id: Int, cfg: ExamCfg, preview: Boolean): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_exam)
            val look = cfg.look
            LookUtil.applyBackground(views, look)

            val muted = LookUtil.muted(look.fg)
            val ink = look.fg or (0xFF shl 24)
            val accent = look.accent or (0xFF shl 24)
            val today = LocalDate.now().toEpochDay()
            val isSet = cfg.examDay != 0L
            val left = cfg.examDay - today

            // The ring: an empty track in a quiet tone of the text color, and the filled arc in the accent color.
            views.setInt(R.id.e_track, "setColorFilter", ink)
            views.setInt(R.id.e_track, "setImageAlpha", 55)
            views.setInt(R.id.e_fill, "setColorFilter", accent)
            views.setInt(R.id.e_fill, "setImageAlpha", 255)
            views.setInt(R.id.e_fill, "setImageLevel", if (isSet) ExamMath.level(cfg.startDay, cfg.examDay, today) else 0)

            val number = if (isSet) ExamMath.centerNumber(left) else "?"
            views.setTextViewText(R.id.e_num, number)
            views.setTextViewTextSize(R.id.e_num, TypedValue.COMPLEX_UNIT_SP, ExamMath.numberSize(number))
            views.setTextColor(R.id.e_num, look.fg)
            views.setTextViewText(R.id.e_label, if (isSet) ExamMath.centerLabel(left) else "set the date")
            views.setTextColor(R.id.e_label, muted)

            views.setTextViewText(R.id.e_name, cfg.name.trim().ifEmpty { "Exam" })
            views.setTextColor(R.id.e_name, look.fg)
            views.setTextViewText(
                R.id.e_date,
                if (isSet) DATE_FMT.format(LocalDate.ofEpochDay(cfg.examDay)) else "Tap to set the date"
            )
            views.setTextColor(R.id.e_date, look.accent)
            views.setTextViewText(
                R.id.e_info,
                when {
                    !isSet -> ""
                    left < 0L -> "The exam is over"
                    else -> (ExamMath.level(cfg.startDay, cfg.examDay, today) / 100).toString() + "% of the way"
                }
            )
            views.setTextColor(R.id.e_info, muted)

            if (!preview) {
                views.setOnClickPendingIntent(
                    R.id.w_root,
                    LookUtil.openSettings(context, id, ExamConfigActivity::class.java)
                )
            }
            return views
        }
    }
}
