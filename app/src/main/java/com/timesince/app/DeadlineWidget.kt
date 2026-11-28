package com.timesince.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate

private class DeadlineRow(val row: Int, val box: Int, val text: Int, val whenText: Int)

private val DEADLINE_ROWS = listOf(
    DeadlineRow(R.id.d1_row, R.id.d1_box, R.id.d1_text, R.id.d1_when),
    DeadlineRow(R.id.d2_row, R.id.d2_box, R.id.d2_text, R.id.d2_when),
    DeadlineRow(R.id.d3_row, R.id.d3_box, R.id.d3_text, R.id.d3_when),
    DeadlineRow(R.id.d4_row, R.id.d4_box, R.id.d4_text, R.id.d4_when),
    DeadlineRow(R.id.d5_row, R.id.d5_box, R.id.d5_text, R.id.d5_when),
    DeadlineRow(R.id.d6_row, R.id.d6_box, R.id.d6_text, R.id.d6_when)
)

/** The red of a deadline that is late. */
private val DEADLINE_LATE = 0xFFE5484D.toInt()

/**
 * Assignment Deadlines: the assignments the student typed, soonest first, each with how long is left. Tapping a
 * row ticks the assignment off (it moves to the bottom, struck through); tapping it again undoes that. Tapping
 * the heading or an empty part opens the settings. A quiet alarm at midnight moves the days along.
 */
class DeadlineWidget : AppWidgetProvider() {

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
            ACTION_TOGGLE -> toggle(context, intent)
            ACTION_TICK,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> updateAll(context)
        }
    }

    /** A tap on one row: tick the assignment off, or take the tick back, and redraw just that widget. */
    private fun toggle(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val key = intent.getStringExtra(EXTRA_KEY)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || key.isNullOrEmpty() || ExtraStore.isRemoved(context, id)) return
        ExtraStore.toggleDeadline(context, id, key)
        AppWidgetManager.getInstance(context)
            .updateAppWidget(id, build(context, id, ExtraStore.readDeadlines(context, id), false))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { ExtraStore.remove(context, it) }
    }

    override fun onDisabled(context: Context) {
        DailyTick.cancel(context, DeadlineWidget::class.java, ACTION_TICK)
    }

    companion object {
        const val ACTION_TOGGLE = "com.timesince.app.DEADLINE_TOGGLE"
        const val ACTION_TICK = "com.timesince.app.DEADLINE_TICK"
        private const val EXTRA_KEY = "deadline_key"

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DeadlineWidget::class.java))
            if (ids.isEmpty()) {
                DailyTick.cancel(context, DeadlineWidget::class.java, ACTION_TICK)
                return
            }
            for (id in ids) {
                manager.updateAppWidget(
                    id,
                    if (ExtraStore.isRemoved(context, id)) {
                        RemovedWidget.build(context, id, DeadlineConfigActivity::class.java)
                    } else {
                        build(context, id, ExtraStore.readDeadlines(context, id), false)
                    }
                )
            }
            DailyTick.schedule(context, DeadlineWidget::class.java, ACTION_TICK)
        }

        /** "3 to do · next: Database assignment 3, tomorrow", for the app's list. */
        fun summary(cfg: DeadlineCfg): String {
            val today = LocalDate.now()
            val items = DeadlineMath.parse(cfg.text, today).items
            if (items.isEmpty()) return "No deadlines yet. Tap to add."
            val ordered = DeadlineMath.order(items, cfg.done)
            val left = ordered.count { DeadlineMath.key(it) !in cfg.done }
            if (left == 0) return "All " + items.size + " done"
            val next = ordered[0]
            return left.toString() + " to do · next: " + next.title + ", " +
                DeadlineMath.whenLabel(next.day, today.toEpochDay()).lowercase()
        }

        /** Also used by the settings screen with preview = true. */
        fun build(context: Context, id: Int, cfg: DeadlineCfg, preview: Boolean): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_deadlines)
            val look = cfg.look
            LookUtil.applyBackground(views, look)

            val muted = LookUtil.muted(look.fg)
            val today = LocalDate.now().toEpochDay()
            val ordered = DeadlineMath.order(DeadlineMath.parse(cfg.text, LocalDate.now()).items, cfg.done)
            val left = ordered.count { DeadlineMath.key(it) !in cfg.done }

            views.setTextColor(R.id.d_title, look.accent)
            views.setTextColor(R.id.d_count, muted)
            val hidden = ordered.size - DEADLINE_ROWS.size
            views.setViewVisibility(R.id.d_count, if (ordered.isEmpty()) View.GONE else View.VISIBLE)
            views.setTextViewText(
                R.id.d_count,
                (if (left == 0) "All done" else "$left left") + (if (hidden > 0) " · +$hidden" else "")
            )

            DEADLINE_ROWS.forEachIndexed { i, r ->
                if (ordered.isEmpty() && i == 0) {
                    views.setViewVisibility(r.row, View.VISIBLE)
                    views.setViewVisibility(r.box, View.GONE)
                    views.setViewVisibility(r.whenText, View.GONE)
                    views.setTextViewText(r.text, "Tap to add your assignments")
                    views.setTextColor(r.text, muted)
                } else if (i < ordered.size) {
                    val d = ordered[i]
                    val key = DeadlineMath.key(d)
                    val done = key in cfg.done
                    val diff = d.day - today
                    views.setViewVisibility(r.row, View.VISIBLE)
                    views.setViewVisibility(r.box, View.VISIBLE)
                    views.setViewVisibility(r.whenText, View.VISIBLE)
                    views.setImageViewResource(r.box, if (done) R.drawable.ic_check_on else R.drawable.ic_check_off)
                    views.setInt(r.box, "setColorFilter", (if (done) look.accent else look.fg) or (0xFF shl 24))
                    views.setInt(r.box, "setImageAlpha", if (done) 255 else 150)
                    if (done) {
                        // A finished assignment is struck through and faded.
                        val struck = SpannableString(d.title)
                        struck.setSpan(StrikethroughSpan(), 0, struck.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        views.setTextViewText(r.text, struck)
                        views.setTextColor(r.text, muted)
                        views.setTextViewText(r.whenText, "Done")
                        views.setTextColor(r.whenText, muted)
                    } else {
                        views.setTextViewText(r.text, d.title)
                        views.setTextColor(r.text, look.fg)
                        views.setTextViewText(r.whenText, DeadlineMath.whenLabel(d.day, today))
                        views.setTextColor(
                            r.whenText,
                            when {
                                diff < 0 -> DEADLINE_LATE
                                diff <= 1 -> look.accent
                                else -> muted
                            }
                        )
                    }
                    if (!preview) views.setOnClickPendingIntent(r.row, tickIntent(context, id, i, key))
                } else {
                    views.setViewVisibility(r.row, View.GONE)
                }
            }

            if (!preview) {
                views.setOnClickPendingIntent(
                    R.id.w_root,
                    LookUtil.openSettings(context, id, DeadlineConfigActivity::class.java)
                )
            }
            return views
        }

        /**
         * Each widget and each row gets its own request code. The extra holds the assignment itself, not the row,
         * so a tap always lands on the assignment the person saw, even after the rows moved.
         */
        private fun tickIntent(context: Context, id: Int, row: Int, key: String): PendingIntent {
            val intent = Intent(context, DeadlineWidget::class.java)
                .setAction(ACTION_TOGGLE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(EXTRA_KEY, key)
            return PendingIntent.getBroadcast(
                context, id * 16 + row, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
