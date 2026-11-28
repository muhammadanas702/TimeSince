package com.timesince.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate

/**
 * Focus Timer (Pomodoro): a big countdown that the launcher keeps ticking by itself (a Chronometer), a play/pause
 * button, reset and skip. When a part runs out an exact alarm wakes the app, which counts the session, starts the
 * break and shows an alert (a notification, or one that rings). Each widget keeps its own timer.
 *
 * The timer state is stored as the clock time it runs out, so it survives a reboot or an update of the app. The
 * alarms are put back whenever a widget is redrawn, after a reboot and after an update.
 */
class FocusWidget : AppWidgetProvider() {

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
            ACTION_TOGGLE, ACTION_RESET, ACTION_SKIP -> press(context, intent)
            ACTION_DONE -> alarm(context, intent)
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> updateAll(context)
        }
    }

    /** One of the three buttons of the widget was tapped. */
    private fun press(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || ExtraStore.isRemoved(context, id)) return
        val now = System.currentTimeMillis()
        val cfg = ExtraStore.readFocus(context, id)
        // A part that ran out while the alarm was late is settled first, so the tap lands on the right part.
        var state = settle(context, id, cfg, ExtraStore.readFocusState(context, id), now)
        state = when (intent.action) {
            ACTION_TOGGLE -> FocusMath.toggle(cfg, state, now)
            ACTION_RESET -> FocusMath.reset(state)
            else -> FocusMath.skip(state)
        }
        ExtraStore.writeFocusState(context, id, state)
        redraw(context, id, cfg, state)
    }

    /** The alarm of one widget: the running part has run out. A stale alarm (the timer was paused or reset) is ignored. */
    private fun alarm(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || ExtraStore.isRemoved(context, id)) return
        val cfg = ExtraStore.readFocus(context, id)
        val state = settle(context, id, cfg, ExtraStore.readFocusState(context, id), System.currentTimeMillis())
        redraw(context, id, cfg, state)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach {
            cancelAlarm(context, it)
            ExtraStore.remove(context, it)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "com.timesince.app.FOCUS_TOGGLE"
        const val ACTION_RESET = "com.timesince.app.FOCUS_RESET"
        const val ACTION_SKIP = "com.timesince.app.FOCUS_SKIP"
        const val ACTION_DONE = "com.timesince.app.FOCUS_DONE"

        /** Redraws every Focus Timer, settles the ones that ran out meanwhile and puts the alarms back. */
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, FocusWidget::class.java))
            val now = System.currentTimeMillis()
            for (id in ids) {
                if (ExtraStore.isRemoved(context, id)) {
                    cancelAlarm(context, id)
                    manager.updateAppWidget(id, RemovedWidget.build(context, id, FocusConfigActivity::class.java))
                } else {
                    val cfg = ExtraStore.readFocus(context, id)
                    val state = settle(context, id, cfg, ExtraStore.readFocusState(context, id), now)
                    redraw(context, id, cfg, state)
                }
            }
        }

        /** Sets the alarm for the state and draws the widget. */
        private fun redraw(context: Context, id: Int, cfg: FocusCfg, state: FocusState) {
            schedule(context, id, state)
            AppWidgetManager.getInstance(context).updateAppWidget(id, build(context, id, cfg, state, false))
        }

        /**
         * If the running part has run out, moves on to the next part, saves it and announces it. Returns the
         * state to go on with.
         */
        private fun settle(context: Context, id: Int, cfg: FocusCfg, state: FocusState, now: Long): FocusState {
            if (!FocusMath.isDue(state, now)) return state
            val next = FocusMath.finish(cfg, state, now, LocalDate.now().toEpochDay())
            ExtraStore.writeFocusState(context, id, next)
            if (cfg.alert != EventAlerts.MODE_OFF && now - state.endMs <= FocusMath.ANNOUNCE_LIMIT_MS) {
                announce(context, cfg, state, next)
            }
            return next
        }

        private fun announce(context: Context, cfg: FocusCfg, before: FocusState, after: FocusState) {
            if (before.onBreak) {
                EventAlerts.post(
                    context, "Break is over", cfg.alert,
                    "Ready for the next focus session? Tap play on the widget."
                )
                return
            }
            val minutes = FocusMath.phaseMinutes(cfg, after)
            val count = FocusMath.doneToday(after, LocalDate.now().toEpochDay())
            val started = if (after.phase == FocusMath.RUNNING) " The timer has started." else ""
            EventAlerts.post(
                context, "Focus session done", cfg.alert,
                "Nice work! That is session $count today. Take a $minutes minute break.$started"
            )
        }

        /** "25 min focus · 5 min break · 3 today", for the app's list. */
        fun summary(cfg: FocusCfg, state: FocusState): String {
            val today = FocusMath.doneToday(state, LocalDate.now().toEpochDay())
            return cfg.focusMin.toString() + " min focus · " + cfg.breakMin + " min break · " + today + " today"
        }

        /** Also used by the settings screen with preview = true (always a ready timer, so the time shown is the chosen length). */
        fun build(context: Context, id: Int, cfg: FocusCfg, state: FocusState, preview: Boolean): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_focus)
            val look = cfg.look
            LookUtil.applyBackground(views, look)

            val now = System.currentTimeMillis()
            val accent = look.accent or (0xFF shl 24)
            val ink = look.fg or (0xFF shl 24)
            val running = state.phase == FocusMath.RUNNING && !preview
            val today = LocalDate.now().toEpochDay()

            views.setTextViewText(R.id.f_mode, FocusMath.modeLabel(state))
            views.setTextColor(R.id.f_mode, look.accent)
            views.setTextViewText(R.id.f_count, FocusMath.countLabel(FocusMath.doneToday(state, today)))
            views.setTextColor(R.id.f_count, LookUtil.muted(look.fg))
            views.setTextColor(R.id.f_time, look.fg)
            views.setTextColor(R.id.f_chrono, look.fg)

            if (running) {
                // The launcher ticks the countdown by itself. The extra second keeps it reading 25:00 at the start.
                val left = maxOf(0L, state.endMs - now)
                views.setViewVisibility(R.id.f_time, View.GONE)
                views.setViewVisibility(R.id.f_chrono, View.VISIBLE)
                views.setChronometerCountDown(R.id.f_chrono, true)
                views.setChronometer(R.id.f_chrono, SystemClock.elapsedRealtime() + left + 999L, null, true)
            } else {
                views.setViewVisibility(R.id.f_chrono, View.GONE)
                views.setViewVisibility(R.id.f_time, View.VISIBLE)
                views.setChronometer(R.id.f_chrono, SystemClock.elapsedRealtime(), null, false)
                views.setTextViewText(R.id.f_time, FocusMath.clock(FocusMath.remaining(cfg, state, now)))
            }

            // The big button is tinted with the accent color; the two small ones are quieter.
            views.setImageViewResource(R.id.f_main, if (running) R.drawable.ic_pause else R.drawable.ic_play)
            views.setInt(R.id.f_main, "setColorFilter", accent)
            views.setInt(R.id.f_main, "setImageAlpha", 255)
            views.setContentDescription(R.id.f_main, if (running) "Pause" else "Start")
            views.setInt(R.id.f_reset, "setColorFilter", ink)
            views.setInt(R.id.f_reset, "setImageAlpha", 170)
            views.setInt(R.id.f_skip, "setColorFilter", ink)
            views.setInt(R.id.f_skip, "setImageAlpha", 170)

            if (!preview) {
                views.setOnClickPendingIntent(R.id.w_root, LookUtil.openSettings(context, id, FocusConfigActivity::class.java))
                views.setOnClickPendingIntent(R.id.f_main, button(context, id, ACTION_TOGGLE, 1))
                views.setOnClickPendingIntent(R.id.f_reset, button(context, id, ACTION_RESET, 2))
                views.setOnClickPendingIntent(R.id.f_skip, button(context, id, ACTION_SKIP, 3))
            }
            return views
        }

        private fun button(context: Context, id: Int, action: String, slot: Int): PendingIntent {
            val intent = Intent(context, FocusWidget::class.java)
                .setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            return PendingIntent.getBroadcast(
                context, id * 4 + slot, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun alarmIntent(context: Context, id: Int, flags: Int): PendingIntent? {
            val intent = Intent(context, FocusWidget::class.java)
                .setAction(ACTION_DONE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            return PendingIntent.getBroadcast(context, id * 4, intent, flags or PendingIntent.FLAG_IMMUTABLE)
        }

        /** One exact alarm per running timer, at the moment it runs out. Any other state has no alarm. */
        private fun schedule(context: Context, id: Int, state: FocusState) {
            if (state.phase != FocusMath.RUNNING) {
                cancelAlarm(context, id)
                return
            }
            val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pending = alarmIntent(context, id, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
            try {
                if (exact) {
                    alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.endMs, pending)
                } else {
                    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.endMs, pending)
                }
            } catch (e: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, state.endMs, pending)
            }
        }

        /** Also called by the app when it deletes a Focus Timer. */
        fun cancelAlarm(context: Context, id: Int) {
            val pending = alarmIntent(context, id, PendingIntent.FLAG_NO_CREATE) ?: return
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
            pending.cancel()
        }
    }
}
