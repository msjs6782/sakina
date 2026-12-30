package com.sakina.app.data

import com.sakina.app.core.adhkar.AdhkarLibrary
import com.sakina.app.core.adhkar.Practice
import com.sakina.app.core.adhkar.Wird
import com.sakina.app.core.calendar.UmmAlQura
import com.sakina.app.core.prayer.PrayerKey
import com.sakina.app.core.prayer.PrayerSchedule
import com.sakina.app.core.today.DayLine
import com.sakina.app.core.today.DayPart
import com.sakina.app.core.today.DayRecords
import com.sakina.app.core.today.Deed
import com.sakina.app.core.today.MyDay
import com.sakina.app.core.today.NextDeed
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The day's page at one moment, for its screen, the home card and the widget. */
data class DayView(
    val date: LocalDate,
    val lines: List<DayLine>,
    val percent: Int,
    val part: DayPart,
    val next: NextDeed?,
    val ramadan: Boolean,
    /** False while the adhkar library is still loading (their totals are not known yet). */
    val ready: Boolean,
) {
    val done: Int get() = lines.count { it.complete }
    val complete: Boolean get() = lines.isNotEmpty() && percent >= 100
}

object MyDayData {
    /** The date and part of the day at the active place, or by the phone's clock when there is none. */
    fun moment(s: AppSettings, now: Instant): Pair<LocalDate, DayPart> {
        val loc = s.activeLocation?.takeIf { it.isUsable }
        val zone = loc?.zoneId ?: ZoneId.systemDefault()
        val local = now.atZone(zone)
        val date = local.toLocalDate()
        if (loc != null) {
            val day = PrayerSchedule(loc.point, zone, s.calcConfig).day(date)
            val passed = PrayerKey.entries.filter { k -> day[k].instant?.let { !it.isAfter(now) } == true }
            // A place without some of its times (polar days) falls back to the clock.
            if (PrayerKey.entries.all { day[it].instant != null }) return date to DayPart.of(passed.lastOrNull())
        }
        val part = when (local.hour) {
            in 0..4 -> DayPart.NIGHT
            5 -> DayPart.FAJR
            in 6..11 -> DayPart.MORNING
            in 12..14 -> DayPart.DHUHR
            in 15..17 -> DayPart.ASR
            18 -> DayPart.MAGHRIB
            else -> DayPart.ISHA
        }
        return date to part
    }

    fun view(tools: ToolsState, quran: QuranState?, lib: AdhkarLibrary?, date: LocalDate, part: DayPart): DayView {
        val adhkar = if (lib == null) emptyMap() else listOf(Deed.MORNING, Deed.EVENING, Deed.SLEEP).mapNotNull { d ->
            lib.practice(d.id)?.let { p -> d.id to Wird.summary(tools.progress, Wird.key(date.toString(), p.id, Practice.MAIN_SESSION), lib.itemsOf(p)) }
        }.toMap()
        val rec = DayRecords(tools.prayed, adhkar, quran?.khatma, quran?.hifz.orEmpty(), tools.tasbihDays)
        val ramadan = UmmAlQura.isRamadan(date) == true
        val lines = MyDay.lines(tools.myDay, date, rec, ramadan)
        return DayView(date, lines, MyDay.percent(lines), part, MyDay.next(lines, part, tools.prayed, date), ramadan, lib != null)
    }
}
