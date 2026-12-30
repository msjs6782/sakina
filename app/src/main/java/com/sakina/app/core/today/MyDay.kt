package com.sakina.app.core.today

import com.sakina.app.core.prayer.PrayerKey
import com.sakina.app.core.prayer.PrayerLog
import com.sakina.app.core.quran.HifzItem
import com.sakina.app.core.quran.Khatma
import com.sakina.app.core.quran.KhatmaPlan
import kotlinx.serialization.Serializable
import java.time.LocalDate

/**
 * What a day's page can hold. [manual] ones are ticked by hand; the others follow what is already recorded in the
 * app (the prayer log, the adhkar counters, the khatma plan, the memorisation reviews and the tasbih).
 * [id] is stored: never change it.
 */
enum class Deed(val id: String, val manual: Boolean, val ramadanOnly: Boolean = false) {
    PRAYERS("prayers", false),
    MORNING("morning", false),
    DUHA("duha", true),
    /** Today's portion of the khatma plan; ticked by hand when there is no plan. */
    QURAN("quran", false),
    HIFZ("hifz", false),
    EVENING("evening", false),
    TASBIH("tasbih", false),
    SADAQA("sadaqa", true),
    FAST("fast", true, ramadanOnly = true),
    TARAWEEH("taraweeh", true, ramadanOnly = true),
    WITR("witr", true),
    SLEEP("sleep", false);

    companion object {
        fun of(id: String): Deed? = entries.firstOrNull { it.id == id }
        /** On from the start: what most of the app's daily pages already record. The rest is the reader's choice. */
        val DEFAULTS = listOf(PRAYERS, MORNING, QURAN, HIFZ, EVENING)
        /** The ones that can be switched on and off (the Ramadan ones come and go with the month). */
        val CHOICES = entries.filter { !it.ramadanOnly }
    }
}

/** Something the user added in their own words, ticked by hand. */
@Serializable
data class OwnDeed(val id: String, val title: String)

/** The day page's choices and its log; on the device only. */
@Serializable
data class MyDayState(
    val on: List<String> = Deed.DEFAULTS.map { it.id },
    val own: List<OwnDeed> = emptyList(),
    /** Civil date (ISO) → ids ticked by hand. */
    val ticks: Map<String, List<String>> = emptyMap(),
    /** Civil date (ISO) → how much of the day's page was done, in percent. */
    val days: Map<String, Int> = emptyMap(),
    val tasbihGoal: Int = 100,
    /** Fasting and taraweeh join the page by themselves during Ramadan. */
    val ramadan: Boolean = true,
)

/** One line of the day's page. [done] of [total] in its own unit (prayers, pages, adhkar, taps, or a single tick). */
data class DayLine(val id: String, val deed: Deed?, val title: String?, val done: Int, val total: Int, val manual: Boolean) {
    val complete: Boolean get() = total > 0 && done >= total
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    /** The five prayers weigh five; everything else one. */
    val weight: Int get() = if (deed == Deed.PRAYERS) 5 else 1
}

/** Where the day stands, from the last prayer time that has passed. */
enum class DayPart {
    NIGHT, FAJR, MORNING, DHUHR, ASR, MAGHRIB, ISHA;

    companion object {
        /** [last] is today's latest time that has passed; null before Fajr. */
        fun of(last: PrayerKey?): DayPart = when (last) {
            null -> NIGHT
            PrayerKey.FAJR -> FAJR
            PrayerKey.SUNRISE -> MORNING
            PrayerKey.DHUHR -> DHUHR
            PrayerKey.ASR -> ASR
            PrayerKey.MAGHRIB -> MAGHRIB
            PrayerKey.ISHA -> ISHA
        }
    }
}

/** What to do next: a line, and for the prayers the one waiting for its mark. */
data class NextDeed(val line: DayLine, val prayer: PrayerKey? = null)

/** Everything recorded elsewhere in the app that the day's page reads. */
data class DayRecords(
    val prayed: Map<String, Int> = emptyMap(),
    /** Done and total adhkar of a practice today (morning, evening, sleep); missing while the library loads. */
    val adhkar: Map<String, Pair<Int, Int>> = emptyMap(),
    val khatma: KhatmaPlan? = null,
    val hifz: List<HifzItem> = emptyList(),
    val tasbihDays: Map<String, Int> = emptyMap(),
)

object MyDay {
    const val KEEP_DAYS = 400L
    const val MAX_OWN = 8
    const val MAX_TITLE = 40
    val GOALS = 33..10_000

    /** The page of [date]. [ramadan]: whether the day falls in Ramadan. */
    fun lines(state: MyDayState, date: LocalDate, rec: DayRecords, ramadan: Boolean): List<DayLine> {
        val key = date.toString()
        val ticks = state.ticks[key].orEmpty().toSet()
        fun tick(d: Deed) = DayLine(d.id, d, null, if (d.id in ticks) 1 else 0, 1, manual = true)
        fun practice(d: Deed) = rec.adhkar[d.id].let { p ->
            DayLine(d.id, d, null, p?.first ?: 0, (p?.second ?: 1).coerceAtLeast(1), manual = false)
        }
        val out = mutableListOf<DayLine>()
        for (d in Deed.entries) {
            if (d.ramadanOnly) {
                if (ramadan && state.ramadan) out += tick(d)
                continue
            }
            if (d.id !in state.on) continue
            when (d) {
                Deed.PRAYERS -> out += DayLine(d.id, d, null, PrayerLog.count(rec.prayed, date), 5, manual = false)
                Deed.MORNING, Deed.EVENING, Deed.SLEEP -> out += practice(d)
                Deed.QURAN -> quran(rec.khatma, date)?.let { out += it } ?: run { out += tick(d) }
                Deed.HIFZ -> hifz(rec.hifz, date)?.let { out += it }
                Deed.TASBIH -> {
                    val goal = state.tasbihGoal.coerceIn(GOALS)
                    out += DayLine(d.id, d, null, (rec.tasbihDays[key] ?: 0).coerceAtMost(goal), goal, manual = false)
                }
                else -> out += tick(d)
            }
        }
        state.own.forEach { o -> out += DayLine(o.id, null, o.title, if (o.id in ticks) 1 else 0, 1, manual = true) }
        return out
    }

    /**
     * Today's pages of a running plan, or null when a tick by hand serves better: no plan, a plan that has not begun,
     * or a khatma finished on an earlier day.
     */
    private fun quran(plan: KhatmaPlan?, date: LocalDate): DayLine? {
        plan ?: return null
        val st = Khatma.status(plan, date)
        val readToday = plan.log.any { it.epochDay == date.toEpochDay() }
        fun line(done: Int, total: Int) = DayLine(Deed.QURAN.id, Deed.QURAN, null, done, total, manual = false)
        if (st.completed) return if (readToday) line(1, 1) else null
        if (st.overdue) {
            // Past the plan's end: the pages read today out of those left this morning.
            val before = plan.log.filter { it.epochDay < date.toEpochDay() }.maxByOrNull { it.epochDay }?.page ?: 0
            val read = if (readToday) (plan.progressPage - before).coerceAtLeast(0) else 0
            return line(read, read + st.behind)
        }
        val r = st.today ?: return null
        if (r.isEmpty()) return line(if (st.behind == 0) 1 else 0, 1)
        val total = r.last - r.first + 1
        return line((total - st.remainingToday).coerceIn(0, total), total)
    }

    /** Reviews due today and those made today; null when there was nothing to review. */
    private fun hifz(items: List<HifzItem>, date: LocalDate): DayLine? {
        val day = date.toEpochDay()
        val made = items.count { it.reviewedEpochDay == day }
        val due = items.count { it.dueEpochDay <= day }
        return if (made + due == 0) null else DayLine(Deed.HIFZ.id, Deed.HIFZ, null, made, made + due, manual = false)
    }

    /** How much of the page is done, in percent; 100 only when every line is complete. */
    fun percent(lines: List<DayLine>): Int {
        val all = lines.sumOf { it.weight }
        if (all == 0) return 0
        if (lines.all { it.complete }) return 100
        val p = lines.sumOf { (it.fraction * it.weight).toDouble() } * 100 / all
        return p.toInt().coerceIn(0, 99)
    }

    /**
     * What suits this part of the day best: a prayer whose time has come and is not marked yet, then the deeds of the
     * hour, then the rest. Nothing is offered outside its time (Duha after noon, the evening's adhkar in the morning),
     * and null means the page has nothing more for now.
     */
    fun next(lines: List<DayLine>, part: DayPart, prayed: Map<String, Int>, date: LocalDate): NextDeed? {
        lines.firstOrNull { it.deed == Deed.PRAYERS && !it.complete }?.let { l ->
            entered(part).lastOrNull { !PrayerLog.isDone(prayed, date, it) }?.let { return NextDeed(l, it) }
        }
        val order: List<Deed?> = when (part) {
            DayPart.NIGHT -> listOf(Deed.QURAN, Deed.HIFZ, Deed.TASBIH)
            DayPart.FAJR -> listOf(Deed.MORNING, Deed.QURAN, Deed.HIFZ, Deed.TASBIH, null, Deed.SADAQA)
            DayPart.MORNING -> listOf(Deed.MORNING, Deed.DUHA, Deed.QURAN, Deed.HIFZ, Deed.TASBIH, null, Deed.SADAQA)
            DayPart.DHUHR -> listOf(Deed.QURAN, Deed.HIFZ, Deed.TASBIH, null, Deed.SADAQA)
            DayPart.ASR -> listOf(Deed.EVENING, Deed.QURAN, Deed.HIFZ, Deed.TASBIH, null, Deed.SADAQA)
            DayPart.MAGHRIB -> listOf(Deed.FAST, Deed.EVENING, Deed.QURAN, Deed.HIFZ, Deed.TASBIH, null, Deed.SADAQA)
            DayPart.ISHA -> listOf(Deed.FAST, Deed.TARAWEEH, Deed.QURAN, Deed.HIFZ, Deed.TASBIH, null, Deed.SADAQA, Deed.WITR, Deed.SLEEP)
        }
        for (d in order) lines.firstOrNull { it.deed == d && !it.complete }?.let { return NextDeed(it) }
        return null
    }

    /** The prayers whose time has come by [part]. */
    fun entered(part: DayPart): List<PrayerKey> = PrayerKey.prayers.take(
        when (part) {
            DayPart.NIGHT -> 0
            DayPart.FAJR, DayPart.MORNING -> 1
            DayPart.DHUHR -> 2
            DayPart.ASR -> 3
            DayPart.MAGHRIB -> 4
            DayPart.ISHA -> 5
        }
    )

    private fun <V> recent(m: Map<String, V>, today: LocalDate): Map<String, V> {
        val oldest = today.minusDays(KEEP_DAYS)
        return m.filterKeys { runCatching { !LocalDate.parse(it).isBefore(oldest) }.getOrDefault(false) }
    }

    fun toggle(state: MyDayState, date: LocalDate, id: String): MyDayState {
        val key = date.toString()
        val cur = state.ticks[key].orEmpty()
        val next = if (id in cur) cur - id else cur + id
        val kept = recent(state.ticks, date)
        return state.copy(ticks = if (next.isEmpty()) kept - key else kept + (key to next))
    }

    /** Notes how much of [date] is done; the same state when nothing changed. */
    fun record(state: MyDayState, date: LocalDate, percent: Int): MyDayState {
        val key = date.toString()
        if ((state.days[key] ?: 0) == percent) return state
        val kept = recent(state.days, date)
        return state.copy(days = if (percent <= 0) kept - key else kept + (key to percent.coerceAtMost(100)))
    }

    fun setOn(state: MyDayState, d: Deed, on: Boolean): MyDayState =
        state.copy(on = Deed.CHOICES.map { it.id }.filter { if (it == d.id) on else it in state.on })

    /** Adds the user's own line; the same state when the title is blank, already there, or the page is full. */
    fun addOwn(state: MyDayState, title: String): MyDayState {
        val t = title.trim().replace(Regex("\\s+"), " ").take(MAX_TITLE)
        if (t.isEmpty() || state.own.size >= MAX_OWN || state.own.any { it.title == t }) return state
        val n = (state.own.mapNotNull { it.id.removePrefix("own").toIntOrNull() }.maxOrNull() ?: 0) + 1
        return state.copy(own = state.own + OwnDeed("own$n", t))
    }

    /** Removes the user's line and its ticks, so that a later line never takes them over. */
    fun removeOwn(state: MyDayState, id: String): MyDayState = state.copy(
        own = state.own.filterNot { it.id == id },
        ticks = state.ticks.mapValues { (_, v) -> v - id }.filterValues { it.isNotEmpty() },
    )

    /** The last [n] days, oldest first, with their percent. */
    fun history(state: MyDayState, today: LocalDate, n: Int): List<Pair<LocalDate, Int>> =
        (n - 1 downTo 0).map { today.minusDays(it.toLong()) }.map { it to (state.days[it.toString()] ?: 0) }

    /** Days whose page was completed in the last [n] days. */
    fun fullDays(state: MyDayState, today: LocalDate, n: Int): Int = history(state, today, n).count { it.second >= 100 }
}
