package com.qrmask.owner

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** ثيم موحد للتطبيق - نفس ألوان صفحة المتصل (داكن + أخضر) */
object Ui {
    const val BG       = 0xFF0A0F1C.toInt()
    const val CARD     = 0xFF111A2D.toInt()
    const val CARD2    = 0xFF15223A.toInt()
    const val LINE     = 0xFF22314E.toInt()
    const val INK      = 0xFFE6EEFC.toInt()
    const val MUTED    = 0xFF93A5C4.toInt()
    const val GREEN    = 0xFF22C55E.toInt()
    const val GREEN_DK = 0xFF16A34A.toInt()
    const val RED      = 0xFFEF4444.toInt()
    const val ON_GREEN = 0xFF04140B.toInt()

    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun shape(c: Context, color: Int, radius: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(c, radius).toFloat()
            if (stroke != null) setStroke(dp(c, 1), stroke)
        }

    fun circle(color: Int): GradientDrawable =
        GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    /** خلفية بتأثير لمس (ripple) فوق شكل */
    fun ripple(c: Context, base: GradientDrawable): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), base, null)

    /** إعداد النافذة: ألوان الشريط + اتجاه RTL */
    fun setup(a: Activity, bg: Int = BG) {
        a.window.statusBarColor = bg
        a.window.navigationBarColor = bg
        a.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    fun text(c: Context, t: String, size: Float, color: Int = INK, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    fun button(
        c: Context, t: String, bg: Int = GREEN, fg: Int = ON_GREEN,
        stroke: Int? = null, size: Float = 16f
    ): Button = Button(c).apply {
        text = t; setTextColor(fg); textSize = size; isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        stateListAnimator = null
        background = ripple(c, shape(c, bg, 16, stroke))
        setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
    }

    /** زر صغير بشكل "شيب" للإجراءات داخل الكارت */
    fun chip(c: Context, t: String, fg: Int = INK): TextView = TextView(c).apply {
        text = t; textSize = 13.5f; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = ripple(c, shape(c, CARD2, 12, LINE))
        setPadding(dp(c, 8), dp(c, 11), dp(c, 8), dp(c, 11))
    }

    fun input(c: Context, hint: String, password: Boolean = false, email: Boolean = false): EditText =
        EditText(c).apply {
            this.hint = hint
            setHintTextColor(MUTED); setTextColor(INK); textSize = 15.5f
            background = shape(c, 0xFF0E1830.toInt(), 14, LINE)
            setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
            inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                email    -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                else     -> InputType.TYPE_CLASS_TEXT
            }
        }

    fun card(c: Context): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = shape(c, CARD, 20, LINE)
        setPadding(dp(c, 18), dp(c, 16), dp(c, 18), dp(c, 16))
    }

    fun lp(c: Context, top: Int = 0, w: Int = ViewGroup.LayoutParams.MATCH_PARENT) =
        LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(c, top) }

    /** AlertDialog بثيم داكن */
    fun dialog(c: Context): android.app.AlertDialog.Builder =
        android.app.AlertDialog.Builder(c, android.R.style.Theme_Material_Dialog_Alert)
}
