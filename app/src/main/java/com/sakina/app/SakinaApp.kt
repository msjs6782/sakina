package com.sakina.app

import android.app.Application
import com.sakina.app.alerts.AlertScheduler
import com.sakina.app.alerts.AlertState
import com.sakina.app.alerts.Channels
import com.sakina.app.alerts.SoundLibrary
import com.sakina.app.data.CityRepository
import com.sakina.app.data.LocationFetcher
import com.sakina.app.data.MushafRepository
import com.sakina.app.data.RecitationRepository
import com.sakina.app.data.QuranRepository
import com.sakina.app.data.QuranStateRepository
import com.sakina.app.data.SettingsRepository
import com.sakina.app.ui.Strings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class SakinaApp : Application() {
    lateinit var settings: SettingsRepository
        private set
    lateinit var cities: CityRepository
        private set
    lateinit var gps: LocationFetcher
        private set
    lateinit var alertState: AlertState
        private set
    lateinit var quran: QuranRepository
        private set
    lateinit var quranState: QuranStateRepository
        private set
    lateinit var mushaf: MushafRepository
        private set
    lateinit var recitations: RecitationRepository
        private set
    lateinit var tools: com.sakina.app.data.ToolsRepository
        private set
    lateinit var widgets: com.sakina.app.data.WidgetRepository
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
        cities = CityRepository(this)
        gps = LocationFetcher(this)
        alertState = AlertState(this)
        quran = QuranRepository(this)
        quranState = QuranStateRepository(this)
        mushaf = MushafRepository(this, appScope)
        recitations = RecitationRepository(this, appScope)
        tools = com.sakina.app.data.ToolsRepository(this)
        widgets = com.sakina.app.data.WidgetRepository(this)
        appScope.launch { tools.prune(java.time.LocalDate.now()) }
        // Whenever anything that affects alerts changes (and once at start), rebuild the alarm chain.
        appScope.launch {
            settings.settings
                .map { s -> listOf(s.alerts, s.calcConfig, s.activeLocation, s.language, s.arabicDigits, s.clock24, s.calendar, s.hijriOffset) }
                .distinctUntilChanged()
                .collect {
                    val s = settings.current()
                    Channels.ensure(this@SakinaApp, Strings(s.language, s.arabicDigits))
                    SoundLibrary.cleanup(this@SakinaApp, s)
                    AlertScheduler.run(this@SakinaApp, AlertScheduler.Run.REFRESH, "settings")
                }
        }
        // The khatma widget follows the plan and the reading position.
        appScope.launch {
            quranState.state.map { it.khatma }.distinctUntilChanged().collect {
                com.sakina.app.widgets.WidgetUpdater.request(this@SakinaApp, "quran")
            }
        }
        // The day's page keeps a small log (how much of each day was done), and its widget follows what is recorded.
        appScope.launch {
            combine(tools.state, quranState.state, settings.settings) { t, q, s -> Triple(t, q, s) }
                .distinctUntilChanged()
                .collectLatest { (t, q, s) ->
                    // Counting taps come fast: wait for a pause.
                    delay(900)
                    val now = com.sakina.app.data.AppClock.now()
                    val (date, part) = com.sakina.app.data.MyDayData.moment(s, now)
                    val v = com.sakina.app.data.MyDayData.view(t, q, tools.loadLibrary(), date, part)
                    if (com.sakina.app.core.today.MyDay.record(t.myDay, date, v.percent) !== t.myDay) {
                        tools.update { it.copy(myDay = com.sakina.app.core.today.MyDay.record(it.myDay, date, v.percent)) }
                    }
                    com.sakina.app.widgets.WidgetUpdater.request(this@SakinaApp, "myday")
                }
        }
        // Widgets, icon shortcuts and tiles follow the settings (place, method, language, style...); widgets only
        // redraw when what they show changes.
        appScope.launch {
            settings.settings.distinctUntilChanged().collect { s ->
                com.sakina.app.widgets.WidgetUpdater.request(this@SakinaApp, "settings")
                com.sakina.app.widgets.Shortcuts.publish(this@SakinaApp, s)
            }
        }
    }
}
