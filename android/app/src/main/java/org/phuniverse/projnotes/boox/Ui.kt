package org.phuniverse.projnotes.boox

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.MetricAffectingSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The two faces of the Exam Session page: EB Garamond to read, IBM Plex Mono for labels
 * and numbers (both SIL Open Font License, in assets/fonts).
 */
object Type {
    lateinit var serif: Typeface
    lateinit var serifMedium: Typeface
    lateinit var serifBold: Typeface
    lateinit var serifItalic: Typeface
    lateinit var mono: Typeface
    lateinit var monoMedium: Typeface
    lateinit var monoBold: Typeface

    fun init(ctx: Context) {
        if (::serif.isInitialized) return
        val am = ctx.assets
        fun garamond(w: Int, italic: Boolean) = runCatching {
            Typeface.Builder(am, if (italic) "fonts/EBGaramond-Italic-wght.ttf" else "fonts/EBGaramond-wght.ttf")
                .setFontVariationSettings("'wght' $w").build()
        }.getOrDefault(if (italic) Typeface.create(Typeface.SERIF, Typeface.ITALIC) else Typeface.SERIF)
        fun plex(name: String) = runCatching { Typeface.createFromAsset(am, "fonts/IBMPlexMono-$name.ttf") }.getOrDefault(Typeface.MONOSPACE)
        serif = garamond(400, false)
        serifMedium = garamond(500, false)
        serifBold = garamond(600, false)
        serifItalic = garamond(400, true)
        mono = plex("Regular")
        monoMedium = plex("Medium")
        monoBold = plex("SemiBold")
    }
}

/** A typeface inside text (StaticLayout). */
class FontSpan(private val tf: Typeface) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) { tp.typeface = tf }
    override fun updateMeasureState(tp: TextPaint) { tp.typeface = tf }
}

/** Drafting corners, as on the Exam Session cards: top-left and bottom-right. */
class CornersDrawable(private val len: Float, private val w: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = w }
    override fun draw(c: Canvas) {
        val b = bounds
        val h = w / 2
        c.drawLine(b.left + h, b.top + h, b.left + len, b.top + h, p)
        c.drawLine(b.left + h, b.top + h, b.left + h, b.top + len, p)
        c.drawLine(b.right - h, b.bottom - h, b.right - len, b.bottom - h, p)
        c.drawLine(b.right - h, b.bottom - h, b.right - h, b.bottom - len, p)
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * E-ink building blocks in the Exam Session style, reduced to black and white: serif text,
 * mono capitals for labels, a 1.5 px rule under headings and hairlines between rows, square
 * corners, small line icons. No grey, no ripples, no animation.
 */
object Ui {
    const val INK = Color.BLACK
    const val PAPER = Color.WHITE

    fun dp(ctx: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun text(ctx: Context, s: CharSequence, sp: Float = 19f, tf: Typeface = Type.serif): TextView = TextView(ctx).apply {
        text = s
        setTextColor(INK)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        typeface = tf
        isSoundEffectsEnabled = false
        includeFontPadding = false
        setLineSpacing(0f, 1.12f)
    }

    /** Small mono capitals: section labels, kickers. */
    fun label(ctx: Context, s: CharSequence, sp: Float = 11.5f): TextView =
        text(ctx, s.toString().uppercase(), sp, Type.monoMedium).apply { letterSpacing = 0.1f }

    /** Mono figures and facts: pages, counts, dates. */
    fun meta(ctx: Context, s: CharSequence, sp: Float = 13f): TextView = text(ctx, s, sp, Type.mono)

    private fun frame(ctx: Context, stroke: Float, fill: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(ctx, stroke), INK)
        cornerRadius = dp(ctx, 2f).toFloat()
    }

    /** A line icon in a finger-sized box. */
    fun icon(ctx: Context, res: Int, desc: String, size: Float = 24f, onClick: () -> Unit): ImageView = ImageView(ctx).apply {
        setImageResource(res)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        val box = dp(ctx, 48f)
        val pad = (box - dp(ctx, size)) / 2
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(box, box)
        isClickable = true
        isSoundEffectsEnabled = false
        setOnClickListener { onClick() }
    }

    /** An icon that is on or off: on, it is inverted (white on black). */
    fun toggle(ctx: Context, res: Int, desc: String, on: Boolean, onClick: () -> Unit): ImageView =
        icon(ctx, res, desc, onClick = onClick).apply {
            if (on) {
                setBackgroundColor(INK)
                setColorFilter(PAPER)
            }
        }

    /** An icon with a mono caption under it (bars at the bottom). */
    fun iconLabel(ctx: Context, res: Int, caption: String, active: Boolean = false, onClick: () -> Unit): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(ctx, 4f), dp(ctx, 7f), dp(ctx, 4f), dp(ctx, 7f))
            addView(ImageView(ctx).apply { setImageResource(res); contentDescription = caption },
                LinearLayout.LayoutParams(dp(ctx, 22f), dp(ctx, 22f)))
            addView(text(ctx, caption, 11f, if (active) Type.monoBold else Type.mono).apply {
                letterSpacing = 0.03f
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dp(ctx, 4f), 0, 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            minimumWidth = dp(ctx, 64f)
            isClickable = true
            isSoundEffectsEnabled = false
            setOnClickListener { onClick() }
        }

    /** A button: mono text in a 1.5 px frame; [primary] is filled black; [quiet] has a hairline. */
    fun btn(ctx: Context, label: String, primary: Boolean = false, quiet: Boolean = false, small: Boolean = false,
            onClick: () -> Unit): TextView =
        text(ctx, label, if (small) 13f else 14.5f, Type.monoMedium).apply {
            setTextColor(if (primary) PAPER else INK)
            gravity = Gravity.CENTER
            background = frame(ctx, if (quiet) 1f else 1.5f, if (primary) INK else PAPER)
            minHeight = dp(ctx, if (small) 38f else 46f)
            setPadding(dp(ctx, 14f), dp(ctx, 8f), dp(ctx, 14f), dp(ctx, 8f))
            isClickable = true
            setOnClickListener { onClick() }
        }

    fun rule(ctx: Context, thick: Boolean = false): View = View(ctx).apply {
        setBackgroundColor(INK)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (thick) dp(ctx, 1.5f).coerceAtLeast(2) else 1)
    }

    /** Top of a screen: back, a mono kicker over the serif title, icon actions; a hairline under. */
    fun topBar(ctx: Context, title: CharSequence, kicker: String?, back: (() -> Unit)?, vararg actions: View): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, if (back != null) 2f else 18f), dp(ctx, 4f), dp(ctx, 6f), dp(ctx, 4f))
            minimumHeight = dp(ctx, 60f)
            if (back != null) addView(icon(ctx, R.drawable.ic_back, "Back", onClick = back))
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                if (kicker != null) addView(label(ctx, kicker, 10.5f).apply { setPadding(0, 0, 0, dp(ctx, 2f)) })
                addView(text(ctx, title, 21f, Type.serifBold).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }
            addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            for (a in actions) addView(a)
        }

    /** A section heading: serif title, mono sum at the right, a 1.5 px rule under both. */
    fun h2row(ctx: Context, title: String, sum: String? = null): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(ctx, 20f), 0, 0)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, 0, 0, dp(ctx, 5f))
            addView(text(ctx, title, 23f, Type.serifBold), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (sum != null) addView(meta(ctx, sum, 13f))
        }
        addView(row)
        addView(rule(ctx, thick = true))
    }

    /** A row of a list: serif title, italic line, mono facts; a hairline under. */
    fun row(ctx: Context, title: CharSequence, sub: CharSequence? = null, facts: CharSequence? = null,
            onClick: (() -> Unit)?): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(ctx, 12f), 0, dp(ctx, 12f))
            addView(text(ctx, title, 20f, Type.serifMedium))
            if (sub != null) addView(text(ctx, sub, 17f, Type.serifItalic).apply { setPadding(0, dp(ctx, 3f), 0, 0) })
            if (facts != null) addView(meta(ctx, facts, 12.5f).apply { setPadding(0, dp(ctx, 4f), 0, 0) })
        }
        addView(inner)
        addView(rule(ctx))
        if (onClick != null) {
            isClickable = true
            isSoundEffectsEnabled = false
            setOnClickListener { onClick() }
        }
    }

    /** The lead box: a kicker, a title, a line, and a big mono number at the right; corners drawn. */
    fun hero(ctx: Context, kicker: String, title: String, sub: String?, count: String?, countLabel: String?,
             onClick: (() -> Unit)?): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        background = CornersDrawable(dp(ctx, 14f).toFloat(), dp(ctx, 1.5f).toFloat())
        setPadding(dp(ctx, 18f), dp(ctx, 16f), dp(ctx, 18f), dp(ctx, 15f))
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(ctx, kicker))
            addView(text(ctx, title, 30f, Type.serifBold).apply { setPadding(0, dp(ctx, 5f), 0, dp(ctx, 3f)) })
            if (sub != null) addView(text(ctx, sub, 17f, Type.serifItalic))
        }
        addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (count != null) addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(text(ctx, count, 46f, Type.monoMedium).apply { gravity = Gravity.END })
            if (countLabel != null) addView(label(ctx, countLabel, 10.5f).apply { gravity = Gravity.END })
        })
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(ctx, 4f) }
        if (onClick != null) {
            isClickable = true
            isSoundEffectsEnabled = false
            setOnClickListener { onClick() }
        }
    }

    /** A segmented control: options in one frame, the chosen one inverted. */
    fun seg(ctx: Context, options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = frame(ctx, 1.5f, PAPER)
        for ((i, o) in options.withIndex()) {
            if (i > 0) addView(View(ctx).apply { setBackgroundColor(INK) }, LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(text(ctx, o, 14f, Type.monoMedium).apply {
                gravity = Gravity.CENTER
                minHeight = dp(ctx, 44f)
                if (i == selected) { setBackgroundColor(INK); setTextColor(PAPER) }
                isClickable = true
                isSoundEffectsEnabled = false
                setOnClickListener { onPick(i) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** The tab bar of the main screens, as on the Exam Session page. */
    fun tabBar(a: MainActivity, current: String): LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        val tabs = listOf(
            Triple("today", R.drawable.ic_today, "Today"), Triple("shelf", R.drawable.ic_shelf, "Shelf"),
            Triple("notes", R.drawable.ic_notes, "Notes"), Triple("review", R.drawable.ic_review, "Review"),
            Triple("write", R.drawable.ic_write, "Write"))
        for ((key, res, cap) in tabs) {
            val cell = FrameLayout(a)
            cell.addView(iconLabel(a, res, cap, key == current) { a.tab(key) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (key == current) cell.addView(View(a).apply { setBackgroundColor(INK) },
                FrameLayout.LayoutParams(dp(a, 34f), dp(a, 2f), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** A screen: top bar, hairline, content filling the rest, then the bottom (hairline above). */
    fun screen(ctx: Context, top: View, content: View, vararg bottom: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(PAPER)
        addView(top)
        addView(rule(ctx))
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        for (b in bottom) {
            addView(rule(ctx))
            addView(b)
        }
    }

    fun padded(ctx: Context, v: View, h: Float = 20f, vert: Float = 8f): FrameLayout = FrameLayout(ctx).apply {
        setPadding(dp(ctx, h), dp(ctx, vert), dp(ctx, h), dp(ctx, vert))
        addView(v)
    }

    /** A small bar of page controls: previous, "3 / 7", next. */
    fun pager(ctx: Context, prev: () -> Unit, next: () -> Unit): Pair<LinearLayout, TextView> {
        val lbl = meta(ctx, "", 13f).apply { gravity = Gravity.CENTER }
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 8f), 0, dp(ctx, 8f), 0)
            addView(icon(ctx, R.drawable.ic_prev, "Previous page", 22f, prev))
            addView(lbl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(icon(ctx, R.drawable.ic_next, "Next page", 22f, next))
        }
        return bar to lbl
    }
}
