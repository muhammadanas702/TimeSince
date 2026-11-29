package com.timesince.app

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Home screen of the app: a live preview, an Add button for every kind of widget, and the list of
 * widgets already on the home screen (tap one to change its settings).
 */
class MainActivity : Activity() {

    /** One kind of widget: how it is grouped, how to add it, which screen edits it, and how to describe a placed one. */
    private class WidgetKind(
        val category: String,
        val title: String,
        val blurb: String,
        val receiver: Class<*>,
        val config: Class<*>,
        val describe: (Int) -> ListInfo
    )

    private class ListInfo(val title: String, val sub: String, val color: Int)

    /** A widget on the home screen, with what to show for it in the list. */
    private class PlacedWidget(val kind: WidgetKind, val id: Int, val info: ListInfo)

    /** The groups of the "Add a widget" section, in the order they are shown. */
    private val categories = listOf(CAT_TIME, CAT_STUDENT, CAT_DAILY)

    private val kinds: List<WidgetKind> = listOf(
        WidgetKind(
            CAT_TIME, "Time Since",
            "Years, months, days and a live clock since or until a date.",
            TimeSinceWidget::class.java, ConfigActivity::class.java
        ) { id -> describeSince(id) },
        WidgetKind(
            CAT_TIME, "Clock and Date",
            "A big live clock with today's date.",
            ClockWidget::class.java, ClockConfigActivity::class.java
        ) { id -> describeClock(id) },
        WidgetKind(
            CAT_TIME, "World Clock",
            "Your time plus 1 to 6 cities. Search any city or country.",
            WorldClockWidget::class.java, WorldClockConfigActivity::class.java
        ) { id -> describeWorld(id) },
        WidgetKind(
            CAT_TIME, "Month Calendar",
            "A month at a glance, today circled, arrows for other months.",
            CalendarWidget::class.java, CalendarConfigActivity::class.java
        ) { id -> describeCalendar(id) },
        WidgetKind(
            CAT_TIME, "Event Countdown",
            "Many events with the days left. Name it, repeat birthdays, get alerts.",
            EventsWidget::class.java, EventsConfigActivity::class.java
        ) { id -> describeEvents(id) },
        WidgetKind(
            CAT_STUDENT, "Class Timetable",
            "Today's classes with their times. The class on now is highlighted.",
            TimetableWidget::class.java, TimetableConfigActivity::class.java
        ) { id -> describeTimetable(id) },
        WidgetKind(
            CAT_STUDENT, "Attendance Tracker",
            "Tap a tick or a cross per class and see how many you can still miss.",
            AttendanceWidget::class.java, AttendanceConfigActivity::class.java
        ) { id -> describeAttendance(id) },
        WidgetKind(
            CAT_STUDENT, "Assignment Deadlines",
            "Assignments with the days left, soonest first. Tap one to tick it off.",
            DeadlineWidget::class.java, DeadlineConfigActivity::class.java
        ) { id -> describeDeadlines(id) },
        WidgetKind(
            CAT_STUDENT, "Exam Countdown",
            "A soft ring that fills as your exam comes closer.",
            ExamWidget::class.java, ExamConfigActivity::class.java
        ) { id -> describeExam(id) },
        WidgetKind(
            CAT_STUDENT, "Focus Timer",
            "A Pomodoro timer: start, pause, skip, and an alert when it ends.",
            FocusWidget::class.java, FocusConfigActivity::class.java
        ) { id -> describeFocus(id) },
        WidgetKind(
            CAT_DAILY, "Day Progress",
            "Soft bars for how far through today, the week, the month and the year.",
            DayProgressWidget::class.java, DayProgressConfigActivity::class.java
        ) { id -> describeProgress(id) },
        WidgetKind(
            CAT_DAILY, "Habit Streak",
            "One habit, one tap a day, your streak and the last seven days.",
            HabitWidget::class.java, HabitConfigActivity::class.java
        ) { id -> describeHabit(id) },
        WidgetKind(
            CAT_DAILY, "Sticky Note",
            "A pastel note, or a checklist you tick on the home screen.",
            NoteWidget::class.java, NoteConfigActivity::class.java
        ) { id -> describeNote(id) },
        WidgetKind(
            CAT_DAILY, "Quote of the Day",
            "A short, soft quote that is new every day. Built-in or your own.",
            QuoteWidget::class.java, QuoteConfigActivity::class.java
        ) { id -> describeQuote(id) }
    )

    private lateinit var list: LinearLayout
    private lateinit var empty: TextView
    private lateinit var summary: TextView
    private lateinit var widgetsLabel: TextView

    /** What the list on screen was built from; when it is the same again, the list is left alone. */
    private var listSignature = ""

    // In-app update
    private lateinit var updateCard: View
    private lateinit var upSub: TextView
    private lateinit var upProgress: ProgressBar
    private lateinit var upButton: Button
    private lateinit var btnCheck: Button
    private lateinit var tvStatus: TextView
    private var latest: Updater.Release? = null
    private var checking = false

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        list = findViewById(R.id.list_widgets)
        empty = findViewById(R.id.tv_empty)
        summary = findViewById(R.id.tv_summary)
        widgetsLabel = findViewById(R.id.tv_widgets_label)

        buildAddButtons()
        setupUpdates()
    }

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    /** The "Add a widget" section: a heading per group, and one row with an Add button per kind of widget. */
    private fun buildAddButtons() {
        val pinList = findViewById<LinearLayout>(R.id.pin_list)
        val hint = findViewById<TextView>(R.id.tv_pin_hint)
        val manager = AppWidgetManager.getInstance(this)
        if (!manager.isRequestPinAppWidgetSupported) {
            pinList.visibility = View.GONE
            hint.visibility = View.VISIBLE
            return
        }
        val inflater = LayoutInflater.from(this)
        for (category in categories) {
            val heading = inflater.inflate(R.layout.item_category, pinList, false) as TextView
            heading.text = category
            pinList.addView(heading)
            for (kind in kinds.filter { it.category == category }) {
                val row = inflater.inflate(R.layout.item_add_widget, pinList, false)
                row.findViewById<TextView>(R.id.ad_title).text = kind.title
                row.findViewById<TextView>(R.id.ad_blurb).text = kind.blurb
                row.findViewById<Button>(R.id.ad_button).setOnClickListener {
                    manager.requestPinAppWidget(ComponentName(this, kind.receiver), null, null)
                }
                pinList.addView(row)
            }
        }
    }

    private fun refresh() {
        renderList()
    }

    // ---- In-app update ------------------------------------------------------------------------

    private fun updatePrefs() = getSharedPreferences("time_since_update", MODE_PRIVATE)

    private fun setupUpdates() {
        updateCard = findViewById(R.id.update_card)
        upSub = findViewById(R.id.up_sub)
        upProgress = findViewById(R.id.up_progress)
        upButton = findViewById(R.id.up_button)
        btnCheck = findViewById(R.id.btn_check_update)
        tvStatus = findViewById(R.id.tv_update_status)

        findViewById<TextView>(R.id.tv_version).text = "Version " + Updater.installedVersion(this)
        upButton.setOnClickListener { startUpdate() }
        btnCheck.setOnClickListener { checkForUpdates(true) }

        // A release found earlier shows at once; then look again if the last look is over an hour old.
        val prefs = updatePrefs()
        val version = prefs.getString("ver", null)
        val url = prefs.getString("url", null)
        if (version != null && url != null) {
            showRelease(Updater.Release(version, url, prefs.getLong("size", -1L)))
        }
        if (System.currentTimeMillis() - prefs.getLong("checked", 0L) > ONE_HOUR_MS) checkForUpdates(false)
    }

    /** Shows the update card when [release] is newer than the installed version, otherwise hides it. */
    private fun showRelease(release: Updater.Release?) {
        latest = release
        val installed = Updater.installedVersion(this)
        if (release == null || !Updater.isNewer(release.version, installed)) {
            updateCard.visibility = View.GONE
            return
        }
        val mb = if (release.size > 0) " (" + String.format(Locale.ENGLISH, "%.1f", release.size / 1048576.0) + " MB)" else ""
        upSub.text = "Version " + release.version + " is ready" + mb + ". You have " + installed + ". Your widgets and settings stay."
        updateCard.visibility = View.VISIBLE
    }

    private fun checkForUpdates(manual: Boolean) {
        if (checking) return
        checking = true
        if (manual) {
            btnCheck.isEnabled = false
            tvStatus.text = "Checking..."
        }
        Thread {
            var release: Updater.Release? = null
            var problem: String? = null
            try {
                release = Updater.fetchLatest()
            } catch (e: Exception) {
                problem = Updater.explain(e)
            }
            val found = release
            val failure = problem
            runOnUiThread {
                checking = false
                if (isDestroyed) return@runOnUiThread
                btnCheck.isEnabled = true
                if (failure != null) {
                    if (manual) tvStatus.text = "Could not check for updates (" + failure + "). Try again later."
                    return@runOnUiThread
                }
                val e = updatePrefs().edit().putLong("checked", System.currentTimeMillis())
                if (found != null) {
                    e.putString("ver", found.version).putString("url", found.apkUrl).putLong("size", found.size)
                } else {
                    e.remove("ver").remove("url").remove("size")
                }
                e.apply()
                showRelease(found)
                if (manual) {
                    if (updateCard.visibility == View.VISIBLE) {
                        tvStatus.text = "A new version is ready. Tap Update now at the top."
                        findViewById<ScrollView>(R.id.main_scroll).smoothScrollTo(0, 0)
                    } else {
                        tvStatus.text = "You have the latest version."
                    }
                }
            }
        }.start()
    }

    private fun startUpdate() {
        val release = latest ?: return
        if (downloading) {
            Toast.makeText(this, "Already downloading. Please wait.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Updater.canInstall(this)) {
            Toast.makeText(
                this,
                "Allow Time Since to install updates, then come back and tap Update now.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Updater.installPermissionIntent(this))
            return
        }

        downloading = true
        upButton.isEnabled = false
        upButton.text = "Downloading..."
        upProgress.isIndeterminate = true
        upProgress.visibility = View.VISIBLE

        val app = applicationContext
        Thread {
            var problem: String? = null
            try {
                Updater.downloadAndInstall(app, release) { percent ->
                    runOnUiThread { if (!isDestroyed) showProgress(percent) }
                }
            } catch (e: Exception) {
                problem = Updater.explain(e)
            }
            val failure = problem
            downloading = false
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                upButton.isEnabled = true
                upProgress.visibility = View.GONE
                if (failure == null) {
                    upButton.text = "Update now"
                    upSub.text = "Downloaded. Confirm Android's question to finish installing."
                } else {
                    upButton.text = "Try again"
                    upSub.text = "The download did not work (" + failure + "). Tap Try again."
                }
            }
        }.start()
    }

    private fun showProgress(percent: Int) {
        if (percent < 0) {
            upProgress.isIndeterminate = true
            return
        }
        upProgress.isIndeterminate = false
        upProgress.progress = percent
        upButton.text = "Downloading... $percent%"
    }

    /** Every widget on the home screen, of every kind, with Edit and Delete. Tapping a row also opens its settings. */
    private fun renderList() {
        val manager = AppWidgetManager.getInstance(this)

        // First collect what every placed widget says about itself.
        val items = ArrayList<PlacedWidget>()
        for (kind in kinds) {
            for (id in manager.getAppWidgetIds(ComponentName(this, kind.receiver))) {
                // A widget deleted here stays on the home screen as a tile until the user removes it.
                if (ExtraStore.isRemoved(this, id)) continue
                // One widget with unreadable settings must not take the whole screen down.
                val info = try {
                    kind.describe(id)
                } catch (e: Exception) {
                    ListInfo(kind.title, "Tap to open its settings.", getColor(R.color.accent))
                }
                items.add(PlacedWidget(kind, id, info))
            }
        }
        val count = items.size
        empty.visibility = if (count == 0) View.VISIBLE else View.GONE
        widgetsLabel.text = if (count == 0) "Your widgets" else "Your widgets \u00B7 $count"
        summary.text = kinds.size.toString() + " kinds of widgets \u00B7 " +
            (if (count == 0) "none on your home screen yet" else "$count on your home screen")

        // The list is rebuilt only when something in it changed, so it does not flicker or lose a tap every 30 seconds.
        val signature = items.joinToString("\n") { it.kind.title + "|" + it.id + "|" + it.info.title + "|" + it.info.sub + "|" + it.info.color }
        if (signature == listSignature) return
        listSignature = signature

        list.removeAllViews()
        val inflater = LayoutInflater.from(this)
        for (item in items) {
            val kind = item.kind
            val id = item.id
            val info = item.info
            val row = inflater.inflate(R.layout.item_widget, list, false)

            row.findViewById<TextView>(R.id.it_kind).text = kind.title.uppercase(Locale.ENGLISH)
            row.findViewById<TextView>(R.id.it_title).text = info.title
            row.findViewById<TextView>(R.id.it_sub).text = info.sub

            val dot = GradientDrawable()
            dot.shape = GradientDrawable.OVAL
            dot.setColor(info.color)
            row.findViewById<View>(R.id.it_dot).background = dot

            val edit = View.OnClickListener {
                startActivity(
                    Intent(this, kind.config)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                )
            }
            row.setOnClickListener(edit)
            row.findViewById<Button>(R.id.it_edit).setOnClickListener(edit)
            row.findViewById<Button>(R.id.it_delete).setOnClickListener { confirmDelete(kind, id, info.title) }
            list.addView(row)
        }
    }

    private fun confirmDelete(kind: WidgetKind, id: Int, name: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete this widget?")
            .setMessage(
                name + "\n\nIts settings and alerts are erased. Android does not let an app take a widget " +
                    "off your home screen, so it stays there as a small \"Deleted\" tile. Press and hold the " +
                    "tile, then tap Remove, to clear it away."
            )
            .setPositiveButton("Delete") { _, _ -> deleteWidget(kind, id) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Erases the settings and alerts of one widget and turns it into the "Deleted" tile. */
    private fun deleteWidget(kind: WidgetKind, id: Int) {
        Store.remove(this, id)
        FocusWidget.cancelAlarm(this, id) // a running Focus Timer must not ring any more
        ExtraStore.remove(this, id)
        ExtraStore.setRemoved(this, id, true)
        AppWidgetManager.getInstance(this).updateAppWidget(id, RemovedWidget.build(this, id, kind.config))
        EventAlerts.process(this) // its alerts stop
        Toast.makeText(
            this,
            "Widget deleted. On the home screen, press and hold its tile and tap Remove to clear it.",
            Toast.LENGTH_LONG
        ).show()
        renderList()
    }

    private fun describeSince(id: Int): ListInfo {
        val cfg = Store.forWidget(this, id)
        val p = TimeMath.compute(cfg.start, LocalDateTime.now())
        return ListInfo(
            cfg.label.ifBlank { if (p.future) "Time until" else "Time since" },
            TimeMath.daysLabel(p.totalDays) + (if (p.future) " to go · " else " · ") +
                DATE_FMT.format(cfg.start),
            cfg.accent
        )
    }

    private fun describeClock(id: Int): ListInfo {
        val cfg = ExtraStore.readClock(this, id)
        val sub = (if (cfg.h24) "24-hour" else "12-hour") + (if (cfg.seconds) " · with seconds" else "")
        return ListInfo("Clock and Date", sub, cfg.look.accent)
    }

    private fun describeWorld(id: Int): ListInfo {
        val cfg = ExtraStore.readWorld(this, id)
        val names = cfg.zones.joinToString(" · ") {
            if (cfg.shortNames) Cities.shortName(it) else it.name
        }
        return ListInfo("World Clock", names, cfg.look.accent)
    }

    private fun describeEvents(id: Int): ListInfo {
        val cfg = ExtraStore.readEvents(this, id)
        val next = EventMath.order(cfg.events, LocalDateTime.now()).firstOrNull()
        val sub = if (next == null) {
            "No events yet. Tap to add some."
        } else {
            val n = cfg.events.size
            n.toString() + (if (n == 1) " event" else " events") + " · " +
                next.item.name + ": " + EventMath.label(next)
        }
        return ListInfo(cfg.title.ifBlank { "Event Countdown" }, sub, cfg.look.accent)
    }

    private fun describeProgress(id: Int): ListInfo {
        val cfg = ExtraStore.readProgress(this, id)
        return ListInfo("Day Progress", DayProgressWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeNote(id: Int): ListInfo {
        val cfg = ExtraStore.readNote(this, id)
        return ListInfo(cfg.title.ifBlank { "Sticky Note" }, NoteWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeHabit(id: Int): ListInfo {
        val cfg = ExtraStore.readHabit(this, id)
        return ListInfo(cfg.name.ifBlank { "Habit Streak" }, HabitWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeQuote(id: Int): ListInfo {
        val cfg = ExtraStore.readQuote(this, id)
        return ListInfo("Quote of the Day", QuoteWidget.summary(id, cfg), cfg.look.accent)
    }

    private fun describeAttendance(id: Int): ListInfo {
        val cfg = ExtraStore.readAttendance(this, id)
        return ListInfo("Attendance Tracker", AttendanceWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeExam(id: Int): ListInfo {
        val cfg = ExtraStore.readExam(this, id)
        return ListInfo("Exam Countdown", ExamWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeDeadlines(id: Int): ListInfo {
        val cfg = ExtraStore.readDeadlines(this, id)
        return ListInfo("Assignment Deadlines", DeadlineWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeFocus(id: Int): ListInfo {
        val cfg = ExtraStore.readFocus(this, id)
        return ListInfo("Focus Timer", FocusWidget.summary(cfg, ExtraStore.readFocusState(this, id)), cfg.look.accent)
    }

    private fun describeTimetable(id: Int): ListInfo {
        val cfg = ExtraStore.readTimetable(this, id)
        return ListInfo("Class Timetable", TimetableWidget.summary(cfg), cfg.look.accent)
    }

    private fun describeCalendar(id: Int): ListInfo {
        val cfg = ExtraStore.readCalendar(this, id)
        val sub = "Week starts on " + (if (cfg.mondayFirst) "Monday" else "Sunday")
        return ListInfo("Month Calendar", sub, cfg.look.accent)
    }

    companion object {
        private const val CAT_TIME = "Time and date"
        private const val CAT_STUDENT = "Student"
        private const val CAT_DAILY = "Daily life"

        private val DATE_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        private const val ONE_HOUR_MS = 60L * 60L * 1000L

        /** True while an update is being downloaded, also after the screen was turned and recreated. */
        @Volatile
        private var downloading = false
    }
}
