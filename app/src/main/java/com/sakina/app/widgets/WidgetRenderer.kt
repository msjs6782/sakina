package com.sakina.app.widgets

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.sakina.app.R
import com.sakina.app.core.format.Fmt
import com.sakina.app.core.format.Lang
import com.sakina.app.core.prayer.PrayerKey
import com.sakina.app.core.prayer.PrayerSchedule
import com.sakina.app.core.widgets.BlockMeasure
import com.sakina.app.core.widgets.ContentItem
import com.sakina.app.core.widgets.ContentPack
import com.sakina.app.core.widgets.ContentPicker
import com.sakina.app.core.widgets.DawnDuskCard
import com.sakina.app.core.widgets.Dial
import com.sakina.app.core.widgets.Fit
import com.sakina.app.core.widgets.Kashida
import com.sakina.app.core.widgets.FitLine
import com.sakina.app.core.widgets.PrayerSnapshot
import com.sakina.app.core.widgets.RamadanContext
import com.sakina.app.core.widgets.TextMeasure
import com.sakina.app.core.widgets.WidgetKind
import com.sakina.app.core.widgets.WidgetMath
import com.sakina.app.data.AppSettings
import com.sakina.app.data.SavedLocation
import com.sakina.app.data.WidgetBackground
import com.sakina.app.data.WidgetConfig
import com.sakina.app.data.WidgetFont
import com.sakina.app.data.WidgetHighlight
import com.sakina.app.data.clock24
import com.sakina.app.data.language
import com.sakina.app.data.resolvePlace
import com.sakina.app.ui.Strings
import com.sakina.app.ui.home.skyPeriod
import com.sakina.app.ui.theme.SkyArt
import com.sakina.app.ui.theme.SkyPeriod
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Everything a widget needs to draw itself at one moment. */
class WidgetEnv(val context: Context, val settings: AppSettings, val now: Instant, val pack: ContentPack?, val quran: com.sakina.app.data.QuranState? = null,
    val tools: com.sakina.app.data.ToolsState? = null, val adhkar: com.sakina.app.core.adhkar.AdhkarLibrary? = null)

/**
 * A painting behind a widget: the picture for this size, the veil that keeps its text readable (0–1; white under
 * dark ink when [light]), the colour beyond the picture's edges, and a key for what is shown.
 */
class Art(val res: Int, val veil: Float, val light: Boolean, val top: Int, val key: String)

/** The parts of a widget whose sizes are set apart: the large text, the prayer table, the small lines. */
enum class Part { HERO, TABLE, SMALL }

/** A widget's views (possibly one per size), a key that changes when anything shown changes, and when to redraw. */
class WidgetRender(val views: RemoteViews, val key: String, val nextChange: Instant)

/** Measures with the same fonts the layouts use, so text is sized to fit before it reaches the launcher. */
private object Typo {
    private val faces = HashMap<Int, Typeface>()
    private val paints = HashMap<Typeface, Paint>()

    @Synchronized
    fun face(context: Context, res: Int): Typeface = faces.getOrPut(res) {
        runCatching { context.resources.getFont(res) }.getOrDefault(Typeface.DEFAULT)
    }

    /** Widths are padded a little: the launcher lays text out in its own process. */
    fun measure(face: Typeface) = TextMeasure { text, size ->
        synchronized(this) {
            val p = paints.getOrPut(face) { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face } }
            p.textSize = size
            p.measureText(text) * 1.05f + size * 0.1f
        }
    }

    /** The exact width (no padding), for stretching a word to a width. */
    fun rawWidth(face: Typeface, text: String, size: Float): Float = synchronized(this) {
        val p = paints.getOrPut(face) { Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face } }
        p.textSize = size
        p.measureText(text)
    }

    private val heights = HashMap<Typeface, Float>()

    /** Line height per pixel of text size, without font padding (as the layouts set it). */
    fun lineHeight(face: Typeface): Float = synchronized(this) {
        heights.getOrPut(face) {
            val p = Paint().apply { typeface = face; textSize = 100f }
            p.fontMetrics.let { (it.descent - it.ascent) / 100f }
        }
    }

    fun block(face: Typeface, spacing: Float) = BlockMeasure { text, width, size ->
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textSize = size }
        StaticLayout.Builder.obtain(text, 0, text.length, tp, width.toInt().coerceAtLeast(1))
            .setLineSpacing(0f, spacing).setIncludePad(true).build().height.toFloat()
    }
}

object WidgetRenderer {
    private const val TAG = "SakinaWidgets"

    /** Short, well-known adhkar for the stretched dhikr widget (one a day; the next button moves on). */
    val DHIKR_AR = listOf(
        "سبحان الله", "الحمد لله", "الله أكبر", "لا إله إلا الله", "سبحان الله وبحمده", "سبحان الله العظيم",
        "أستغفر الله", "لا حول ولا قوة إلا بالله", "حسبي الله ونعم الوكيل", "اللهم صل على محمد",
    )
    private val CELL_NAMES = intArrayOf(R.id.w_n0, R.id.w_n1, R.id.w_n2, R.id.w_n3, R.id.w_n4, R.id.w_n5)
    private val CELL_TIMES = intArrayOf(R.id.w_t0, R.id.w_t1, R.id.w_t2, R.id.w_t3, R.id.w_t4, R.id.w_t5)
    private val CELL_HL = intArrayOf(R.id.w_hl0, R.id.w_hl1, R.id.w_hl2, R.id.w_hl3, R.id.w_hl4, R.id.w_hl5)
    private val CELLS = intArrayOf(R.id.w_cell0, R.id.w_cell1, R.id.w_cell2, R.id.w_cell3, R.id.w_cell4, R.id.w_cell5)
    /** The box of each cell in a row of prayers (not in the tall table), whose background can be a frosted chip. */
    private val BOXES = intArrayOf(R.id.w_box0, R.id.w_box1, R.id.w_box2, R.id.w_box3, R.id.w_box4, R.id.w_box5)

    /** Default sizes (dp) when the launcher has not reported any yet. */
    fun defaultSize(kind: WidgetKind): SizeF = when (kind) {
        WidgetKind.MINI -> SizeF(72f, 72f)
        WidgetKind.STRIP -> SizeF(300f, 64f)
        WidgetKind.COUNTDOWN, WidgetKind.ANALOG -> SizeF(150f, 150f)
        WidgetKind.NEXT, WidgetKind.FAJR_MAGHRIB -> SizeF(230f, 140f)
        WidgetKind.DAYNAME -> SizeF(300f, 160f)
        WidgetKind.KHATMA, WidgetKind.MYDAY -> SizeF(230f, 140f)
        WidgetKind.DHIKR -> SizeF(300f, 120f)
        WidgetKind.CALENDAR -> SizeF(300f, 250f)
        else -> SizeF(300f, 150f)
    }

    /** A small, the default and a large size (dp), for checking that text fits as widgets are resized. */
    fun sampleSizes(kind: WidgetKind): List<SizeF> = when (kind) {
        WidgetKind.NEXT -> listOf(SizeF(110f, 60f), defaultSize(kind), SizeF(360f, 110f))
        WidgetKind.COUNTDOWN -> listOf(SizeF(110f, 110f), defaultSize(kind), SizeF(250f, 180f))
        WidgetKind.DAY -> listOf(SizeF(180f, 110f), defaultSize(kind), SizeF(160f, 300f))
        WidgetKind.GLASS -> listOf(SizeF(180f, 110f), defaultSize(kind), SizeF(360f, 200f))
        WidgetKind.MINI -> listOf(SizeF(50f, 50f), defaultSize(kind), SizeF(110f, 110f))
        WidgetKind.STRIP -> listOf(SizeF(180f, 40f), defaultSize(kind), SizeF(400f, 80f))
        WidgetKind.DIGITAL -> listOf(SizeF(180f, 90f), defaultSize(kind), SizeF(360f, 200f))
        WidgetKind.ANALOG -> listOf(SizeF(110f, 110f), defaultSize(kind), SizeF(250f, 250f))
        WidgetKind.CONTENT -> listOf(SizeF(180f, 110f), defaultSize(kind), SizeF(360f, 250f))
        WidgetKind.FAJR_MAGHRIB -> listOf(SizeF(110f, 90f), defaultSize(kind), SizeF(360f, 160f))
        WidgetKind.DAYNAME -> listOf(SizeF(180f, 110f), defaultSize(kind), SizeF(380f, 230f))
        WidgetKind.KHATMA, WidgetKind.MYDAY -> listOf(SizeF(140f, 110f), defaultSize(kind), SizeF(360f, 160f))
        WidgetKind.DHIKR -> listOf(SizeF(140f, 70f), defaultSize(kind), SizeF(380f, 200f))
        WidgetKind.CALENDAR -> listOf(SizeF(200f, 170f), defaultSize(kind), SizeF(380f, 330f))
    }

    fun render(env: WidgetEnv, kind: WidgetKind, cfg: WidgetConfig, id: Int, sizes: List<SizeF>, preview: Boolean = false): WidgetRender {
        val list = sizes.ifEmpty { listOf(defaultSize(kind)) }
        val built = list.map { Build1(env, kind, cfg, id, it.width, it.height, preview).build() }
        val views = when {
            built.size >= 2 && Build.VERSION.SDK_INT >= 31 -> RemoteViews(list.zip(built.map { it.first }).toMap())
            built.size == 2 -> RemoteViews(built[0].first, built[1].first) // landscape, portrait
            else -> built[0].first
        }
        val key = list.joinToString(";") { "${it.width}x${it.height}" } + "#" + built.joinToString("#") { it.second.key }
        val next = built.minOf { it.second.nextChange }
        return WidgetRender(views, key, next)
    }

    private class Meta(val key: String, val nextChange: Instant)

    /** One RemoteViews for one size. */
    private class Build1(
        val env: WidgetEnv,
        val kind: WidgetKind,
        val cfg: WidgetConfig,
        val id: Int,
        val wDp: Float,
        val hDp: Float,
        val preview: Boolean,
    ) {
        val ctx = env.context
        val s = env.settings
        val now = env.now
        val density = ctx.resources.displayMetrics.density
        val langDigits = cfg.language(s)
        val lang = langDigits.first
        val str = Strings(lang, langDigits.second)
        val fmt = Fmt(lang, cfg.clock24(s), langDigits.second)
        val place: SavedLocation? = cfg.resolvePlace(s)
        val zone: ZoneId = place?.zoneId ?: ZoneId.systemDefault()
        val schedule: PrayerSchedule? = place?.let { PrayerSchedule(it.point, zone, s.calcConfig) }
        val glass = kind == WidgetKind.GLASS
        /** The time of day at the widget's place, for the paintings that follow it. */
        val period: SkyPeriod by lazy {
            val sch = schedule ?: s.activeLocation?.takeIf { it.isUsable }?.let { l -> PrayerSchedule(l.point, l.zoneId!!, s.calcConfig) }
            sch?.let { skyPeriod(it.day(it.localDate(now)), now) } ?: SkyPeriod.NOON
        }
        /** The launcher crops from the centre: wide widgets get a band from the bottom, so the skyline stays. */
        val wideArt = wDp >= hDp * 2.2f
        /** The painting behind the widget, or null for a plain colour (behind the glass panel: the wallpaper). */
        val art: Art? = when (cfg.background) {
            WidgetBackground.COLOR -> null
            WidgetBackground.SKY -> Art(if (wideArt) SkyArt.wideDrawable(period) else SkyArt.drawable(period), SkyArt.scrim(period, false), false, SkyArt.topColor(period), "sky$period$wideArt")
            WidgetBackground.SCENE -> Art(if (wideArt) SceneArt.wideDrawable(period) else SceneArt.drawable(period), SceneArt.scrim(period), false, SceneArt.topColor(period), "scene$period$wideArt")
            // A veil under light text on the teal pattern and the emerald lattice, a whitening one under dark ink on
            // marble and ivory; the paper, night lattice and navy marble need little or none.
            WidgetBackground.GEOMETRIC -> Art(R.drawable.tex_geometric, 50 / 255f, false, 0xFF4C7975.toInt(), "geo")
            WidgetBackground.PAPER -> Art(R.drawable.tex_paper, 0f, true, 0xFFEAD7B2.toInt(), "paper")
            WidgetBackground.NIGHT -> Art(R.drawable.tex_night, 0f, false, 0xFF24313F.toInt(), "night")
            WidgetBackground.MARBLE -> Art(R.drawable.tex_marble, 0.12f, true, 0xFFE2E1E1.toInt(), "marble")
            WidgetBackground.MARBLE_NAVY -> Art(R.drawable.tex_marble_navy, 0.08f, false, 0xFF0E1F32.toInt(), "navy")
            WidgetBackground.EMERALD -> Art(R.drawable.tex_emerald, 0.55f, false, 0xFF1F4A2C.toInt(), "emerald")
            WidgetBackground.IVORY -> Art(R.drawable.tex_ivory, 0.2f, true, 0xFFE6CFB4.toInt(), "ivory")
        }
        val colors = when {
            glass && art != null -> WidgetPalette.glassOver(cfg, art.light)
            art != null && (cfg.background == WidgetBackground.SKY || cfg.background == WidgetBackground.SCENE) -> WidgetPalette.sky(cfg, art.top)
            art != null -> WidgetPalette.texture(cfg, cfg.background)
            else -> WidgetPalette.resolve(ctx, cfg, s, now, glass)
        }
        val key = StringBuilder()
        lateinit var rv: RemoteViews
        val corner = WidgetConfig.CORNERS.minByOrNull { kotlin.math.abs(it - cfg.corner) } ?: 16
        /** Gold for the raised look's edge and the progress line: deeper on light colours, brighter on dark ones. */
        val gold: Int = if (colors.dark) 0xFFE5C57E.toInt() else 0xFFA47D2C.toInt()

        // Fonts used by the layouts (the Kufi setting picks the *_k layouts, whose styles use Noto Kufi Arabic; bold
        // text the *_b and *_kb ones, a weight heavier throughout).
        val kufi = cfg.font == WidgetFont.KUFI
        val bold = cfg.bold
        val regular = Typo.face(ctx, when { kufi && bold -> R.font.kufi_medium; kufi -> R.font.kufi_regular; bold -> R.font.plex_medium; else -> R.font.plex_regular })
        val medium = Typo.face(ctx, when { kufi && bold -> R.font.kufi_bold; kufi -> R.font.kufi_medium; bold -> R.font.plex_semibold; else -> R.font.plex_medium })
        val semibold = Typo.face(ctx, when { kufi && bold -> R.font.kufi_black; kufi -> R.font.kufi_bold; bold -> R.font.plex_bold; else -> R.font.plex_semibold })
        /** Sunrise in the tables (the day-name widget leaves it out by default). */
        val sunrise = cfg.showSunrise ?: (kind != WidgetKind.DAYNAME)
        val cellIdx: List<Int> = (0 until 6).filter { it != 1 || sunrise }
        val cellNameIds get() = cellIdx.map { CELL_NAMES[it] }.toIntArray()
        val cellTimeIds get() = cellIdx.map { CELL_TIMES[it] }.toIntArray()

        /** px per sp at the user's text size and the system font scale. */
        val unit = density * ctx.resources.configuration.fontScale * cfg.textScale.coerceIn(WidgetConfig.SCALES) / 100f
        /** A roomy widget may grow its text up to this much beyond the chosen size. */
        val maxUnit = unit * 1.55f
        /** Below this scale the optional lines are left out (the clarity setting raises it). */
        val readable = density * WidgetConfig.CLARITY[cfg.clarity.coerceIn(0, WidgetConfig.CLARITY.size - 1)] * minOf(1f, cfg.textScale / 100f)
        /** A glass panel over a painting floats inside it, this far from the edge. */
        val glassInset = if (glass && art != null) (minOf(wDp, hDp) * 0.045f).coerceIn(4f, 8f) * density else 0f
        val pad = (minOf(wDp, hDp) * 0.085f).coerceIn(6f, 14f) * density + glassInset
        val boxW = wDp * density - 2 * pad
        val boxH = hDp * density - 2 * pad

        /** The size setting of each part, as a factor. */
        fun partFactor(p: Part): Float = (when (p) {
            Part.HERO -> cfg.heroScale
            Part.TABLE -> cfg.tableScale
            Part.SMALL -> cfg.smallScale
        }).coerceIn(WidgetConfig.PART_SCALES) / 100f

        fun text(id: Int, value: String) { rv.setTextViewText(id, value); key.append(id).append('=').append(value).append('|') }
        private val lastSize = HashMap<Int, Float>()
        fun size(id: Int, px: Float) {
            lastSize[id] = px
            rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, px)
            key.append(id).append('s').append(px.toInt()).append('|')
        }
        fun color(id: Int, c: Int) { rv.setTextColor(id, c) }
        fun visible(id: Int, on: Boolean, gone: Boolean = true) {
            rv.setViewVisibility(id, if (on) View.VISIBLE else if (gone) View.GONE else View.INVISIBLE)
            key.append(id).append(if (on) 'v' else 'h').append('|')
        }

        fun layoutFor(): Int {
            /** One of the four variants of a layout: as is, Kufi, bold, bold Kufi. */
            fun pick(plex: Int, kufiLayout: Int, plexBold: Int, kufiBold: Int) = when {
                kufi && bold -> kufiBold
                kufi -> kufiLayout
                bold -> plexBold
                else -> plex
            }
            return when (kind) {
                WidgetKind.NEXT -> if (wDp >= hDp * 1.5f) pick(R.layout.w_next_wide, R.layout.w_next_wide_k, R.layout.w_next_wide_b, R.layout.w_next_wide_kb)
                else pick(R.layout.w_next_tall, R.layout.w_next_tall_k, R.layout.w_next_tall_b, R.layout.w_next_tall_kb)
                WidgetKind.COUNTDOWN -> pick(R.layout.w_countdown, R.layout.w_countdown_k, R.layout.w_countdown_b, R.layout.w_countdown_kb)
                WidgetKind.DAY -> if (hDp > wDp * 1.1f) pick(R.layout.w_day_tall, R.layout.w_day_tall_k, R.layout.w_day_tall_b, R.layout.w_day_tall_kb)
                else pick(R.layout.w_day_wide, R.layout.w_day_wide_k, R.layout.w_day_wide_b, R.layout.w_day_wide_kb)
                WidgetKind.GLASS -> if (colors.dark) pick(R.layout.w_glass_dark, R.layout.w_glass_dark_k, R.layout.w_glass_dark_b, R.layout.w_glass_dark_kb)
                else pick(R.layout.w_glass_light, R.layout.w_glass_light_k, R.layout.w_glass_light_b, R.layout.w_glass_light_kb)
                WidgetKind.MINI -> pick(R.layout.w_mini, R.layout.w_mini_k, R.layout.w_mini_b, R.layout.w_mini_kb)
                WidgetKind.STRIP -> pick(R.layout.w_strip, R.layout.w_strip_k, R.layout.w_strip_b, R.layout.w_strip_kb)
                WidgetKind.DIGITAL -> pick(R.layout.w_digital, R.layout.w_digital_k, R.layout.w_digital_b, R.layout.w_digital_kb)
                WidgetKind.ANALOG -> if (colors.lightInk) pick(R.layout.w_analog_light, R.layout.w_analog_light_k, R.layout.w_analog_light_b, R.layout.w_analog_light_kb)
                else pick(R.layout.w_analog_dark, R.layout.w_analog_dark_k, R.layout.w_analog_dark_b, R.layout.w_analog_dark_kb)
                WidgetKind.CONTENT -> pick(R.layout.w_content, R.layout.w_content_k, R.layout.w_content_b, R.layout.w_content_kb)
                WidgetKind.FAJR_MAGHRIB -> pick(R.layout.w_fajr_maghrib, R.layout.w_fajr_maghrib_k, R.layout.w_fajr_maghrib_b, R.layout.w_fajr_maghrib_kb)
                WidgetKind.DAYNAME -> pick(R.layout.w_dayname, R.layout.w_dayname_k, R.layout.w_dayname_b, R.layout.w_dayname_kb)
                WidgetKind.KHATMA -> pick(R.layout.w_khatma, R.layout.w_khatma_k, R.layout.w_khatma_b, R.layout.w_khatma_kb)
                WidgetKind.MYDAY -> pick(R.layout.w_myday, R.layout.w_myday_k, R.layout.w_myday_b, R.layout.w_myday_kb)
                WidgetKind.DHIKR -> pick(R.layout.w_dhikr, R.layout.w_dhikr_k, R.layout.w_dhikr_b, R.layout.w_dhikr_kb)
                WidgetKind.CALENDAR -> pick(R.layout.w_calendar, R.layout.w_calendar_k, R.layout.w_calendar_b, R.layout.w_calendar_kb)
            }
        }

        /**
         * Colours an image (background, highlight). Android 12+ takes a tint with its own alpha, which every launcher
         * draws see-through; older versions get a colour filter and an image alpha.
         */
        fun tint(id: Int, color: Int, alpha: Int) {
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setColorStateList(id, "setImageTintList", ColorStateList.valueOf(((alpha.coerceIn(0, 255)) shl 24) or (color and 0xFFFFFF)))
            } else {
                rv.setInt(id, "setColorFilter", color)
                rv.setInt(id, "setImageAlpha", alpha)
            }
        }

        fun build(): Pair<RemoteViews, Meta> {
            val layout = layoutFor()
            rv = RemoteViews(ctx.packageName, layout)
            key.append(layout).append('|').append(colors).append('|')
            frame()
            var next: Instant = WidgetMath.nextChange(kind, now, zone, null)
            if (kind.needsPlace && (place == null || schedule == null)) {
                message(str.wNoPlace, "locations")
            } else {
                next = when (kind) {
                    WidgetKind.CONTENT -> content()
                    WidgetKind.FAJR_MAGHRIB -> dawnDusk()
                    WidgetKind.KHATMA -> khatma()
                    WidgetKind.MYDAY -> myDay()
                    WidgetKind.DHIKR -> dhikr()
                    WidgetKind.CALENDAR -> calendar()
                    else -> prayers()
                }
            }
            return rv to Meta(key.toString(), next)
        }

        /** Background, border, direction, padding and the tap target. */
        fun frame() {
            val floating = glass && art != null
            /** The glass panel in relief: its rim, light and sheen replace the raised look's gloss and gold edge. */
            val glassRelief = glass && cfg.glass3d
            rv.setImageViewResource(R.id.w_bg, when (corner) { 0 -> R.drawable.w_shape_0; 8 -> R.drawable.w_shape_8; 24 -> R.drawable.w_shape_24; else -> R.drawable.w_shape_16 })
            tint(R.id.w_bg, colors.bg, colors.bgAlpha)
            rv.setViewVisibility(R.id.w_bg, if (floating) View.GONE else View.VISIBLE)
            if (cfg.border > 0) {
                val thick = cfg.border >= 2
                rv.setImageViewResource(R.id.w_border, when (corner) {
                    0 -> if (thick) R.drawable.w_stroke_0_2 else R.drawable.w_stroke_0_1
                    8 -> if (thick) R.drawable.w_stroke_8_2 else R.drawable.w_stroke_8_1
                    24 -> if (thick) R.drawable.w_stroke_24_2 else R.drawable.w_stroke_24_1
                    else -> if (thick) R.drawable.w_stroke_16_2 else R.drawable.w_stroke_16_1
                })
                rv.setInt(R.id.w_border, "setColorFilter", colors.border)
                rv.setViewVisibility(R.id.w_border, View.VISIBLE)
            } else if (cfg.depth && !glassRelief) {
                // The raised look's gold hairline.
                rv.setImageViewResource(R.id.w_border, when (corner) { 0 -> R.drawable.w_stroke_0_1; 8 -> R.drawable.w_stroke_8_1; 24 -> R.drawable.w_stroke_24_1; else -> R.drawable.w_stroke_16_1 })
                rv.setInt(R.id.w_border, "setColorFilter", gold)
                rv.setViewVisibility(R.id.w_border, View.VISIBLE)
            } else {
                rv.setViewVisibility(R.id.w_border, View.GONE)
            }
            // Light from above and a soft shade below, over the colour or the painting.
            if (glassRelief && !floating) {
                val q = 0.85f
                val w = (wDp * density * q).toInt().coerceIn(8, 1600)
                val h = (hDp * density * q).toInt().coerceIn(8, 1600)
                rv.setImageViewBitmap(R.id.w_gloss, WidgetGlass.overlay(w, h, density * q, corner * density * q, colors.dark))
                rv.setViewVisibility(R.id.w_gloss, View.VISIBLE)
            } else if (cfg.depth && !floating) {
                rv.setImageViewResource(R.id.w_gloss, when (corner) { 0 -> R.drawable.w_gloss_0; 8 -> R.drawable.w_gloss_8; 24 -> R.drawable.w_gloss_24; else -> R.drawable.w_gloss_16 })
                rv.setViewVisibility(R.id.w_gloss, View.VISIBLE)
            } else {
                rv.setViewVisibility(R.id.w_gloss, View.GONE)
            }
            rv.setViewVisibility(R.id.w_ring, View.GONE)
            key.append("depth").append(cfg.depth).append(glassRelief).append('|')
            if (floating) {
                // The glass floats over the painting: drawn here as one picture, the painting frosted behind it.
                val q = 0.8f
                val w = (wDp * density * q).toInt().coerceIn(8, 1600)
                val h = (hDp * density * q).toInt().coerceIn(8, 1600)
                val pic = WidgetGlass.picture(ctx, art!!.res, w)
                if (pic != null) {
                    val (bmp, veil) = WidgetGlass.panel(pic, w, h, density * q, corner * density * q, glassInset * q, colors.dark,
                        cfg.opacity.coerceIn(0, 100) / 100f * 0.7f, cfg.contrastGuard, art.top)
                    rv.setImageViewBitmap(R.id.w_sky, bmp)
                    rv.setViewVisibility(R.id.w_sky, View.VISIBLE)
                    key.append("glassart").append(art.key).append((veil * 100).toInt()).append('|')
                } else {
                    rv.setViewVisibility(R.id.w_sky, View.GONE)
                }
                rv.setViewVisibility(R.id.w_scrim, View.GONE)
            } else if (art != null) {
                rv.setImageViewResource(R.id.w_sky, art.res)
                rv.setViewVisibility(R.id.w_sky, View.VISIBLE)
                val veil = (art.veil * 255).toInt()
                rv.setViewVisibility(R.id.w_scrim, if (veil > 0) View.VISIBLE else View.GONE)
                if (veil > 0) {
                    rv.setInt(R.id.w_scrim, "setImageAlpha", veil)
                    // A light veil under dark ink.
                    if (art.light) rv.setInt(R.id.w_scrim, "setColorFilter", 0xFFFFFFFF.toInt())
                }
                key.append("art").append(art.key).append('|')
            } else {
                rv.setViewVisibility(R.id.w_sky, View.GONE)
                rv.setViewVisibility(R.id.w_scrim, View.GONE)
            }
            // Android 12+ clips the whole widget (painting included) to the chosen corners.
            if (Build.VERSION.SDK_INT >= 31) rv.setViewOutlinePreferredRadius(R.id.w_root, corner.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            key.append("c").append(corner).append('b').append(cfg.border).append('|')
            rv.setInt(R.id.w_root, "setLayoutDirection", if (lang == Lang.AR) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
            val p = pad.toInt()
            rv.setViewPadding(R.id.w_content, p, p, p, p)
            if (!preview) {
                val target = when (kind) {
                    WidgetKind.FAJR_MAGHRIB -> "ramadan"
                    WidgetKind.CONTENT -> "discover"
                    WidgetKind.KHATMA -> "khatma"
                    WidgetKind.MYDAY -> "myday"
                    WidgetKind.DHIKR -> "adhkar_lib"
                    WidgetKind.CALENDAR -> com.sakina.app.MainActivity.OPEN_CALENDAR
                    else -> "times"
                }
                rv.setOnClickPendingIntent(R.id.w_root, WidgetIntents.open(ctx, target))
            }
        }

        fun message(msg: String, target: String?) {
            visible(R.id.w_content, false)
            visible(R.id.w_msg, true)
            text(R.id.w_msg, msg)
            color(R.id.w_msg, colors.text)
            val px = (13f * unit).coerceAtMost(boxW / 12f).coerceAtLeast(9f * density)
            size(R.id.w_msg, px)
            if (!preview && target != null) rv.setOnClickPendingIntent(R.id.w_root, WidgetIntents.open(ctx, target))
        }

        /** A line of text views that are sized together; [drop] > 0 marks lines that may be left out, highest first. */
        inner class Line(
            val ids: IntArray,
            val texts: List<String>,
            val rel: Float,
            val face: Typeface,
            val drop: Int = 0,
            val padPx: Float = 0f,
            val inline: Boolean = false,
            /** Extra views hidden with this line (such as the refresh button with the place). */
            val with: IntArray = IntArray(0),
            /** Views always hidden when this line is drawn (a setting turned them off). */
            val hide: IntArray = IntArray(0),
            /** Which size setting applies; by default the table's cells, large text (17 and up), or a small line. */
            part: Part? = null,
        ) {
            val part: Part = part ?: when {
                ids.any { it in CELL_NAMES || it in CELL_TIMES } -> Part.TABLE
                rel >= 17f -> Part.HERO
                else -> Part.SMALL
            }
            /** The size relative to the others, with the part's own setting. */
            val size: Float = rel * partFactor(this.part)
            fun fit() = FitLine(texts, size, padPx, inline, Typo.measure(face), Typo.lineHeight(face))
        }

        /**
         * Sizes the lines to fit [w]×[h]: all of them if they fit at a readable size, otherwise leaving out the
         * droppable lines from the highest level down. Hidden lines are set gone; the rest get their sizes.
         */
        fun solve(lines: List<Line>, w: Float = boxW, h: Float = boxH, gap: Float = 2f): Float {
            val levels = lines.map { it.drop }.filter { it > 0 }.distinct().sortedDescending()
            var chosen = lines
            var scale: Float? = null
            val measure = Typo.measure(regular)
            val lh = Typo.lineHeight(regular)
            val off = Int.MAX_VALUE - 1
            for (cut in listOf(off) + levels.filter { it != off }) {
                val keep = lines.filter { it.drop == 0 || it.drop < cut }
                // The refresh button (22 dp) can be taller than the small place text beside it.
                val extra = if (keep.any { R.id.w_refresh in it.with }) 8f * density else 0f
                val sc = Fit.scale(keep.map { it.fit() }, w, h - extra, maxUnit, density * 0.4f, measure, lh, gap)
                if (sc != null) { chosen = keep; scale = sc }
                if (sc != null && sc >= readable) break
            }
            if (scale == null) {
                chosen = lines.filter { it.drop == 0 }
                scale = density * 0.4f
                Log.w(TAG, "fit overflow kind=${kind.id} size=${wDp}x$hDp")
            }
            for (l in lines) {
                val on = l in chosen
                for (v in l.ids) visible(v, on)
                for (v in l.with) visible(v, on)
                for (v in l.hide) visible(v, false)
                if (on) for (v in l.ids) size(v, scale * l.size)
            }
            return scale
        }

        /** The place and refresh row; with the place turned off it is left out (an empty line takes no room). */
        fun placeLine(rel: Float = 11f, drop: Int = 3, glassFace: Typeface = regular, label: String? = null): Line {
            val name = label ?: (place?.name(lang) ?: "")
            text(R.id.w_place, name)
            color(R.id.w_place, colors.muted)
            if (!preview) rv.setOnClickPendingIntent(R.id.w_refresh, WidgetIntents.refresh(ctx, kind, id))
            rv.setInt(R.id.w_refresh, "setColorFilter", colors.muted)
            val shown = label != null || cfg.showPlace
            if (!shown) return Line(intArrayOf(R.id.w_place), listOf(name), rel, glassFace, Int.MAX_VALUE - 1, with = intArrayOf(R.id.w_refresh))
            val refresh = cfg.showRefresh
            return Line(intArrayOf(R.id.w_place), listOf(name), rel, glassFace, drop, padPx = if (refresh) 26f * density else 0f,
                with = if (refresh) intArrayOf(R.id.w_refresh) else IntArray(0), hide = if (refresh) IntArray(0) else intArrayOf(R.id.w_refresh))
        }

        /** The time left and the update time, as the settings ask (empty when both are off). */
        fun tail(remain: String, stamp: String): String =
            listOfNotNull(remain.takeIf { cfg.showRemaining && it.isNotEmpty() }, stamp.takeIf { cfg.showStamp && cfg.showRemaining }).joinToString(" · ")

        /** A line that a setting may have emptied: empty lines are left out. */
        fun opt(id: Int, value: String, rel: Float, face: Typeface, drop: Int = 0) =
            Line(intArrayOf(id), listOf(value), rel, face, if (value.isEmpty()) Int.MAX_VALUE - 1 else drop)

        fun remainingText(snap: PrayerSnapshot): String? {
            val m = snap.minutesLeft ?: return null
            return str.wIn(fmt.durationShort(Duration.ofMinutes(m)))
        }

        fun stampText(): String = str.wUpdated(fmt.time(now, zone))

        /** The prayer widgets: next, countdown, day, glass, mini, strip, digital, analog. */
        fun prayers(): Instant {
            val snap = WidgetMath.snapshot(schedule!!, now)
            val next = snap.next
            if (next == null) {
                message(str.wNoTimes, null)
                return WidgetMath.nextMidnight(now, zone)
            }
            val name = str.prayer(next.key)
            val time = fmt.time(next.instant, zone)
            val remain = remainingText(snap) ?: ""
            ring(snap.progress)
            val stamp = stampText()
            when (kind) {
                WidgetKind.NEXT -> nextPrayer(name, time, remain, stamp)
                WidgetKind.COUNTDOWN -> countdown(snap, name, time, stamp)
                WidgetKind.DAY -> day(snap, name, remain, stamp)
                WidgetKind.GLASS -> glassPanel(snap, name, time, remain, stamp)
                WidgetKind.MINI -> mini(name, next.instant)
                WidgetKind.STRIP -> strip(snap)
                WidgetKind.DIGITAL -> digital(name, time, remain, stamp)
                WidgetKind.ANALOG -> analog(snap, name, time)
                WidgetKind.DAYNAME -> dayName(snap, name, stamp)
                else -> {}
            }
            return WidgetMath.nextChange(kind, now, zone, next.instant)
        }

        fun nextPrayer(name: String, time: String, remain: String, stamp: String) {
            val place = placeLine()
            text(R.id.w_name, name); color(R.id.w_name, colors.accent)
            text(R.id.w_time, time); color(R.id.w_time, colors.text)
            if (wDp >= hDp * 1.5f) {
                val r = tail(remain, stamp)
                text(R.id.w_remain, r); color(R.id.w_remain, colors.muted)
                solve(listOf(
                    place,
                    Line(intArrayOf(R.id.w_name, R.id.w_time), listOf(name, time), 25f, semibold, padPx = 10f * density, inline = true),
                    opt(R.id.w_remain, r, 13f, regular, drop = 2),
                ))
            } else {
                val rm = if (cfg.showRemaining) remain else ""
                val st = if (cfg.showRemaining && cfg.showStamp) stamp else ""
                text(R.id.w_remain, rm); color(R.id.w_remain, colors.text)
                text(R.id.w_stamp, st); color(R.id.w_stamp, colors.muted)
                solve(listOf(
                    place,
                    Line(intArrayOf(R.id.w_name), listOf(name), 21f, semibold),
                    Line(intArrayOf(R.id.w_time), listOf(time), 26f, semibold),
                    opt(R.id.w_remain, rm, 13f, regular, drop = 2),
                    opt(R.id.w_stamp, st, 11f, regular, drop = 2),
                ))
            }
        }

        fun countdown(snap: PrayerSnapshot, name: String, time: String, stamp: String) {
            val place = placeLine()
            val big = fmt.durationShort(Duration.ofMinutes(snap.minutesLeft ?: 0))
            text(R.id.w_big, big); color(R.id.w_big, colors.accent)
            val stamp = if (cfg.showStamp) stamp else ""
            text(R.id.w_stamp, stamp); color(R.id.w_stamp, colors.muted)
            val label = str.wUntil(name)
            // Roomy: "until Asr" above, the time below. Tight: both in one line above.
            text(R.id.w_label, label); color(R.id.w_label, colors.text)
            text(R.id.w_time, time); color(R.id.w_time, colors.text)
            val roomy = listOf(
                place,
                Line(intArrayOf(R.id.w_label), listOf(label), 13f, medium),
                Line(intArrayOf(R.id.w_big), listOf(big), 39f, semibold),
                Line(intArrayOf(R.id.w_time), listOf(time), 15f, medium),
                opt(R.id.w_stamp, stamp, 11f, regular),
            )
            val probe = Fit.scale(roomy.filter { it.drop == 0 }.map { it.fit() }, boxW, boxH, maxUnit, density * 0.4f, Typo.measure(regular), Typo.lineHeight(regular), 2f)
            if (probe != null && probe >= readable) {
                solve(roomy)
            } else {
                val merged = "$label · $time"
                text(R.id.w_label, merged)
                visible(R.id.w_time, false)
                solve(listOf(
                    place,
                    Line(intArrayOf(R.id.w_label), listOf(merged), 13f, medium),
                    Line(intArrayOf(R.id.w_big), listOf(big), 39f, semibold),
                    opt(R.id.w_stamp, stamp, 11f, regular),
                ))
            }
        }

        /**
         * Frosted chips under the prayers in a row: on the glass in relief, and over paintings with the raised look
         * (the next prayer's chip has a gold rim). Not in the tall table.
         */
        val chips: Boolean get() = !(kind == WidgetKind.DAY && hDp > wDp * 1.1f) && kind.hasTable &&
            ((glass && cfg.glass3d) || (!glass && art != null && cfg.depth))
        /** The height the chips add above and below the names and times. */
        val chipPad: Float get() = if (chips) 6f * density else 0f

        /** Fills the table cells; returns the names and times of the cells shown (sunrise may be left out). */
        fun cellTexts(snap: PrayerSnapshot): Pair<List<String>, List<String>> {
            val names = snap.times.map { str.prayer(it.key) }
            val times = snap.times.map { t -> t.at?.let { fmt.time(it, zone, suffix = false) } ?: "—" }
            val fill = cfg.highlight == WidgetHighlight.FILL
            val boxes = kind != WidgetKind.DAY || hDp <= wDp * 1.1f
            val cp = (chipPad / 2).toInt()
            for (i in 0 until 6) {
                val wt = snap.times[i]
                text(CELL_NAMES[i], names[i]); text(CELL_TIMES[i], times[i])
                cellColors(snap, i, colors.muted, colors.text)
                tint(CELL_HL[i], colors.soft, colors.softAlpha)
                visible(CELL_HL[i], wt.isNext && fill && !chips, gone = false)
                visible(CELLS[i], i in cellIdx)
                if (boxes) {
                    // Frosted on the glass, smoked over a painting with light text, milky under dark ink.
                    val smoke = !glass && colors.dark
                    rv.setInt(BOXES[i], "setBackgroundResource", when {
                        !chips -> 0
                        wt.isNext && fill -> if (smoke) R.drawable.w_chip_smoke_next else if (colors.dark) R.drawable.w_chip_dark_next else R.drawable.w_chip_light_next
                        else -> if (smoke) R.drawable.w_chip_smoke else if (colors.dark) R.drawable.w_chip_dark else R.drawable.w_chip_light
                    })
                    rv.setViewPadding(BOXES[i], 0, cp, 0, cp)
                }
            }
            key.append("chips").append(chips).append('|')
            return cellIdx.map { names[it] } to cellIdx.map { times[it] }
        }

        /** The next prayer in the accent; prayers whose time has passed faded, so the day reads at a glance. */
        fun cellColors(snap: PrayerSnapshot, i: Int, name: Int, time: Int) {
            val wt = snap.times[i]
            val passed = !wt.isNext && wt.at != null && !wt.at.isAfter(now)
            // Fainter on a plain colour; less so over paintings and glass, where the background already competes.
            val f = if (art != null || glass) 0.62f else 0.48f
            fun fade(c: Int) = ((((c ushr 24) * f).toInt()) shl 24) or (c and 0xFFFFFF)
            color(CELL_NAMES[i], if (wt.isNext) colors.accent else if (passed) fade(name) else name)
            color(CELL_TIMES[i], if (wt.isNext) colors.accent else if (passed) fade(time) else time)
            key.append(if (passed) 'p' else 'u')
        }

        /**
         * The progress line: gold along the widget's edge from the top's middle, clockwise, as far as the time has
         * gone from the last prayer to the next, with a small bead at its head. Drawn as a mask the launcher tints.
         */
        fun ring(progress: Float?) {
            if (!cfg.progress || !kind.hasProgress || progress == null) { visible(R.id.w_ring, false); return }
            val q = 0.75f
            val w = (wDp * density * q).toInt().coerceIn(8, 1600)
            val h = (hDp * density * q).toInt().coerceIn(8, 1600)
            val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ALPHA_8)
            val c = android.graphics.Canvas(bmp)
            val stroke = 2.6f * density * q
            val inset = 0.9f * density * q + stroke / 2
            val path = WidgetRing.path(w.toFloat(), h.toFloat(), inset, (corner * density * q - inset).coerceAtLeast(0f))
            val pm = android.graphics.PathMeasure(path, false)
            val len = pm.length
            val at = len * progress.coerceIn(0f, 1f)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE; strokeWidth = stroke; strokeCap = android.graphics.Paint.Cap.ROUND; color = android.graphics.Color.BLACK
            }
            if (at > 0.5f) {
                val seg = android.graphics.Path()
                pm.getSegment(0f, at, seg, true)
                c.drawPath(seg, paint)
            }
            val pos = FloatArray(2)
            pm.getPosTan(at, pos, null)
            paint.style = android.graphics.Paint.Style.FILL
            c.drawCircle(pos[0], pos[1], stroke * 1.3f, paint)
            rv.setImageViewBitmap(R.id.w_ring, bmp)
            rv.setInt(R.id.w_ring, "setColorFilter", gold)
            visible(R.id.w_ring, true)
            key.append("ring").append((progress * 400).toInt()).append('|')
        }

        /** The Hijri month as one picture (see [WidgetCalendar]); it changes at midnight. */
        fun calendar(): Instant {
            val today = now.atZone(zone).toLocalDate()
            val month = com.sakina.app.core.calendar.MonthRef.of(com.sakina.app.core.calendar.CalendarKind.HIJRI, today, s.hijriOffset)
            val weekStart = if (lang == Lang.AR) java.time.DayOfWeek.SATURDAY else java.time.DayOfWeek.MONDAY
            val grid = month?.let { com.sakina.app.core.calendar.MonthGrid.build(it, s.hijriOffset, weekStart) }
            if (month == null || grid == null) {
                message(str.wNoTimes, null)
                return WidgetMath.nextMidnight(now, zone)
            }
            val coming = com.sakina.app.core.calendar.Occasions.next(today, s.hijriOffset)
            val spec = WidgetCalendar.Spec(
                width = boxW.toInt().coerceIn(40, 1600), height = boxH.toInt().coerceIn(40, 1600), density = density,
                textScale = (cfg.textScale.coerceIn(WidgetConfig.SCALES) / 100f) * ctx.resources.configuration.fontScale.coerceIn(0.85f, 1.3f),
                str = str, fmt = fmt, month = month, grid = grid, weekdays = com.sakina.app.core.calendar.MonthGrid.weekdays(weekStart),
                today = today, hijriOffset = s.hijriOffset, gregorian = cfg.showDate,
                coming = coming, colors = colors, gold = gold,
                regular = regular, medium = medium, bold = semibold, title = Typo.face(ctx, if (kufi) R.font.kufi_bold else R.font.amiri_bold),
            )
            val drawn = WidgetCalendar.draw(spec)
            rv.setImageViewBitmap(R.id.w_cal, drawn.bitmap)
            rv.setContentDescription(R.id.w_cal, drawn.description)
            text(R.id.w_msg, "")
            visible(R.id.w_msg, false)
            key.append("cal").append(today).append(s.hijriOffset).append(spec.width).append('x').append(spec.height).append(cfg.showDate).append('|')
            return WidgetMath.nextMidnight(now, zone)
        }

        fun dateText(snap: PrayerSnapshot): String {
            val h = com.sakina.app.core.calendar.UmmAlQura.displayed(snap.date, s.hijriOffset)
            return h?.let { fmt.hijri(it, withYear = false) } ?: fmt.gregorian(snap.date, withYear = false)
        }

        fun day(snap: PrayerSnapshot, name: String, remain: String, stamp: String) {
            val label = listOfNotNull(place?.name(lang)?.takeIf { cfg.showPlace }, dateText(snap).takeIf { cfg.showDate }).joinToString(" · ")
            val placeLine = if (label.isEmpty()) placeLine() else placeLine(label = label)
            val (names, times) = cellTexts(snap)
            val r = tail(if (remain.isEmpty()) "" else "$name $remain", stamp)
            text(R.id.w_remain, r); color(R.id.w_remain, colors.muted)
            val tall = hDp > wDp * 1.1f
            if (tall) {
                val rows = cellIdx.indices.map { j -> Line(intArrayOf(CELL_NAMES[cellIdx[j]], CELL_TIMES[cellIdx[j]]), listOf(names[j], times[j]), 13f, medium, padPx = 30f * density, inline = true) }
                solve(listOf(placeLine) + rows + opt(R.id.w_remain, r, 11f, regular, drop = 2), gap = 3f)
            } else {
                solve(listOf(
                    placeLine,
                    Line(cellNameIds, names, 11f, regular, padPx = 4f * density),
                    Line(cellTimeIds, times, 14f, semibold, padPx = 4f * density),
                    opt(R.id.w_remain, r, 11f, regular, drop = 2),
                ), h = boxH - chipPad, gap = 3f)
            }
        }

        fun glassPanel(snap: PrayerSnapshot, name: String, time: String, remain: String, stamp: String) {
            val placeL = placeLine(glassFace = regular)
            text(R.id.w_name, name); color(R.id.w_name, colors.text)
            text(R.id.w_time, time); color(R.id.w_time, colors.text)
            val r = tail(remain, stamp)
            text(R.id.w_remain, r); color(R.id.w_remain, colors.muted)
            color(R.id.w_place, colors.muted)
            val (names, times) = cellTexts(snap)
            for (i in 0 until 6) cellColors(snap, i, colors.muted, colors.text)
            solve(listOf(
                placeL,
                Line(intArrayOf(R.id.w_name, R.id.w_time), listOf(name, time), 23f, regular, padPx = 10f * density, inline = true),
                opt(R.id.w_remain, r, 12f, regular, drop = 2),
                Line(cellNameIds, names, 10f, regular, drop = 1, padPx = 4f * density, with = intArrayOf(R.id.w_cells)),
                Line(cellTimeIds, times, 12f, regular, drop = 1, padPx = 4f * density),
            ), h = boxH - chipPad, gap = 3f)
        }

        fun mini(name: String, at: Instant) {
            text(R.id.w_name, name); color(R.id.w_name, colors.accent)
            val full = fmt.time(at, zone)
            val short = fmt.time(at, zone, suffix = false)
            val tryFull = Fit.scale(listOf(Line(intArrayOf(R.id.w_name), listOf(name), 12f, medium).fit(), Line(intArrayOf(R.id.w_time), listOf(full), 22f, semibold).fit()),
                boxW, boxH, maxUnit, density * 0.4f, Typo.measure(regular), Typo.lineHeight(regular), 1f)
            val t = if (tryFull != null && tryFull >= readable) full else short
            text(R.id.w_time, t); color(R.id.w_time, colors.text)
            solve(listOf(Line(intArrayOf(R.id.w_name), listOf(name), 12f, medium), Line(intArrayOf(R.id.w_time), listOf(t), 22f, semibold)), gap = 1f)
        }

        fun strip(snap: PrayerSnapshot) {
            val (names, times) = cellTexts(snap)
            solve(listOf(
                Line(cellNameIds, names, 10.5f, regular, padPx = 4f * density),
                Line(cellTimeIds, times, 13f, semibold, padPx = 4f * density),
            ), h = boxH - chipPad, gap = 1f)
        }

        fun digital(name: String, time: String, remain: String, stamp: String) {
            val placeL = placeLine()
            val is24 = cfg.clock24(s)
            val pattern = if (is24) "HH:mm" else "h:mm"
            rv.setCharSequence(R.id.w_clock, "setFormat12Hour", pattern)
            rv.setCharSequence(R.id.w_clock, "setFormat24Hour", pattern)
            rv.setString(R.id.w_clock, "setTimeZone", zone.id)
            rv.setCharSequence(R.id.w_ampm, "setFormat12Hour", "a")
            rv.setCharSequence(R.id.w_ampm, "setFormat24Hour", "a")
            rv.setString(R.id.w_ampm, "setTimeZone", zone.id)
            color(R.id.w_clock, colors.text); color(R.id.w_ampm, colors.muted)
            val today = now.atZone(zone).toLocalDate()
            val h = com.sakina.app.core.calendar.UmmAlQura.displayed(today, s.hijriOffset)
            val date = if (!cfg.showDate) "" else listOfNotNull(fmt.gregorian(today, withYear = false, withWeekday = true), h?.let { fmt.hijri(it) }).joinToString(" · ")
            text(R.id.w_date, date); color(R.id.w_date, colors.muted)
            val r = if (cfg.showRemaining && remain.isNotEmpty()) "$name $time · $remain" else "$name $time"
            text(R.id.w_remain, r); color(R.id.w_remain, colors.accent)
            val stamp = if (cfg.showRemaining && cfg.showStamp) stamp else ""
            text(R.id.w_stamp, stamp); color(R.id.w_stamp, colors.muted)
            // The clock's own digits (device language): measure the widest of both digit sets.
            val sample = if (is24) "23:58" else "12:58"
            val clockSample = if (measureWidth(semibold, "٢٣:٥٨") > measureWidth(semibold, sample)) "٢٣:٥٨" else sample
            val ampmSample = if (is24) "" else "PM"
            key.append(zone.id).append(pattern).append('|')
            val clockIds = if (is24) intArrayOf(R.id.w_clock) else intArrayOf(R.id.w_clock, R.id.w_ampm)
            solve(listOf(
                placeL,
                Line(clockIds, listOfNotNull(clockSample, ampmSample.takeIf { it.isNotEmpty() }), 45f, semibold, padPx = 6f * density, inline = true),
                opt(R.id.w_date, date, 11f, regular, drop = 1),
                Line(intArrayOf(R.id.w_remain), listOf(r), 13f, medium, drop = 2),
                opt(R.id.w_stamp, stamp, 10f, regular, drop = 2),
            ))
            // AM/PM in a smaller size than the hours.
            if (is24) visible(R.id.w_ampm, false) else {
                val clockPx = lastSize[R.id.w_clock]
                if (clockPx != null) size(R.id.w_ampm, clockPx * 0.36f)
            }
        }

        fun measureWidth(face: Typeface, text: String) = Typo.measure(face).width(text, 100f)

        /**
         * Large display text drawn here (see [WidgetWord]): in relief or flat, the heavy Kufi and the kashida width
         * then look the same on every launcher (some draw widget text in the system font).
         */
        fun bigText(id: Int, value: String, px: Float, face: Typeface) {
            val bmp = WidgetWord.draw(value, px, face, cfg.wordLook, colors.text, colors.dark, density)
            rv.setImageViewBitmap(id, bmp)
            rv.setContentDescription(id, value)
            key.append(id).append('=').append(value).append('@').append(px.toInt()).append(cfg.wordLook).append('|')
        }

        /**
         * The day's name in heavy Kufi, as large as the height allows and stretched with kashida to the widget's width
         * (English names are sized to the width instead); the dates above, the prayers and the time left below.
         */
        fun dayName(snap: PrayerSnapshot, name: String, stamp: String) {
            val dayFace = Typo.face(ctx, R.font.kufi_black)
            val today = snap.date
            val h = com.sakina.app.core.calendar.UmmAlQura.displayed(today, s.hijriOffset)
            // Numeric dates, each kept left to right: 1448-05-09 | 2026-10-20.
            fun iso(y: Int, m: Int, d: Int) = "\u2066" + str.digits(String.format(java.util.Locale.ROOT, "%04d-%02d-%02d", y, m, d)) + "\u2069"
            val dates = if (!cfg.showDate) "" else listOfNotNull(h?.let { iso(it.year, it.month, it.day) }, iso(today.year, today.monthValue, today.dayOfMonth)).joinToString(" | ")
            val label = listOfNotNull(place?.name(lang)?.takeIf { cfg.showPlace }, dates.takeIf { it.isNotEmpty() }).joinToString(" · ")
            val top = if (label.isEmpty()) placeLine(rel = 10.5f) else placeLine(rel = 10.5f, label = label)
            // The date sits in the middle: a spacer balances the refresh button on the other side.
            visible(R.id.w_lead, label.isNotEmpty() && cfg.showRefresh, gone = true)
            val (names, times) = cellTexts(snap)
            val left = snap.minutesLeft?.let { str.wLeftUntil(name, fmt.durationShort(Duration.ofMinutes(it))) } ?: ""
            val r = tail(left, stamp)
            // Gold reads on a plain colour; over a painting the text colour keeps the line clear.
            text(R.id.w_remain, r); color(R.id.w_remain, if (art != null) colors.text else colors.accent)
            val word = fmt.weekday(today.dayOfWeek).let { if (lang == Lang.AR) it else it.uppercase() }
            // The day takes up to 44% of the height (with the large text's setting), less on a short widget so the
            // prayers still fit; its relief takes a little of that.
            val lh = Typo.lineHeight(dayFace)
            val share = ((if (hDp < 120f) 0.5f else 0.44f) * partFactor(Part.HERO)).coerceIn(0.22f, 0.62f)
            val base = if (Kashida.point(word) != null) Kashida.stretch(word, 2) else word
            val perPx = Typo.rawWidth(dayFace, base, 100f) / 100f
            var px = minOf(boxH * share / lh, boxW * (if (lang == Lang.AR) 0.82f else 0.94f) / perPx, 64f * maxUnit * partFactor(Part.HERO))
            val (_, down) = WidgetWord.extra(px, cfg.wordLook, density)
            if (px * lh + down > boxH * share) px *= boxH * share / (px * lh + down)
            val (across, below) = WidgetWord.extra(px, cfg.wordLook, density)
            val target = boxW * 0.97f - across
            val stretched = Kashida.fill(word, target) { Typo.rawWidth(dayFace, it, px) }
            bigText(R.id.w_dayname, stretched, px, dayFace)
            solve(listOf(
                top,
                Line(cellNameIds, names, 10.5f, regular, drop = 1, padPx = 4f * density, with = intArrayOf(R.id.w_cells)),
                Line(cellTimeIds, times, 13f, semibold, drop = 1, padPx = 4f * density),
                opt(R.id.w_remain, r, 10.5f, regular, drop = 2),
            ), h = boxH - px * lh - below - 4f * density - chipPad, gap = 3f)
        }

        fun analog(snap: PrayerSnapshot, name: String, time: String) {
            val device = ZoneId.systemDefault()
            val clockZone = Dial.clockZone(Build.VERSION.SDK_INT, zone, device)
            if (Build.VERSION.SDK_INT >= 31) rv.setString(R.id.w_clock, "setTimeZone", zone.id)
            val deviceLabel = Dial.showsDeviceClock(Build.VERSION.SDK_INT, zone, device, now)
            val nt = "$name ${fmt.time(snap.next!!.instant, clockZone)}"
            text(R.id.w_name, nt); color(R.id.w_name, colors.accent)
            val sub = if (deviceLabel) str.wDeviceClock else if (cfg.showPlace) (place?.name(lang) ?: "") else ""
            text(R.id.w_place, sub); color(R.id.w_place, colors.muted)
            // Text gets at most 40% of the height; the face takes the rest.
            solve(listOf(
                Line(intArrayOf(R.id.w_name), listOf(nt), 12f, medium, drop = 2),
                opt(R.id.w_place, sub, 10f, regular, drop = if (deviceLabel) 1 else 3),
            ), h = boxH * 0.4f, gap = 1f)
            val marks = snap.times.mapNotNull { t -> t.at?.let { DialMark(Dial.angle(it, clockZone), t.isNext, t.key == PrayerKey.SUNRISE) } }
            val px = minOf(boxW, boxH * 0.8f).toInt()
            rv.setImageViewBitmap(R.id.w_dial, WidgetDial.draw(px, colors, marks))
            key.append("dial").append(marks).append(clockZone.id).append(px).append('|')
        }

        /** The content card: today's item (or a later one) that fits whole at a readable size. */
        fun content(): Instant {
            val pack = env.pack ?: ContentPack()
            val today = now.atZone(zone).toLocalDate()
            val headerH = 22f * density
            val sourcePx = (11f * unit * partFactor(Part.SMALL)).coerceAtMost(14f * density * partFactor(Part.SMALL))
            val sourceH = sourcePx * Typo.lineHeight(regular) + 4f * density
            val textH = boxH - headerH - sourceH
            val ayahFace = Typo.face(ctx, R.font.amiri_quran)
            val dhikrFace = Typo.face(ctx, R.font.amiri_regular)
            val maxPx = 24f * unit * partFactor(Part.HERO)
            val minPx = 12.5f * density
            fun sizeFor(item: ContentItem): Float? =
                Fit.block(item.text, boxW, textH, maxPx, minPx, Typo.block(if (item.isAyah) ayahFace else dhikrFace, 1.1f))
            val item = ContentPicker.pick(pack, cfg.contentMode, today, cfg.contentShift) { sizeFor(it) != null }
            if (!preview) rv.setOnClickPendingIntent(R.id.w_next_btn, WidgetIntents.next(ctx, kind, id))
            rv.setInt(R.id.w_next_btn, "setColorFilter", colors.muted)
            if (item == null) {
                message(str.wContentTooSmall, null)
                return WidgetMath.nextMidnight(now, zone)
            }
            val label = if (item.isAyah) str.wLabelAyah else str.wLabelDhikr
            text(R.id.w_label, label); color(R.id.w_label, colors.accent); size(R.id.w_label, sourcePx)
            val textId = if (item.isAyah) R.id.w_text_ayah else R.id.w_text_dhikr
            visible(R.id.w_text_ayah, item.isAyah); visible(R.id.w_text_dhikr, !item.isAyah)
            text(textId, item.text); color(textId, colors.text); size(textId, sizeFor(item)!!)
            val source = if (item.isAyah) str.digits(if (lang == Lang.AR) item.sourceAr else item.sourceEn)
            else listOfNotNull(
                str.digits(if (lang == Lang.AR) item.sourceAr else item.sourceEn),
                (if (lang == Lang.AR) item.gradeAr else item.gradeEn).takeIf { it.isNotBlank() },
                item.count.takeIf { it > 1 }?.let { str.wTimesCount(fmt.num(it)) },
            ).joinToString(" · ")
            text(R.id.w_source, source); color(R.id.w_source, colors.muted); size(R.id.w_source, sourcePx)
            if (!preview) rv.setOnClickPendingIntent(R.id.w_root, WidgetIntents.open(ctx, if (item.isAyah) "ayah:${item.ref}" else "dhikr:${item.ref}"))
            return WidgetMath.nextMidnight(now, zone)
        }

        /** The khatma: today's pages large, the progress bar, and how the reader stands against the plan. */
        fun khatma(): Instant {
            val plan = env.quran?.khatma
            val today = now.atZone(zone).toLocalDate()
            if (plan == null) {
                message(str.wKhatmaNone, "khatma")
                return WidgetMath.nextMidnight(now, zone)
            }
            val st = com.sakina.app.core.quran.Khatma.status(plan, today)
            val label = str.khatmaTitle + " · " + str.digits("${st.percent}%")
            text(R.id.w_label, label); color(R.id.w_label, colors.accent)
            val caption = if (st.completed) "" else str.wKhatmaToday
            text(R.id.w_name, caption); color(R.id.w_name, colors.muted)
            val big = when {
                st.completed -> str.khatmaDone
                st.today != null && !st.today.isEmpty() -> str.wPages(fmt.num(st.today.first), fmt.num(st.today.last))
                else -> str.khatmaTodayEmpty
            }
            text(R.id.w_big, big); color(R.id.w_big, colors.text)
            val line = when {
                st.completed -> ""
                st.overdue -> str.khatmaOverdue(fmt.num(st.behind), st.behind)
                st.behind > 0 -> str.khatmaBehind(fmt.num(st.behind), st.behind)
                st.ahead > 0 -> str.khatmaAhead(fmt.num(st.ahead), st.ahead)
                else -> str.khatmaOnTrack
            }
            text(R.id.w_remain, line); color(R.id.w_remain, colors.muted)
            rv.setProgressBar(R.id.w_progress, 100, st.percent.coerceIn(0, 100), false)
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setColorStateList(R.id.w_progress, "setProgressTintList", ColorStateList.valueOf(colors.accent))
                rv.setColorStateList(R.id.w_progress, "setProgressBackgroundTintList", ColorStateList.valueOf((0x40 shl 24) or (colors.muted and 0xFFFFFF)))
            }
            key.append("khatma").append(st.percent).append('|')
            solve(listOf(
                Line(intArrayOf(R.id.w_label), listOf(label), 12f, medium),
                opt(R.id.w_name, caption, 10.5f, regular, drop = 2),
                Line(intArrayOf(R.id.w_big), listOf(big), 20f, semibold),
                opt(R.id.w_remain, line, 11f, regular, drop = 1),
            ), h = boxH - 10f * density, gap = 3f)
            return WidgetMath.nextMidnight(now, zone)
        }

        /** The day's page: what comes next in large text, the progress bar, and how many lines are done. */
        fun myDay(): Instant {
            val (date, part) = com.sakina.app.data.MyDayData.moment(s, now)
            val v = com.sakina.app.data.MyDayData.view(env.tools ?: com.sakina.app.data.ToolsState(), env.quran, env.adhkar, date, part)
            // The next prayer time moves the page on, and midnight starts a new one.
            val change = WidgetMath.nextChange(kind, now, zone, s.activeLocation?.takeIf { it.isUsable }?.let { l -> PrayerSchedule(l.point, l.zoneId!!, s.calcConfig).next(now)?.instant })
            if (v.lines.isEmpty()) {
                message(str.myDayEmpty, "myday")
                return change
            }
            val label = str.myDayTitle + " · " + str.digits(if (str.isAr) "${v.percent}٪" else "${v.percent}%")
            text(R.id.w_label, label); color(R.id.w_label, if (v.complete) gold else colors.accent)
            val caption = if (v.next == null) "" else str.myDayNext
            text(R.id.w_name, caption); color(R.id.w_name, colors.muted)
            val big = v.next?.let { str.nextDeed(it) } ?: if (v.complete) str.myDayDoneShort else str.myDayNothingNow
            text(R.id.w_big, big); color(R.id.w_big, colors.text)
            val line = str.myDayCount(fmt.num(v.done), fmt.num(v.lines.size))
            text(R.id.w_remain, line); color(R.id.w_remain, colors.muted)
            rv.setProgressBar(R.id.w_progress, 100, v.percent, false)
            if (Build.VERSION.SDK_INT >= 31) {
                rv.setColorStateList(R.id.w_progress, "setProgressTintList", ColorStateList.valueOf(if (v.complete) gold else colors.accent))
                rv.setColorStateList(R.id.w_progress, "setProgressBackgroundTintList", ColorStateList.valueOf((0x40 shl 24) or (colors.muted and 0xFFFFFF)))
            }
            key.append("myday").append(v.percent).append('|')
            solve(listOf(
                Line(intArrayOf(R.id.w_label), listOf(label), 12f, medium),
                opt(R.id.w_name, caption, 10.5f, regular, drop = 2),
                Line(intArrayOf(R.id.w_big), listOf(big), 20f, semibold),
                opt(R.id.w_remain, line, 11f, regular, drop = 1),
            ), h = boxH - 10f * density, gap = 3f)
            return change
        }

        /** A short dhikr of the day (or a later one with the next button), stretched to the widget's width. */
        fun dhikr(): Instant {
            // The adhkar stay in Arabic in both languages.
            val list = DHIKR_AR
            val today = now.atZone(zone).toLocalDate()
            val i = Math.floorMod(today.dayOfYear + cfg.contentShift, list.size)
            val phrase = list[i]
            if (!preview) rv.setOnClickPendingIntent(R.id.w_next_btn, WidgetIntents.next(ctx, kind, id))
            rv.setInt(R.id.w_next_btn, "setColorFilter", colors.muted)
            text(R.id.w_label, str.wLabelDhikr); color(R.id.w_label, colors.accent)
            val labelPx = (11f * unit * partFactor(Part.SMALL)).coerceAtMost(14f * density * partFactor(Part.SMALL))
            size(R.id.w_label, labelPx)
            val dayFace = Typo.face(ctx, R.font.kufi_black)
            val lh = Typo.lineHeight(dayFace)
            val room = boxH - 24f * density
            val perPx = Typo.rawWidth(dayFace, phrase, 100f) / 100f
            var px = minOf(room * 0.9f / lh, boxW * 0.97f / perPx, 72f * maxUnit * partFactor(Part.HERO)).coerceAtLeast(9f * density)
            val (across0, down) = WidgetWord.extra(px, cfg.wordLook, density)
            val fits = minOf((room * 0.9f) / (px * lh + down), (boxW * 0.97f) / (px * perPx + across0))
            if (fits < 1f) px = (px * fits).coerceAtLeast(9f * density)
            val (across, _) = WidgetWord.extra(px, cfg.wordLook, density)
            val shown = Kashida.fillPhrase(phrase, boxW * 0.97f - across) { Typo.rawWidth(dayFace, it, px) }
            bigText(R.id.w_dayname, shown, px, dayFace)
            return WidgetMath.nextMidnight(now, zone)
        }

        fun dawnDusk(): Instant {
            val d = DawnDuskCard.of(schedule!!, now, s.hijriOffset)
            val placeL = placeLine()
            val today = now.atZone(zone).toLocalDate()
            val tomorrow = d.date != today
            val fajrL = if (tomorrow) "${str.prayer(PrayerKey.FAJR)} · ${str.tomorrow}" else str.prayer(PrayerKey.FAJR)
            val maghribL = if (tomorrow) "${str.prayer(PrayerKey.MAGHRIB)} · ${str.tomorrow}" else str.prayer(PrayerKey.MAGHRIB)
            val fajrT = d.fajr?.let { fmt.time(it, zone) } ?: "—"
            val maghribT = d.maghrib?.let { fmt.time(it, zone) } ?: "—"
            text(R.id.w_fajr_label, fajrL); color(R.id.w_fajr_label, colors.muted)
            text(R.id.w_maghrib_label, maghribL); color(R.id.w_maghrib_label, colors.muted)
            text(R.id.w_fajr_time, fajrT); color(R.id.w_fajr_time, colors.text)
            text(R.id.w_maghrib_time, maghribT); color(R.id.w_maghrib_time, colors.text)
            val hijri = if (cfg.showDate) d.hijri?.let { fmt.hijri(it) } ?: "" else ""
            text(R.id.w_hijri, hijri); color(R.id.w_hijri, colors.text)
            val ctxLine = when (val r = d.ramadan) {
                is RamadanContext.Fasting -> str.wRamadanFasting(fmt.num(r.day), fmt.durationShort(Duration.ofMinutes(r.minutesLeft)))
                is RamadanContext.BeforeFajr -> str.wRamadanBeforeFajr(fmt.num(r.day), fmt.durationShort(Duration.ofMinutes(r.minutesLeft)))
                is RamadanContext.DaysUntil -> str.wRamadanIn(str.daysCount(fmt.num(r.days.toInt()), r.days))
                RamadanContext.None -> ""
            }
            val liveCtx = d.ramadan is RamadanContext.Fasting || d.ramadan is RamadanContext.BeforeFajr
            text(R.id.w_ramadan, ctxLine); color(R.id.w_ramadan, colors.accent)
            val stamp = stampText()
            text(R.id.w_stamp, stamp); color(R.id.w_stamp, colors.muted)
            val live = liveCtx && cfg.showRemaining
            // The update time travels with a remaining time only.
            val lines = buildList {
                add(placeL)
                add(Line(intArrayOf(R.id.w_fajr_label, R.id.w_maghrib_label), listOf(fajrL, maghribL), 12f, medium))
                add(Line(intArrayOf(R.id.w_fajr_time, R.id.w_maghrib_time), listOf(fajrT, maghribT), 22f, semibold, padPx = 4f * density))
                if (hijri.isNotEmpty()) add(Line(intArrayOf(R.id.w_hijri), listOf(hijri), 12f, regular, drop = 1))
                if (ctxLine.isNotEmpty()) add(Line(intArrayOf(R.id.w_ramadan), listOf(ctxLine), 12f, medium, drop = if (liveCtx) 0 else 2))
                if (live && cfg.showStamp) add(Line(intArrayOf(R.id.w_stamp), listOf(stamp), 10f, regular))
            }
            solve(lines, gap = 2f)
            if (hijri.isEmpty()) visible(R.id.w_hijri, false)
            if (ctxLine.isEmpty()) visible(R.id.w_ramadan, false)
            if (!(live && cfg.showStamp)) visible(R.id.w_stamp, false)
            return WidgetMath.nextChange(kind, now, zone, null)
        }
    }
}
