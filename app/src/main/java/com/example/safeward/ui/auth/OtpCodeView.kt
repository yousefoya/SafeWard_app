package com.example.safeward.ui.auth

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.example.safeward.R

/**
 * 6-digit segmented OTP input component with auto-advance, paste support,
 * backspace navigation, focus/filled box highlighting, and error shake animation.
 */
class OtpCodeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val boxes = ArrayList<EditText>(DIGIT_COUNT)
    private var suppressTextWatcher = false
    private var hasErrorState = false

    var onCodeChanged: ((String) -> Unit)? = null
    var onCodeCompleted: ((String) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        // Numeric OTP codes must always read left-to-right regardless of system locale.
        layoutDirection = View.LAYOUT_DIRECTION_LTR

        val density = resources.displayMetrics.density
        val boxHeight = (54 * density).toInt()
        val gap = (6 * density).toInt()

        for (index in 0 until DIGIT_COUNT) {
            val box = EditText(context).apply {
                layoutParams = LayoutParams(0, boxHeight, 1f).apply {
                    if (index > 0) marginStart = gap
                }
                gravity = Gravity.CENTER
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(DIGIT_COUNT))
                maxLines = 1
                isSingleLine = true
                textSize = 20f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_soft_charcoal))
                setPadding(0, 0, 0, 0)
                isCursorVisible = true
                hint = "•"
                setHintTextColor(ContextCompat.getColor(context, R.color.text_muted_slate))
            }

            box.setOnFocusChangeListener { _, _ -> updateBoxStyles() }
            box.setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_DEL &&
                    event.action == KeyEvent.ACTION_DOWN &&
                    box.text.isEmpty() &&
                    index > 0
                ) {
                    val prev = boxes[index - 1]
                    prev.setText("")
                    prev.requestFocus()
                    true
                } else {
                    false
                }
            }

            box.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: Editable?) {
                    if (suppressTextWatcher) return
                    hasErrorState = false
                    val raw = s?.toString().orEmpty().filter { it.isDigit() }

                    if (raw.length > 1) {
                        // Support pasting or multi-digit autofill into any box.
                        setCode(raw)
                        return
                    }

                    if (raw != s?.toString().orEmpty()) {
                        suppressTextWatcher = true
                        box.setText(raw)
                        box.setSelection(raw.length)
                        suppressTextWatcher = false
                    }

                    if (raw.length == 1 && index < DIGIT_COUNT - 1) {
                        boxes[index + 1].requestFocus()
                    }

                    updateBoxStyles()
                    val code = getCode()
                    onCodeChanged?.invoke(code)
                    if (code.length == DIGIT_COUNT) {
                        onCodeCompleted?.invoke(code)
                    }
                }
            })

            boxes.add(box)
            addView(box)
        }
        updateBoxStyles()
    }

    fun getCode(): String = boxes.joinToString("") { it.text.toString().trim() }

    fun setCode(code: String) {
        val digits = code.filter { it.isDigit() }.take(DIGIT_COUNT)
        hasErrorState = false
        suppressTextWatcher = true
        for (i in 0 until DIGIT_COUNT) {
            val ch = digits.getOrNull(i)?.toString().orEmpty()
            boxes[i].setText(ch)
            boxes[i].setSelection(ch.length)
        }
        suppressTextWatcher = false

        val focusIndex = digits.length.coerceAtMost(DIGIT_COUNT - 1)
        boxes[focusIndex].requestFocus()
        updateBoxStyles()

        val full = getCode()
        onCodeChanged?.invoke(full)
        if (full.length == DIGIT_COUNT) {
            onCodeCompleted?.invoke(full)
        }
    }

    fun clear() {
        hasErrorState = false
        suppressTextWatcher = true
        boxes.forEach { it.setText("") }
        suppressTextWatcher = false
        updateBoxStyles()
    }

    fun showError() {
        hasErrorState = true
        updateBoxStyles()
        ObjectAnimator.ofFloat(
            this,
            View.TRANSLATION_X,
            0f, -18f, 18f, -12f, 12f, -6f, 6f, 0f
        ).apply {
            duration = 360L
            start()
        }
    }

    fun focusFirst() {
        boxes.firstOrNull()?.requestFocus()
    }

    private fun updateBoxStyles() {
        val density = resources.displayMetrics.density
        val radius = 12f * density
        val normalBg = ContextCompat.getColor(context, R.color.surface_white)
        val filledBg = ContextCompat.getColor(context, R.color.bg_cloud_cream)
        val errorBg = ContextCompat.getColor(context, R.color.vitals_blush_petal)

        val focusStroke = ContextCompat.getColor(context, R.color.text_soft_charcoal)
        val filledStroke = ContextCompat.getColor(context, R.color.security_soft_lavender)
        val emptyStroke = ContextCompat.getColor(context, R.color.surface_warm_linen)
        val errorStroke = ContextCompat.getColor(context, R.color.alert_critical_rose)

        boxes.forEach { box ->
            val focused = box.hasFocus()
            val filled = box.text.isNotEmpty()
            val strokeColor = when {
                hasErrorState -> errorStroke
                focused -> focusStroke
                filled -> filledStroke
                else -> emptyStroke
            }
            val bgColor = when {
                hasErrorState -> errorBg
                filled && !focused -> filledBg
                else -> normalBg
            }
            val strokePx = ((if (focused || hasErrorState) 2f else 1.4f) * density).toInt()
            box.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radius
                setColor(bgColor)
                setStroke(strokePx, strokeColor)
            }
        }
    }

    companion object {
        const val DIGIT_COUNT = 6
    }
}
