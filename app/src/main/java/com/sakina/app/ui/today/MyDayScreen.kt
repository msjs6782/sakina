@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.sakina.app.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sakina.app.core.adhkar.Practice
import com.sakina.app.core.calendar.FastLog
import com.sakina.app.core.calendar.HijriDate
import com.sakina.app.core.calendar.UmmAlQura
import com.sakina.app.core.prayer.PrayerKey
import com.sakina.app.core.prayer.PrayerLog
import com.sakina.app.core.quran.Khatma
import com.sakina.app.core.today.DayLine
import com.sakina.app.core.today.DayPart
import com.sakina.app.core.today.Deed
import com.sakina.app.core.today.MyDay
import com.sakina.app.core.today.MyDayState
import com.sakina.app.data.AppSettings
import com.sakina.app.data.DayView
import com.sakina.app.data.MyDayData
import com.sakina.app.ui.LocalFmt
import com.sakina.app.ui.LocalMainVm
import com.sakina.app.ui.LocalStrings
import com.sakina.app.ui.MainViewModel
import com.sakina.app.ui.Route
import com.sakina.app.ui.components.DirectionalIcon
import com.sakina.app.ui.components.Divider
import com.sakina.app.ui.components.NoteText
import com.sakina.app.ui.components.SakinaIcons
import com.sakina.app.ui.components.ScreenBar
import com.sakina.app.ui.components.SectionCard
import com.sakina.app.ui.components.Stepper
import com.sakina.app.ui.components.SwitchRow
import com.sakina.app.ui.home.HeroSurface
import com.sakina.app.ui.home.PrayedMark
import com.sakina.app.ui.location.FullScreen
import com.sakina.app.ui.rememberNow
import com.sakina.app.ui.theme.Amiri
import com.sakina.app.ui.theme.LocalExtras
import com.sakina.app.ui.theme.SkyPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The day's page now, following every change of what is recorded. */
@Composable
private fun rememberDay(vm: MainViewModel, s: AppSettings, now: Instant): DayView {
    LaunchedEffect(Unit) { vm.loadAdhkar() }
    val tools by vm.tools.collectAsStateWithLifecycle()
    val quran by vm.quranState.collectAsStateWithLifecycle()
    val lib by vm.adhkar.collectAsStateWithLifecycle()
    val (date, part) = remember(s.activeLocation, s.calcConfig, now.epochSecond / 60) { MyDayData.moment(s, now) }
    return remember(tools, quran, lib, date, part) { MyDayData.view(tools, quran, lib, date, part) }
}

private fun period(p: DayPart) = when (p) {
    DayPart.NIGHT, DayPart.ISHA -> SkyPeriod.NIGHT
    DayPart.FAJR -> SkyPeriod.FAJR
    DayPart.MORNING -> SkyPeriod.MORNING
    DayPart.DHUHR -> SkyPeriod.NOON
    DayPart.ASR -> SkyPeriod.ASR
    DayPart.MAGHRIB -> SkyPeriod.MAGHRIB
}

private fun iconOf(l: DayLine): ImageVector = when (l.deed) {
    Deed.PRAYERS -> SakinaIcons.Check
    Deed.MORNING -> SakinaIcons.Sunrise
    Deed.DUHA -> SakinaIcons.Sun
    Deed.QURAN -> SakinaIcons.Book
    Deed.HIFZ -> SakinaIcons.Repeat
    Deed.EVENING -> SakinaIcons.Maghrib
    Deed.TASBIH -> SakinaIcons.Beads
    Deed.SADAQA -> SakinaIcons.Sparkle
    Deed.FAST -> SakinaIcons.Moon
    Deed.TARAWEEH -> SakinaIcons.Isha
    Deed.WITR -> SakinaIcons.Isha
    Deed.SLEEP -> SakinaIcons.Moon
    null -> SakinaIcons.Star
}

/** Opens what a line follows: its counter, its page, or its log. Lines ticked by hand have nothing to open. */
private fun opener(vm: MainViewModel, l: DayLine): (() -> Unit)? = when (l.deed) {
    Deed.PRAYERS -> ({ vm.push(Route.PrayerLog) })
    Deed.MORNING -> ({ vm.push(Route.Wird(Practice.MORNING)) })
    Deed.EVENING -> ({ vm.push(Route.Wird(Practice.EVENING)) })
    Deed.SLEEP -> ({ vm.push(Route.Wird(Practice.SLEEP)) })
    Deed.QURAN -> if (l.manual) ({ vm.push(Route.Khatma) }) else ({ vm.openKhatmaReading() })
    Deed.HIFZ -> ({ vm.push(Route.Hifz) })
    Deed.TASBIH -> ({ vm.push(Route.Tasbih) })
    Deed.DUHA, Deed.WITR -> ({ vm.push(Route.Night) })
    Deed.FAST, Deed.TARAWEEH -> ({ vm.push(Route.Ramadan) })
    else -> null
}

/** The ring: how much of the day is done, gold once it is complete. */
@Composable
private fun DayRing(percent: Int, size: Dp, onHero: Boolean) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    val ex = LocalExtras.current
    val cs = MaterialTheme.colorScheme
    val light = onHero && (ex.heroIsGradient || ex.art)
    val track = if (light) Color.White.copy(alpha = 0.22f) else cs.outlineVariant.copy(alpha = 0.6f)
    val fill = if (percent >= 100) (if (light) Color(0xFFF2D08A) else ex.gold) else if (light) Color.White else cs.primary
    val label = if (str.isAr) fmt.num(percent) + "٪" else "$percent%"
    Box(Modifier.size(size).semantics { contentDescription = label }.testTag("day_ring"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.minDimension * 0.1f
            val arc = Size(this.size.width - w, this.size.height - w)
            drawArc(track, 0f, 360f, false, Offset(w / 2, w / 2), arc, style = Stroke(w))
            if (percent > 0) drawArc(fill, -90f, 360f * percent / 100f, false, Offset(w / 2, w / 2), arc, style = Stroke(w, cap = StrokeCap.Round))
        }
        Text(label, style = if (size > 80.dp) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
            color = if (onHero) ex.heroOn else cs.onSurface, maxLines = 1)
    }
}

// ---------------------------------------------------------------- Home card

/** On Home: the ring, how many lines are done, and what suits this hour with one button. */
@Composable
fun MyDayHomeCard(s: AppSettings, now: Instant) {
    val vm = LocalMainVm.current ?: return
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    val v = rememberDay(vm, s, now)
    SectionCard(modifier = Modifier.clip(RoundedCornerShape(22.dp)).clickable { vm.push(Route.MyDay) }.testTag("home_my_day")) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            DayRing(v.percent, 62.dp, onHero = false)
            Column(Modifier.weight(1f)) {
                Text(str.myDayTitle, style = MaterialTheme.typography.titleMedium)
                val sub = when {
                    v.lines.isEmpty() -> str.myDayEmpty
                    v.complete -> str.myDayDone
                    v.next == null -> str.myDayNothingNow
                    else -> str.myDayNext + ": " + str.nextDeed(v.next)
                }
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("home_my_day_next"))
                if (v.lines.isNotEmpty() && !v.complete) NoteText(str.myDayCount(fmt.num(v.done), fmt.num(v.lines.size)))
            }
            DirectionalIcon(SakinaIcons.ChevronEnd, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- The page

/**
 * The day's page: the ring and what suits the hour, the day's lines, the week, and before Ramadan what to get ready.
 * Lines follow what the app already records; only what it cannot know is ticked by hand.
 */
@Composable
fun MyDayScreen(vm: MainViewModel, s: AppSettings) {
    val str = LocalStrings.current
    val now by rememberNow(30_000)
    val v = rememberDay(vm, s, now)
    val tools by vm.tools.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    FullScreen {
        Column(Modifier.fillMaxSize()) {
            ScreenBar(str.myDayTitle, onBack = { vm.pop() }, actions = {
                IconButton(onClick = { editing = !editing }, modifier = Modifier.testTag("my_day_edit")) {
                    Icon(if (editing) SakinaIcons.Check else SakinaIcons.Edit, if (editing) str.myDayEditDone else str.myDayEdit)
                }
            })
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp, vertical = 8.dp).testTag("my_day"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (editing) {
                    EditPage(vm, tools.myDay)
                } else {
                    Hero(vm, v)
                    if (v.lines.isEmpty()) {
                        SectionCard {
                            Text(str.myDayEmpty, style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = { editing = true }) { Text(str.myDayEdit) }
                        }
                    } else SectionCard {
                        v.lines.forEachIndexed { i, l ->
                            if (i > 0) Divider()
                            Line(vm, v, l, tools.prayed)
                        }
                    }
                    RamadanPrep(vm, s, v.date)
                    Week(tools.myDay, v.date)
                    NoteText(str.myDayNote)
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun Hero(vm: MainViewModel, v: DayView) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    val ex = LocalExtras.current
    HeroSurface(period(v.part), Modifier.fillMaxWidth(), corner = 26.dp) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                DayRing(v.percent, 104.dp, onHero = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(fmt.gregorian(v.date, withYear = false, withWeekday = true), style = MaterialTheme.typography.labelLarge, color = ex.heroOnMuted)
                    when {
                        v.complete -> Text(str.myDayDone, style = MaterialTheme.typography.titleLarge.copy(fontFamily = Amiri, fontWeight = FontWeight.Bold), color = ex.heroOn,
                            modifier = Modifier.testTag("my_day_done"))
                        v.next == null -> {
                            Text(str.myDayNothingNow, style = MaterialTheme.typography.titleLarge, color = ex.heroOn)
                            Text(str.myDayNothingBody, style = MaterialTheme.typography.bodySmall, color = ex.heroOnMuted)
                        }
                        else -> {
                            Text(str.myDayNext, style = MaterialTheme.typography.labelMedium, color = ex.heroOnMuted)
                            Text(str.nextDeed(v.next), style = MaterialTheme.typography.headlineSmall.copy(fontFamily = Amiri, fontWeight = FontWeight.Bold), color = ex.heroOn,
                                modifier = Modifier.testTag("my_day_next"))
                        }
                    }
                    if (v.lines.isNotEmpty()) Text(str.myDayCount(fmt.num(v.done), fmt.num(v.lines.size)), style = MaterialTheme.typography.bodyMedium, color = ex.heroOnMuted,
                        modifier = Modifier.testTag("my_day_count"))
                }
            }
            v.next?.let { n ->
                val open = opener(vm, n.line)
                val prayer = n.prayer
                when {
                    prayer != null -> FilledTonalButton(
                        onClick = { vm.updateTools { it.copy(prayed = PrayerLog.set(it.prayed, v.date, prayer, true, v.date)) } },
                        modifier = Modifier.fillMaxWidth().testTag("my_day_act"),
                    ) { Icon(SakinaIcons.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(str.iPrayed) }
                    n.line.manual -> FilledTonalButton(
                        onClick = { vm.updateTools { it.copy(myDay = MyDay.toggle(it.myDay, v.date, n.line.id)) } },
                        modifier = Modifier.fillMaxWidth().testTag("my_day_act"),
                    ) { Icon(SakinaIcons.Check, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(str.myDayEditDone) }
                    open != null -> FilledTonalButton(onClick = open, modifier = Modifier.fillMaxWidth().testTag("my_day_act")) { Text(str.myDayStart) }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Line(vm: MainViewModel, v: DayView, l: DayLine, prayed: Map<String, Int>) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    val cs = MaterialTheme.colorScheme
    val ex = LocalExtras.current
    val open = opener(vm, l)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (open != null) Modifier.clickable(onClick = open) else Modifier)
            .padding(vertical = 8.dp, horizontal = 4.dp).testTag("day_line_${l.id}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(iconOf(l), null, Modifier.size(22.dp), tint = if (l.complete) ex.gold else cs.primary)
        Column(Modifier.weight(1f)) {
            Text(str.lineName(l), style = MaterialTheme.typography.titleSmall, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val unknown = !l.manual && !v.ready && (l.deed == Deed.MORNING || l.deed == Deed.EVENING || l.deed == Deed.SLEEP)
            val sub = when {
                l.manual || unknown -> null
                l.deed == Deed.QURAN && l.total > 1 -> str.khatmaPagesDone(fmt.num(l.done), fmt.num(l.total))
                else -> str.ofTotal(fmt.num(l.done), fmt.num(l.total))
            }
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.testTag("day_sub_${l.id}"))
        }
        when {
            l.manual -> PrayedMark(l.complete, str.lineName(l), "day_tick_${l.id}") { vm.updateTools { it.copy(myDay = MyDay.toggle(it.myDay, v.date, l.id)) } }
            l.complete -> Icon(SakinaIcons.Check, null, Modifier.size(22.dp), tint = ex.gold)
            // Reading away from the app: today's portion can still be marked in one tap.
            l.deed == Deed.QURAN -> TextButton(onClick = { vm.updateQuran { q -> q.copy(khatma = q.khatma?.let { Khatma.finishToday(it, v.date) }) } }, modifier = Modifier.testTag("day_khatma_done")) { Text(str.myDayRead) }
            else -> DirectionalIcon(SakinaIcons.ChevronEnd, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
        }
    }
    if (l.deed == Deed.PRAYERS) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            PrayerKey.prayers.forEach { k ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    PrayedMark(PrayerLog.isDone(prayed, v.date, k), str.markPrayed(str.prayer(k)), "day_prayer_${k.name.lowercase()}") {
                        vm.updateTools { it.copy(prayed = PrayerLog.toggle(it.prayed, v.date, k, v.date)) }
                    }
                    Text(str.prayer(k), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    } else if (!l.manual && !l.complete && l.done > 0) {
        LinearProgressIndicator(progress = { l.fraction }, modifier = Modifier.fillMaxWidth().padding(start = 38.dp, end = 4.dp, bottom = 4.dp).height(4.dp).clip(RoundedCornerShape(50)))
    }
}

/** The last seven days as small rings, and how many days of the month were completed. */
@Composable
private fun Week(state: MyDayState, today: LocalDate) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    val cs = MaterialTheme.colorScheme
    val ex = LocalExtras.current
    SectionCard(title = str.myDayWeek, icon = SakinaIcons.Table, modifier = Modifier.testTag("my_day_week")) {
        Row(Modifier.fillMaxWidth()) {
            MyDay.history(state, today, 7).forEach { (d, p) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(34.dp).semantics { contentDescription = "$p%" }, contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val w = 4.dp.toPx()
                            val arc = Size(size.width - w, size.height - w)
                            drawArc(cs.outlineVariant.copy(alpha = 0.5f), 0f, 360f, false, Offset(w / 2, w / 2), arc, style = Stroke(w))
                            if (p > 0) drawArc(if (p >= 100) ex.gold else cs.primary, -90f, 3.6f * p, false, Offset(w / 2, w / 2), arc, style = Stroke(w, cap = StrokeCap.Round))
                        }
                        if (p >= 100) Icon(SakinaIcons.Check, null, Modifier.size(16.dp), tint = ex.gold)
                    }
                    Text(if (d == today) str.today else fmt.weekday(d.dayOfWeek, short = true), style = MaterialTheme.typography.labelSmall,
                        color = if (d == today) cs.primary else cs.onSurfaceVariant, maxLines = 1, textAlign = TextAlign.Center)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(str.myDayFull(fmt.num(MyDay.fullDays(state, today, 30))), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("my_day_full"))
    }
}

/** What is on the page: the app's own lines, the user's, and the tasbih goal. */
@Composable
private fun EditPage(vm: MainViewModel, state: MyDayState) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    var title by rememberSaveable { mutableStateOf("") }
    SectionCard(title = str.myDayEdit, icon = SakinaIcons.Edit, modifier = Modifier.testTag("my_day_choices")) {
        NoteText(str.myDayEditNote, Modifier.padding(bottom = 6.dp))
        Deed.CHOICES.forEach { d ->
            SwitchRow(d.id in state.on, str.deed(d), if (d.manual) str.myDayByHand else null, modifier = Modifier.testTag("day_on_${d.id}")) { on ->
                vm.updateTools { it.copy(myDay = MyDay.setOn(it.myDay, d, on)) }
            }
        }
        if (Deed.TASBIH.id in state.on) {
            Divider()
            // Rounds of 33, then hundreds.
            val goals = listOf(33, 99, 100, 200, 300, 500, 1000)
            val at = goals.indexOfFirst { it >= state.tasbihGoal }.coerceAtLeast(0)
            Stepper(at, str.myDayGoal, 0, goals.size - 1, fmt.num(goals[at])) { i -> vm.updateTools { it.copy(myDay = it.myDay.copy(tasbihGoal = goals[i])) } }
        }
        Divider()
        SwitchRow(state.ramadan, str.ramadanTitle, str.ramadanMyDay, modifier = Modifier.testTag("day_on_ramadan")) { on -> vm.updateTools { it.copy(myDay = it.myDay.copy(ramadan = on)) } }
    }
    SectionCard(title = str.myDayOwn, icon = SakinaIcons.Plus) {
        state.own.forEach { o ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(o.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = { vm.updateTools { it.copy(myDay = MyDay.removeOwn(it.myDay, o.id)) } }, modifier = Modifier.testTag("day_remove_${o.id}")) {
                    Icon(SakinaIcons.Trash, str.myDayRemove(o.title), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.own.size < MyDay.MAX_OWN) {
            OutlinedTextField(title, { title = it.take(MyDay.MAX_TITLE) }, singleLine = true, label = { Text(str.myDayOwnHint) }, modifier = Modifier.fillMaxWidth().testTag("day_own_title"))
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { val t = title; vm.updateTools { it.copy(myDay = MyDay.addOwn(it.myDay, t)) }; title = "" },
                enabled = title.isNotBlank(), modifier = Modifier.testTag("day_own_add"),
            ) { Text(str.myDayAdd) }
        }
    }
}

// ---------------------------------------------------------------- Before Ramadan

/** How long before Ramadan its card joins the page. */
private const val PREP_DAYS = 60L

/** In the two months before Ramadan: the days left, the make-up fasts still owed, and a khatma that starts with it. */
@Composable
private fun RamadanPrep(vm: MainViewModel, s: AppSettings, today: LocalDate) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    val h = UmmAlQura.fromGregorian(today) ?: return
    if (h.month == 9) return
    val year = if (h.month < 9) h.year else h.year + 1
    val start = UmmAlQura.toGregorian(HijriDate(year, 9, 1)) ?: return
    val length = UmmAlQura.monthLength(year, 9) ?: return
    val left = ChronoUnit.DAYS.between(today, start)
    if (left > PREP_DAYS) return
    val tools by vm.tools.collectAsStateWithLifecycle()
    val quran by vm.quranState.collectAsStateWithLifecycle()
    SectionCard(title = str.ramadanPrepTitle, icon = SakinaIcons.Moon, modifier = Modifier.testTag("ramadan_prep")) {
        Text(str.ramadanPrepIn(str.daysCount(fmt.num(left.toInt()), left)), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("ramadan_prep_days"))
        NoteText(fmt.gregorian(start, withYear = true, withWeekday = true))
        val since = tools.fastOwedSince?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val owed = FastLog.qadaRemaining(tools.fasts, tools.fastOwed, since)
        if (owed > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(str.ramadanPrepOwed(fmt.num(owed)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.openCalendar() }) { Text(str.ramadanPrepOwedOpen) }
        }
        Spacer(Modifier.height(8.dp))
        RamadanKhatmaButton(vm, quran.khatma, start, length)
    }
}

/** Plans a khatma over the month; asks first when another one is still in progress. */
@Composable
fun RamadanKhatmaButton(vm: MainViewModel, current: com.sakina.app.core.quran.KhatmaPlan?, start: LocalDate, length: Int) {
    val str = LocalStrings.current
    val fmt = LocalFmt.current
    var ask by remember { mutableStateOf(false) }
    fun set() = vm.updateQuran { it.copy(khatma = Khatma.create(start, length)) }
    if (current != null && current.startEpochDay == start.toEpochDay() && current.days == length) {
        Text(str.ramadanKhatmaSet(fmt.gregorian(start, withYear = false, withWeekday = true)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("ramadan_khatma_set"))
        return
    }
    OutlinedButton(onClick = { if (current != null && current.progressPage < Khatma.PAGES) ask = true else set() }, modifier = Modifier.fillMaxWidth().testTag("ramadan_khatma_make")) {
        Icon(SakinaIcons.Book, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(str.ramadanKhatma(fmt.num(length)))
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(str.ramadanKhatma(fmt.num(length))) },
        text = { Text(str.ramadanKhatmaReplace) },
        confirmButton = { TextButton(onClick = { set(); ask = false }) { Text(str.ramadanKhatmaDo) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(str.ramadanKhatmaKeep) } },
    )
}
