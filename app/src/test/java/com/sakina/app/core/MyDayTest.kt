package com.sakina.app.core

import com.sakina.app.core.prayer.PrayerKey
import com.sakina.app.core.prayer.PrayerLog
import com.sakina.app.core.quran.Hifz
import com.sakina.app.core.quran.Khatma
import com.sakina.app.core.today.DayPart
import com.sakina.app.core.today.DayRecords
import com.sakina.app.core.today.Deed
import com.sakina.app.core.today.MyDay
import com.sakina.app.core.today.MyDayState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MyDayTest {
    private val today = LocalDate.of(2026, 12, 31)
    private val adhkar = mapOf("morning" to (0 to 20), "evening" to (0 to 20), "sleep" to (0 to 10))

    private fun prayed(vararg k: PrayerKey) = k.fold(emptyMap<String, Int>()) { m, p -> PrayerLog.set(m, today, p, true, today) }
    private fun allPrayed() = prayed(*PrayerKey.prayers.toTypedArray())

    @Test fun pageFollowsWhatIsRecorded() {
        val plan = Khatma.create(today.minusDays(3), 30).copy(progressPage = 70)
        val lines = MyDay.lines(MyDayState(), today, DayRecords(prayed(PrayerKey.FAJR, PrayerKey.DHUHR), adhkar + ("morning" to (20 to 20)), plan), ramadan = false)
        assertEquals(listOf("prayers", "morning", "quran", "evening"), lines.map { it.id }) // nothing to review: no hifz line
        assertEquals(2, lines[0].done)
        assertTrue(lines[1].complete)
        // Day 4 of 30 is pages 61–80; ten of its twenty are read.
        assertEquals(10 to 20, lines[2].done to lines[2].total)
        // (2 prayers + 1 + 0.5) of 8 parts.
        assertEquals(43, MyDay.percent(lines))
    }

    @Test fun hundredOnlyWhenAllIsDone() {
        val rec = DayRecords(allPrayed(), adhkar.mapValues { it.value.second to it.value.second }, Khatma.create(today, 604).copy(progressPage = 1))
        val lines = MyDay.lines(MyDayState(), today, rec, false)
        assertEquals(100, MyDay.percent(lines))
        val almost = MyDay.lines(MyDayState(), today, rec.copy(adhkar = adhkar + ("morning" to (999 to 1000)) + ("evening" to (1 to 1))), false)
        assertEquals(99, MyDay.percent(almost))
        assertEquals(0, MyDay.percent(emptyList()))
    }

    @Test fun quranWithAndWithoutAPlan() {
        fun q(rec: DayRecords, s: MyDayState = MyDayState()) = MyDay.lines(s, today, rec, false).first { it.deed == Deed.QURAN }
        assertTrue(q(DayRecords()).manual)
        assertTrue(q(DayRecords(), MyDay.toggle(MyDayState(), today, "quran")).complete)
        // A plan that begins later (a Ramadan khatma made early) leaves the tick by hand until then.
        assertTrue(q(DayRecords(khatma = Khatma.create(today.plusDays(39), 30))).manual)
        // Behind: today's portion is untouched, so nothing of it counts yet.
        assertEquals(0 to 20, q(DayRecords(khatma = Khatma.create(today.minusDays(3), 30).copy(progressPage = 40))).let { it.done to it.total })
        // Ahead: today's portion is done.
        assertTrue(q(DayRecords(khatma = Khatma.create(today.minusDays(3), 30).copy(progressPage = 100))).complete)
        // Finished today, and finished before today.
        val done = Khatma.record(Khatma.create(today.minusDays(29), 30), 604, today)
        assertTrue(q(DayRecords(khatma = done)).let { it.complete && !it.manual })
        assertTrue(q(DayRecords(khatma = Khatma.record(Khatma.create(today.minusDays(30), 30), 604, today.minusDays(1)))).manual)
        // Past its end: what was read today out of what was left.
        val late = Khatma.record(Khatma.record(Khatma.create(today.minusDays(40), 30), 594, today.minusDays(2)), 598, today)
        assertEquals(4 to 10, q(DayRecords(khatma = late)).let { it.done to it.total })
    }

    @Test fun reviewsOfTheDayStayCounted() {
        val day = today.toEpochDay()
        var items = Hifz.add(Hifz.add(emptyList(), 67, 1, 5, day - 1), 67, 6, 10, day - 1)
        fun line() = MyDay.lines(MyDayState(), today, DayRecords(hifz = items), false).firstOrNull { it.deed == Deed.HIFZ }
        assertEquals(0 to 2, line()!!.let { it.done to it.total })
        items = items.map { if (it.from == 1) Hifz.review(it, true, day) else it }
        assertEquals(1 to 2, line()!!.let { it.done to it.total })
        items = items.map { if (it.from == 6) Hifz.review(it, false, day) else it }
        assertTrue(line()!!.complete)
        items = Hifz.add(emptyList(), 2, 1, 5, day) // due tomorrow
        assertNull(line())
    }

    @Test fun ramadanLinesComeAndGo() {
        val inRamadan = MyDay.lines(MyDayState(), today, DayRecords(), ramadan = true).map { it.id }
        assertTrue("fast" in inRamadan && "taraweeh" in inRamadan)
        assertTrue(MyDay.lines(MyDayState(), today, DayRecords(), ramadan = false).none { it.deed!!.ramadanOnly })
        assertTrue(MyDay.lines(MyDayState(ramadan = false), today, DayRecords(), ramadan = true).none { it.deed!!.ramadanOnly })
        assertTrue(Deed.CHOICES.none { it.ramadanOnly })
    }

    @Test fun nextFollowsTheHour() {
        val all = MyDayState(on = Deed.CHOICES.map { it.id })
        fun next(part: DayPart, rec: DayRecords, s: MyDayState = all, ramadan: Boolean = false) =
            MyDay.next(MyDay.lines(s, today, rec, ramadan), part, rec.prayed, today)
        // The latest prayer whose time has come and is not marked.
        assertEquals(PrayerKey.ASR, next(DayPart.ASR, DayRecords(prayed(PrayerKey.FAJR), adhkar))!!.prayer)
        // An earlier one that was left still shows once the later ones are marked.
        assertEquals(PrayerKey.DHUHR, next(DayPart.ASR, DayRecords(prayed(PrayerKey.FAJR, PrayerKey.ASR), adhkar))!!.prayer)
        val three = prayed(PrayerKey.FAJR, PrayerKey.DHUHR, PrayerKey.ASR)
        assertEquals(Deed.EVENING, next(DayPart.ASR, DayRecords(three, adhkar))!!.line.deed)
        assertEquals(Deed.MORNING, next(DayPart.MORNING, DayRecords(prayed(PrayerKey.FAJR), adhkar))!!.line.deed)
        assertEquals(Deed.DUHA, next(DayPart.MORNING, DayRecords(prayed(PrayerKey.FAJR), adhkar + ("morning" to (20 to 20))))!!.line.deed)
        assertEquals(Deed.FAST, next(DayPart.MAGHRIB, DayRecords(allPrayed(), adhkar), ramadan = true)!!.line.deed)
        // Before Fajr no prayer of the day is asked for.
        assertNull(next(DayPart.NIGHT, DayRecords(adhkar = adhkar))!!.prayer)
        // Duha is not offered after noon, nor the evening's adhkar before Asr.
        val few = MyDayState(on = listOf("duha", "evening"))
        assertNull(next(DayPart.DHUHR, DayRecords(adhkar = adhkar), few))
        assertEquals(DayPart.NIGHT, DayPart.of(null))
        assertEquals(DayPart.MORNING, DayPart.of(PrayerKey.SUNRISE))
    }

    @Test fun ownLinesAndTicks() {
        var s = MyDay.addOwn(MyDayState(), "  زيارة   الوالدة ")
        assertEquals("زيارة الوالدة", s.own.single().title)
        assertSame(s, MyDay.addOwn(s, "زيارة الوالدة"))
        assertSame(s, MyDay.addOwn(s, "   "))
        s = MyDay.addOwn(s, "قيام")
        s = MyDay.toggle(s, today, "own2")
        assertTrue(MyDay.lines(s, today, DayRecords(), false).last().complete)
        s = MyDay.toggle(MyDay.toggle(s, today, "own2"), today, "own1")
        assertEquals(listOf("own1"), s.ticks[today.toString()])
        s = MyDay.removeOwn(s, "own1")
        assertTrue(s.ticks.isEmpty())
        // A new line never takes over the id of one that is still there.
        assertEquals("own3", MyDay.addOwn(s, "صلة رحم").own.last().id)
        repeat(20) { s = MyDay.addOwn(s, "n$it") }
        assertEquals(MyDay.MAX_OWN, s.own.size)
        assertEquals(MyDay.MAX_TITLE, MyDay.addOwn(MyDayState(), "x".repeat(90)).own.single().title.length)
    }

    @Test fun choicesKeepTheirOrder() {
        var s = MyDay.setOn(MyDayState(), Deed.WITR, true)
        s = MyDay.setOn(s, Deed.DUHA, true)
        assertEquals(listOf("prayers", "morning", "duha", "quran", "hifz", "evening", "witr"), s.on)
        s = MyDay.setOn(s, Deed.PRAYERS, false)
        assertFalse("prayers" in s.on)
    }

    @Test fun historyIsKeptAndTrimmed() {
        var s = MyDayState(days = mapOf("2020-01-01" to 50))
        s = MyDay.record(s, today.minusDays(1), 100)
        s = MyDay.record(s, today, 40)
        assertFalse("2020-01-01" in s.days)
        assertSame(s, MyDay.record(s, today, 40))
        assertEquals(listOf(0, 0, 0, 0, 0, 100, 40), MyDay.history(s, today, 7).map { it.second })
        assertEquals(1, MyDay.fullDays(s, today, 30))
        assertFalse(today.toString() in MyDay.record(s, today, 0).days)
    }

    @Test fun tasbihGoal() {
        val s = MyDayState(on = listOf("tasbih"), tasbihGoal = 100)
        val l = MyDay.lines(s, today, DayRecords(tasbihDays = mapOf(today.toString() to 250)), false).single()
        assertTrue(l.complete)
        assertEquals(100, l.done)
    }
}
