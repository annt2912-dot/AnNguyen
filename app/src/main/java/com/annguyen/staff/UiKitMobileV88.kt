package com.annguyen.staff

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat
import java.util.Locale

/**
 * Bo Giao dien Di dong Chuan Thuong hieu Y te An Nguyen & Nam Thanh (v8.8.0).
 * Tu co gian theo mat do diem anh (dp/sp), khong phu thuoc R.id XML de tranh xung dot bien dich.
 */
object UiKitMobileV88 {
    val COLOR_NAVY = Color.parseColor("#155178")
    val COLOR_NAVY_DARK = Color.parseColor("#0F3B57")
    val COLOR_TEAL = Color.parseColor("#0D6770")
    val COLOR_TEAL_SOFT = Color.parseColor("#F0FDFA")
    val COLOR_GOLD = Color.parseColor("#E6B828")
    val COLOR_PURPLE = Color.parseColor("#6D28D9")
    val COLOR_PURPLE_SOFT = Color.parseColor("#F5F3FF")
    val COLOR_GREEN = Color.parseColor("#0E7A3E")
    val COLOR_GREEN_SOFT = Color.parseColor("#ECFDF5")
    val COLOR_AMBER = Color.parseColor("#B45309")
    val COLOR_AMBER_SOFT = Color.parseColor("#FFFBEB")
    val COLOR_RED = Color.parseColor("#B42318")
    val COLOR_RED_SOFT = Color.parseColor("#FEF2F2")
    val COLOR_BG = Color.parseColor("#F1F5F9")
    val COLOR_BORDER = Color.parseColor("#CBD5E1")
    val COLOR_TEXT = Color.parseColor("#0F172A")
    val COLOR_MUTED = Color.parseColor("#475569")

    fun dp(ctx: Context, value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            ctx.resources.displayMetrics
        ).toInt()
    }

    fun roundedBg(fillColor: Int, strokeColor: Int = fillColor, radiusDp: Int = 12, strokePx: Int = 2): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusDp * 2.75f
            setColor(fillColor)
            if (strokePx > 0) setStroke(strokePx, strokeColor)
        }
    }

    fun makeCard(ctx: Context, marginBottomDp: Int = 12, borderLeftColor: Int? = null): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(ctx, 14)
            setPadding(pad, pad, pad, pad)
            background = roundedBg(Color.WHITE, borderLeftColor ?: COLOR_BORDER, 14, dp(ctx, if (borderLeftColor != null) 2 else 1))
            elevation = dp(ctx, 2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(ctx, marginBottomDp)
            }
        }
    }

    fun makeSectionTitle(ctx: Context, text: String, color: Int = COLOR_NAVY): TextView {
        return TextView(ctx).apply {
            this.text = text
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.2f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 0, 0, dp(ctx, 6))
        }
    }

    fun makeLabel(ctx: Context, text: String, topDp: Int = 8): TextView {
        return TextView(ctx).apply {
            this.text = text
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.6f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(ctx, topDp), 0, dp(ctx, 4))
        }
    }

    fun makeBodyText(ctx: Context, text: String, color: Int = COLOR_MUTED, sizeSp: Float = 12.8f): TextView {
        return TextView(ctx).apply {
            this.text = text
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        }
    }

    fun makeBadge(ctx: Context, text: String, bgColor: Int, fgColor: Int): TextView {
        return TextView(ctx).apply {
            this.text = text
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.4f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            val px = dp(ctx, 9)
            val py = dp(ctx, 4)
            setPadding(px, py, px, py)
            background = roundedBg(bgColor, fgColor, 999, 1)
        }
    }

    fun makeInput(
        ctx: Context,
        hintText: String,
        isPassword: Boolean = false,
        isNumeric: Boolean = false,
        mono: Boolean = false
    ): EditText {
        return EditText(ctx).apply {
            hint = hintText
            setTextColor(COLOR_TEXT)
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            if (mono) typeface = Typeface.MONOSPACE
            val pH = dp(ctx, 12)
            val pV = dp(ctx, 10)
            setPadding(pH, pV, pH, pV)
            background = roundedBg(Color.parseColor("#F8FAFC"), COLOR_BORDER, 10, dp(ctx, 1))
            inputType = when {
                isPassword && isNumeric -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                isPassword -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                isNumeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    fun makeButton(
        ctx: Context,
        label: String,
        bgColor: Int = COLOR_NAVY,
        fgColor: Int = Color.WHITE,
        topMarginDp: Int = 8,
        onClick: (View) -> Unit
    ): Button {
        return Button(ctx).apply {
            text = label
            isAllCaps = false
            setTextColor(fgColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            val pH = dp(ctx, 14)
            val pV = dp(ctx, 10)
            setPadding(pH, pV, pH, pV)
            val border = if (bgColor == Color.WHITE) COLOR_BORDER else bgColor
            background = roundedBg(bgColor, border, 10, dp(ctx, 1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(ctx, topMarginDp)
            }
            setOnClickListener(onClick)
        }
    }

    fun formatVnd(amount: Long): String {
        val nf = NumberFormat.getInstance(Locale("vi", "VN"))
        return nf.format(amount) + " đ"
    }
}
