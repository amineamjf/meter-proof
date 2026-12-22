package com.meterproof.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * نظام التصميم الموحّد: ألوان دافئة هادئة، أزرار مسطحة بتموّج لمس، أيقونات خطية (vector)،
 * وبطاقات بحدود رفيعة بلا ظلال. لا مكتبات خارجية ولا موارد غير الأيقونات.
 *
 * الشكل فقط: لا يغيّر سلوك أي زر ولا منطقه.
 */
object Ui {

    // ---- اللوحة: هوية «مسح ميداني» (نفس ألوان لوحة المدير): كحلي عميق وأزرق إشارة وأخضر للحالة الحية.
    val BG = Color.parseColor("#F1F4F7")
    val SURFACE = Color.parseColor("#FFFFFF")
    val BORDER = Color.parseColor("#DCE3E9")
    val INK = Color.parseColor("#0E2A3B")
    val MUTED = Color.parseColor("#5B6B78")
    val ACCENT = Color.parseColor("#1769AA")
    val ACCENT_PRESSED = Color.parseColor("#11507F")
    val ACCENT_SOFT = Color.parseColor("#E1EDF7")
    val ACCENT_INK = Color.parseColor("#0F4C7D")
    val DANGER = Color.parseColor("#C62A3B")
    val LIVE = Color.parseColor("#2E9F5B")
    val LIVE_PRESSED = Color.parseColor("#23804A")
    val WARN = Color.parseColor("#F2A900")
    val NAVY = Color.parseColor("#0E2A3B")
    val NAVY_SOFT = Color.parseColor("#1B4257")
    val DISABLED_FILL = Color.parseColor("#E9EDF0")
    val DISABLED_INK = Color.parseColor("#9AA6AF")

    enum class Kind { PRIMARY, SECONDARY, TONAL, DANGER, GHOST, SUCCESS }

    /** أيقونات الموارد (res/drawable/ic_*.xml). */
    object Icon {
        val MENU = R.drawable.ic_menu
        val HOME = R.drawable.ic_home
        val PHOTOS = R.drawable.ic_photos
        val MAP = R.drawable.ic_map
        val PIN = R.drawable.ic_pin
        val SETTINGS = R.drawable.ic_settings
        val EXPORT = R.drawable.ic_export
        val TRASH = R.drawable.ic_trash
        val CHECK = R.drawable.ic_check
        val CLOSE = R.drawable.ic_close
        val TAG = R.drawable.ic_tag
        val SPARKLE = R.drawable.ic_sparkle
        val PLAY = R.drawable.ic_play
        val PAUSE = R.drawable.ic_pause
        val STOP = R.drawable.ic_stop
        val SHIELD = R.drawable.ic_shield
        val LAYERS = R.drawable.ic_layers
        val REFRESH = R.drawable.ic_refresh
        val FILE = R.drawable.ic_file
        val PLUS = R.drawable.ic_plus
        val LOCK = R.drawable.ic_lock
        val BATTERY = R.drawable.ic_battery
        val DOWNLOAD = R.drawable.ic_download
        val WEB = R.drawable.ic_web
        val BOLT = R.drawable.ic_bolt
        val LIST = R.drawable.ic_list
        val BACK = R.drawable.ic_back
        val NEXT = R.drawable.ic_next
    }

    private const val SKIN_TAG = "ui-skinned"

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()
    fun dpf(c: Context, v: Int): Float = v * c.resources.displayMetrics.density

    fun shape(c: Context, fill: Int, radiusDp: Int, stroke: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dpf(c, radiusDp)
            if (stroke != 0) setStroke(dp(c, 1), stroke)
        }

    /** يُغمّق لونًا بنسبة [f] (0..1): يُستعمل لحافة الزر البارزة السفلى. */
    private fun shade(color: Int, f: Float): Int {
        val a = Color.alpha(color)
        val r = (Color.red(color) * (1 - f)).toInt()
        val g = (Color.green(color) * (1 - f)).toInt()
        val bl = (Color.blue(color) * (1 - f)).toInt()
        return Color.argb(a, r, g, bl)
    }

    /**
     * زر «بارز» حقيقي بلا اعتماد على elevation أندرويد (لا يظهر في كل محاكاة ولا على كل جهاز بنفس القدر):
     * طبقة سفلى بلون أغمق تُشكّل حافة ثابتة 3dp تحت الوجه، فيبدو الزر كمفتاح لوحة تحكم ميدانية لا بطاقة مسطّحة.
     * [pressedLook] تُستعمل لحالة الضغط: بلا الحافة، فيبدو الزر منطبقًا لحظة النقر.
     */
    private fun raised(
        c: Context, fill: Int, radiusDp: Int, pressedLook: Boolean = false,
        rimDp: Int = 3, shadeF: Float = 0.32f, rimColor: Int? = null
    ): LayerDrawable {
        val rim = dp(c, rimDp)
        val base = shape(c, rimColor ?: shade(fill, shadeF), radiusDp)
        val face = shape(c, fill, radiusDp)
        val top = if (pressedLook) rim else 0
        val bottom = if (pressedLook) 0 else rim
        return LayerDrawable(arrayOf(base, face)).apply {
            setLayerInset(1, 0, top, 0, bottom)
        }
    }

    /** أيقونة ملوّنة بحجم [sizeDp]، أو null إن لم تُحمَّل. */
    fun icon(c: Context, res: Int, color: Int, sizeDp: Int = 20) = try {
        c.getDrawable(res)?.mutate()?.apply {
            setTint(color)
            val s = dp(c, sizeDp)
            setBounds(0, 0, s, s)
        }
    } catch (e: Exception) {
        null
    }

    /** يطبّق نمط الزر على زر موجود (نصه وسلوكه كما هما). */
    fun style(b: Button, kind: Kind = Kind.SECONDARY, icon: Int? = null, compact: Boolean = false) {
        val c = b.context
        val fill: Int
        val pressed: Int
        val ink: Int
        val stroke: Int
        val raisedKind: Boolean
        when (kind) {
            Kind.PRIMARY -> { fill = ACCENT; pressed = ACCENT_PRESSED; ink = Color.WHITE; stroke = 0; raisedKind = true }
            Kind.SUCCESS -> { fill = LIVE; pressed = LIVE_PRESSED; ink = Color.WHITE; stroke = 0; raisedKind = true }
            Kind.SECONDARY -> { fill = SURFACE; pressed = Color.parseColor("#E8EEF2"); ink = INK; stroke = BORDER; raisedKind = false }
            Kind.TONAL -> { fill = ACCENT_SOFT; pressed = Color.parseColor("#CFE2F2"); ink = ACCENT_INK; stroke = 0; raisedKind = false }
            Kind.DANGER -> { fill = SURFACE; pressed = Color.parseColor("#FBE9EB"); ink = DANGER; stroke = Color.parseColor("#EBB9BF"); raisedKind = false }
            Kind.GHOST -> { fill = Color.TRANSPARENT; pressed = Color.parseColor("#14000000"); ink = INK; stroke = 0; raisedKind = false }
        }
        // زاوية أقل استدارة من «الحبة»: مفتاح لوحة تحكم لا شارة متجر تطبيقات
        val radius = 10
        val normal = if (raisedKind) raised(c, fill, radius) else shape(c, fill, radius, stroke)
        val pressedDrawable = if (raisedKind) raised(c, fill, radius, pressedLook = true) else shape(c, pressed, radius, stroke)
        val off = if (raisedKind) shape(c, DISABLED_FILL, radius) else shape(c, DISABLED_FILL, radius, stroke)
        val states = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), off)
            if (raisedKind) addState(intArrayOf(android.R.attr.state_pressed), pressedDrawable)
            addState(intArrayOf(), normal)
        }
        val mask = shape(c, Color.WHITE, radius)
        val ripple = if (raisedKind) ColorStateList.valueOf(Color.argb(40, 255, 255, 255)) else ColorStateList.valueOf(pressed)
        b.background = RippleDrawable(ripple, states, mask)
        b.stateListAnimator = null
        b.elevation = 0f
        b.isAllCaps = false
        b.textSize = if (compact) 13f else 15f
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(DISABLED_INK, ink)
            )
        )
        b.minHeight = dp(c, if (compact) 42 else 52)
        b.minimumHeight = dp(c, if (compact) 42 else 52)
        b.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 8))
        b.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        if (icon != null) {
            val d = icon(c, icon, ink, if (compact) 18 else 20)
            b.setCompoundDrawablesRelative(d, null, null, null)
            b.compoundDrawablePadding = dp(c, 10)
        } else {
            b.setCompoundDrawablesRelative(null, null, null, null)
            b.gravity = Gravity.CENTER
        }
        b.tag = SKIN_TAG
    }

    /** زر جديد منسَّق. */
    fun button(
        c: Context, text: String, kind: Kind = Kind.SECONDARY, icon: Int? = null,
        compact: Boolean = false, onClick: () -> Unit
    ): Button = Button(c).apply {
        this.text = text
        style(this, kind, icon, compact)
        setOnClickListener { onClick() }
    }

    /** بطاقة بيضاء بحد رفيع، رأسية. */
    fun card(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(c, SURFACE, 20, BORDER)
        setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 18))
    }

    /**
     * يمرّ على شجرة العرض ويُنسّق كل زر عادي لم يُنسَّق بعد (الأزرار الافتراضية للنظام)
     * بنمط ثانوي. يترك الأزرار المنسَّقة وأي عنصر آخر كما هو.
     */
    fun skin(root: View) {
        if (root is Button) {
            if (root.tag != SKIN_TAG) style(root, Kind.SECONDARY, null, compact = true)
            return
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) skin(root.getChildAt(i))
    }

    /** نص عنوان صغير بأيقونة اختيارية (لعنوان البطاقة). */
    fun styleHeading(t: TextView) {
        t.setTextColor(INK)
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /**
     * مظهر النافذة: شريط الحالة بلون الخلفية بأيقونات داكنة، ثم تنسيق الأزرار غير المنسَّقة.
     * يُستدعى بعد setContentView في كل شاشة. الشكل فقط.
     */
    fun apply(activity: android.app.Activity) {
        try {
            val w = activity.window
            w.setBackgroundDrawable(ColorDrawable(BG))
            w.statusBarColor = NAVY
            w.navigationBarColor = BG
            w.decorView.systemUiVisibility = w.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            skin(w.decorView)
        } catch (e: Exception) {
            // الشكل لا يُسقط الشاشة
        }
    }

    /** شريحة فلترة قابلة للنقر (تموّج لمس حقيقي)، لصفّ فلاتر مثل حالات الجولة. */
    fun chip(c: Context, text: String, selected: Boolean, onClick: () -> Unit): TextView = TextView(c).apply {
        this.text = text
        textSize = 13f
        setTextColor(if (selected) Color.WHITE else INK)
        val fill = if (selected) ACCENT else SURFACE
        val stroke = if (selected) ACCENT else BORDER
        val mask = shape(c, Color.WHITE, 16)
        background = RippleDrawable(
            ColorStateList.valueOf(if (selected) ACCENT_PRESSED else Color.parseColor("#1A000000")),
            shape(c, fill, 16, if (selected) 0 else stroke), mask
        )
        setPadding(dp(c, 13), dp(c, 7), dp(c, 13), dp(c, 7))
        setOnClickListener { onClick() }
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(c, 7) }
    }

    /** حبة حالة صغيرة (نقطة ملوّنة + نص). */
    fun pill(c: Context, text: String, dot: Int, fill: Int, ink: Int): TextView = TextView(c).apply {
        this.text = text
        textSize = 13f
        setTextColor(ink)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = shape(c, fill, 20)
        setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6))
        gravity = Gravity.CENTER_VERTICAL
        val d = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dot); setSize(dp(c, 9), dp(c, 9)); setBounds(0, 0, dp(c, 9), dp(c, 9)) }
        setCompoundDrawablesRelative(d, null, null, null)
        compoundDrawablePadding = dp(c, 8)
    }

    /** مربع إحصاء: رقم كبير وتحته وصف. [value] و[caption] يُحدَّثان لاحقًا من الخارج. */
    class Stat(c: Context, dark: Boolean) {
        val value = TextView(c).apply {
            textSize = 24f
            setTextColor(if (dark) Color.WHITE else INK)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        val caption = TextView(c).apply {
            textSize = 12f
            setTextColor(if (dark) Color.parseColor("#A9C2D3") else MUTED)
            gravity = Gravity.CENTER
        }
        val view = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(c, if (dark) NAVY_SOFT else BG, 14)
            setPadding(dp(c, 8), dp(c, 12), dp(c, 8), dp(c, 10))
            addView(value)
            addView(caption)
        }
    }

    /** بلاطة اختصار: أيقونة فوق نص، تُصفّ اثنتين في الصف. */
    fun tile(c: Context, text: String, icon: Int, onClick: () -> Unit): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val radius = 14
        val mask = shape(c, Color.WHITE, radius)
        val normal = raised(c, SURFACE, radius, rimDp = 2, rimColor = Color.parseColor("#D7E0E7"))
        val pressed = raised(c, SURFACE, radius, pressedLook = true, rimDp = 2, rimColor = Color.parseColor("#D7E0E7"))
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#14000000")), states, mask)
        setPadding(dp(c, 10), dp(c, 16), dp(c, 10), dp(c, 14))
        isClickable = true
        isFocusable = true
        contentDescription = text
        setOnClickListener { onClick() }
        addView(LinearLayout(c).apply {
            background = shape(c, ACCENT_SOFT, 11)
            setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8))
            addView(android.widget.ImageView(c).apply {
                setImageDrawable(icon(c, icon, ACCENT_INK, 22))
            }, LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(TextView(c).apply {
            this.text = text
            textSize = 14f
            setTextColor(INK)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(0, dp(c, 8), 0, 0)
        })
    }

    @Suppress("unused")
    private val unused = ColorDrawable(0)
}
