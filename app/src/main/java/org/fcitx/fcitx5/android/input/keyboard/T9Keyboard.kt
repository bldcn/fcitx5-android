/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.allViews
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.KeySym
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import splitties.dimensions.dp
import splitties.views.imageResource

/**
 * Remembered pinyin keyboard layout ("t9" nine-grid or "text" 26-key).
 * Kept in its own SharedPreferences so AppPrefs does not need a new entry.
 */
object PinyinLayoutPreference {
    private const val PREFS_NAME = "pinyin_layout"
    private const val KEY_LAYOUT = "layout"
    private const val VALUE_T9 = "t9"
    private const val VALUE_TEXT = "text"

    /** Defaults to nine-grid, per product spec. */
    fun isT9(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAYOUT, VALUE_T9) != VALUE_TEXT

    fun setT9(context: Context, t9: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAYOUT, if (t9) VALUE_T9 else VALUE_TEXT)
            .apply()
    }
}

/** Digit key of the nine-grid, e.g. letters "ABC" with small "2" below. */
private class T9DigitKey(digit: Char, letters: String) : KeyDef(
    Appearance.AltText(
        displayText = letters,
        altText = digit.toString(),
        textSize = 21f,
        textStyle = Typeface.BOLD,
        percentWidth = 0.20f,
        variant = Appearance.Variant.Normal
    ),
    // Intercepted by T9Keyboard.onAction; never forwarded to the engine.
    setOf(Behavior.Press(KeyAction.FcitxKeyAction(digit.toString()))),
    arrayOf(Popup.Preview(letters))
)

/** The "1" key: punctuation, like iOS nine-grid. Long press for variants. */
private class T9OneKey : KeyDef(
    Appearance.AltText(
        displayText = ",.?!",
        altText = "1",
        textSize = 17f,
        textStyle = Typeface.BOLD,
        percentWidth = 0.20f,
        variant = Appearance.Variant.Normal
    ),
    setOf(Behavior.Press(KeyAction.FcitxKeyAction(","))),
    arrayOf(Popup.Preview(",.?!"), Popup.Keyboard.Preset(","))
)

/** Left-column symbol key; [symbol] is ASCII, display follows punctuation mapping. */
private class T9SymbolKey(symbol: String) : KeyDef(
    Appearance.Text(
        displayText = symbol,
        textSize = 23f,
        percentWidth = 0.14f,
        variant = Appearance.Variant.Alternative
    ),
    setOf(Behavior.Press(KeyAction.FcitxKeyAction(symbol))),
    arrayOf(Popup.Preview(symbol), Popup.Keyboard.Preset(symbol))
)

/** "重输" (clear / retype) key. Uses a sentinel action intercepted by T9Keyboard. */
private class T9ClearKey : KeyDef(
    Appearance.Text(
        displayText = "重输",
        textSize = 16f,
        percentWidth = 0.26f,
        variant = Appearance.Variant.Alternative
    ),
    setOf(
        Behavior.Press(
            KeyAction.FcitxKeyAction(T9Keyboard.CLEAR_SENTINEL, code = 0)
        )
    )
)

private class T9LanguageKey : KeyDef(
    Appearance.Image(
        src = R.drawable.ic_baseline_language_24,
        percentWidth = 0.11f,
        variant = Appearance.Variant.Alternative,
        viewId = R.id.button_lang
    ),
    setOf(
        Behavior.Press(KeyAction.LangSwitchAction),
        Behavior.LongPress(KeyAction.ShowInputMethodPickerAction)
    )
)

/**
 * iOS-style nine-grid (T9) pinyin keyboard.
 *
 * Flow: digit keys accumulate a digit sequence locally and the bar above the
 * keys shows ranked pinyin combinations from [T9Pinyin]. Tapping a combination
 * sends its letters to the fcitx pinyin engine as ordinary key events; word
 * candidates then appear in the normal candidate bar. Space with a pending
 * digit sequence sends the first combination plus space (confirm first word).
 *
 * The candidate bar itself is driven by engine events and cannot be fed local
 * combinations, hence the combination bar owned by this keyboard.
 */
@SuppressLint("ViewConstructor")
class T9Keyboard(
    context: Context,
    theme: Theme
) : BaseKeyboard(context, theme, Layout) {

    companion object {
        const val Name = "T9"

        /** Sentinel FcitxKeyAction text for the clear key; never forwarded. */
        const val CLEAR_SENTINEL = "\u0001T9_CLEAR"

        private const val MAX_DIGITS = 24

        // X11 keysym for Escape; cancels engine composition.
        private const val KEYSYM_ESCAPE = 0xff1b

        private val SYMBOL_ASCII = setOf(",", ".", "?")

        // Width shares: left symbols 14%, each digit column 20%, right
        // function column 26%. Bottom row space fills the remaining 44%.
        val Layout: List<List<KeyDef>> = listOf(
            listOf(
                T9SymbolKey(","),
                T9OneKey(),
                T9DigitKey('2', "ABC"),
                T9DigitKey('3', "DEF"),
                BackspaceKey(0.26f)
            ),
            listOf(
                T9SymbolKey("."),
                T9DigitKey('4', "GHI"),
                T9DigitKey('5', "JKL"),
                T9DigitKey('6', "MNO"),
                T9ClearKey()
            ),
            listOf(
                T9SymbolKey("?"),
                T9DigitKey('7', "PQRS"),
                T9DigitKey('8', "TUV"),
                T9DigitKey('9', "WXYZ"),
                LayoutSwitchKey(
                    "26键", TextKeyboard.Name, 0.26f, KeyDef.Appearance.Variant.Alternative
                )
            ),
            listOf(
                LayoutSwitchKey("123", "", 0.14f, KeyDef.Appearance.Variant.Alternative),
                T9LanguageKey(),
                ImagePickerSwitchKey(
                    R.drawable.ic_baseline_tag_faces_24,
                    PickerWindow.Key.Emoji,
                    0.11f,
                    KeyDef.Appearance.Variant.Alternative
                ),
                SpaceKey(),
                ReturnKey(0.20f)
            )
        )
    }

    private enum class State { Idle, Digits, Engine }

    private var state = State.Idle
    private val digits = StringBuilder()
    private var combos: List<T9Pinyin.Combo> = emptyList()
    private var sentPinyin: String = ""

    // Key rows built by BaseKeyboard; captured before adding the combo bar.
    private val keyRowViews: List<View> = (0 until childCount).map { getChildAt(it) }

    private val chipRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), 0, dp(2), 0)
    }

    private val comboBar = HorizontalScrollView(context).apply {
        id = View.generateViewId()
        isHorizontalScrollBarEnabled = false
        setBackgroundColor(theme.keyboardColor)
        addView(
            chipRow,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    private val space: TextKeyView by lazy { findViewById(R.id.button_space) }
    private val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

    init {
        addView(
            comboBar,
            ConstraintLayout.LayoutParams(0, dp(42)).apply {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID
                rightToRight = ConstraintLayout.LayoutParams.PARENT_ID
            }
        )
        // First key row hangs below the combo bar instead of the parent top;
        // the remaining rows keep their chain and split the leftover height.
        (keyRowViews.first().layoutParams as ConstraintLayout.LayoutParams).apply {
            topToTop = ConstraintLayout.LayoutParams.UNSET
            topToBottom = comboBar.id
        }
        applyEdgeInsets(resources.configuration.orientation)
        refreshBar()
    }

    /**
     * Pixel 6 Pro friendly insets, matching the safe-area margins BaseKeyboard
     * applies to every keyboard: portrait 5dp side margin (edge key caps sit
     * 8dp from the curved glass including the 3dp key margin) and 8dp bottom
     * margin above the navigation inset, clearing the gesture bar. Landscape
     * instead centres the grid with 13% side margins rather than stretching
     * keys across the full 891dp width, with a 4dp bottom margin.
     * Unlike BaseKeyboard (construction-time only), this reapplies on rotation.
     */
    private fun applyEdgeInsets(orientation: Int) {
        val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val sideMargin =
            if (landscape) (resources.displayMetrics.widthPixels * 0.13f).toInt() else dp(5)
        val bottomMargin = if (landscape) dp(4) else dp(8)
        (comboBar.layoutParams as ConstraintLayout.LayoutParams).apply {
            height = if (landscape) dp(34) else dp(42)
            leftMargin = sideMargin
            rightMargin = sideMargin
            marginStart = sideMargin
            marginEnd = sideMargin
        }
        keyRowViews.forEachIndexed { index, row ->
            (row.layoutParams as ConstraintLayout.LayoutParams).apply {
                leftMargin = sideMargin
                rightMargin = sideMargin
                marginStart = sideMargin
                marginEnd = sideMargin
                if (index == keyRowViews.lastIndex) {
                    bottomMargin = bottomMargin
                }
            }
        }
        requestLayout()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyEdgeInsets(newConfig.orientation)
    }

    // ---- combination bar -------------------------------------------------

    private enum class ChipStyle { Status, First, Normal, Hint }

    private fun makeChip(text: String, style: ChipStyle, onClick: (() -> Unit)? = null): TextView {
        val (bg, fg) = when (style) {
            ChipStyle.Status -> theme.altKeyBackgroundColor to theme.altKeyTextColor
            ChipStyle.First -> theme.accentKeyBackgroundColor to theme.accentKeyTextColor
            ChipStyle.Normal -> theme.keyBackgroundColor to theme.keyTextColor
            ChipStyle.Hint -> theme.keyboardColor to theme.altKeyTextColor
        }
        return TextView(context).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (style == ChipStyle.Status) 16f else 17f)
            if (style == ChipStyle.Status || style == ChipStyle.First) {
                setTypeface(typeface, Typeface.BOLD)
            }
            setTextColor(fg)
            minWidth = dp(48)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(bg)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            }
            if (onClick != null) {
                isClickable = true
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
        }
    }

    private fun refreshBar() {
        combos = if (state == State.Digits) {
            T9Pinyin.combos(digits.toString())
        } else {
            emptyList()
        }
        chipRow.removeAllViews()
        when (state) {
            State.Idle -> {
                chipRow.addView(makeChip("九宫格拼音", ChipStyle.Status))
                chipRow.addView(makeChip("点按数字键输入拼音", ChipStyle.Hint))
            }
            State.Digits -> {
                chipRow.addView(makeChip(digits.toString(), ChipStyle.Status))
                if (combos.isEmpty()) {
                    chipRow.addView(makeChip("无匹配拼音", ChipStyle.Hint))
                } else {
                    combos.forEachIndexed { index, combo ->
                        chipRow.addView(
                            makeChip(
                                combo.display,
                                if (index == 0) ChipStyle.First else ChipStyle.Normal
                            ) { sendCombo(combo, confirm = false) }
                        )
                    }
                }
            }
            State.Engine -> {
                chipRow.addView(makeChip(sentPinyin, ChipStyle.Status))
                chipRow.addView(makeChip("在上方候选栏选词", ChipStyle.Hint))
            }
        }
        comboBar.post { comboBar.scrollTo(0, 0) }
    }

    // ---- state machine ----------------------------------------------------

    /** Drop any local digit sequence / engine-tracking state. */
    fun resetState() {
        digits.setLength(0)
        combos = emptyList()
        sentPinyin = ""
        state = State.Idle
        refreshBar()
    }

    /**
     * Called by KeyboardWindow when engine preedit emptiness changes.
     * Preedit becoming empty while we sent letters means the word was
     * committed (or composition cancelled): back to digit entry.
     * Ignored in other states, e.g. when a digit press already confirmed the
     * previous word and started a new sequence before this event arrived.
     */
    fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (empty && state == State.Engine) {
            resetState()
        }
    }

    private fun sendCombo(combo: T9Pinyin.Combo, confirm: Boolean) {
        for (ch in combo.engineInput) {
            super.onAction(
                KeyAction.FcitxKeyAction(ch.toString()),
                KeyActionListener.Source.Keyboard
            )
        }
        if (confirm) {
            super.onAction(
                KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_space)),
                KeyActionListener.Source.Keyboard
            )
        }
        digits.setLength(0)
        combos = emptyList()
        sentPinyin = combo.display
        state = State.Engine
        refreshBar()
    }

    private fun onDigit(digit: Char) {
        if (state == State.Engine) {
            // Confirm the first candidate, then start the next word.
            super.onAction(
                KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_space)),
                KeyActionListener.Source.Keyboard
            )
            digits.setLength(0)
        }
        if (digits.length < MAX_DIGITS) {
            digits.append(digit)
        }
        state = State.Digits
        refreshBar()
    }

    private fun onClearKey() {
        if (state == State.Engine) {
            // Cancel the composition we sent to the engine.
            super.onAction(
                KeyAction.SymAction(KeySym(KEYSYM_ESCAPE)),
                KeyActionListener.Source.Keyboard
            )
        }
        resetState()
    }

    override fun onAction(action: KeyAction, source: KeyActionListener.Source) {
        when {
            action is KeyAction.FcitxKeyAction && action.act == CLEAR_SENTINEL -> onClearKey()

            action is KeyAction.FcitxKeyAction &&
                source == KeyActionListener.Source.Keyboard &&
                action.act.length == 1 && action.act[0] in '2'..'9' ->
                onDigit(action.act[0])

            action is KeyAction.SymAction &&
                action.sym.sym == FcitxKeyMapping.FcitxKey_BackSpace -> {
                if (state == State.Digits) {
                    if (digits.isNotEmpty()) digits.deleteCharAt(digits.lastIndex)
                    if (digits.isEmpty()) state = State.Idle
                    refreshBar()
                } else {
                    super.onAction(action, source)
                }
            }

            action is KeyAction.SymAction &&
                action.sym.sym == FcitxKeyMapping.FcitxKey_space -> {
                if (state == State.Digits) {
                    // Space confirms the first combination and first word.
                    combos.firstOrNull()?.let { sendCombo(it, confirm = true) }
                } else {
                    super.onAction(action, source)
                }
            }

            action is KeyAction.SymAction &&
                action.sym.sym == FcitxKeyMapping.FcitxKey_Return -> {
                if (state == State.Digits) {
                    val first = combos.firstOrNull()
                    if (first != null) {
                        sendCombo(first, confirm = false)
                    } else {
                        resetState()
                    }
                }
                super.onAction(action, source)
            }

            // Leaving this keyboard / input method: drop the local sequence.
            action is KeyAction.LayoutSwitchAction ||
                action is KeyAction.PickerSwitchAction ||
                action is KeyAction.LangSwitchAction ||
                action is KeyAction.ShowInputMethodPickerAction ||
                action is KeyAction.SpaceLongPressAction -> {
                resetState()
                super.onAction(action, source)
            }

            // Space-swipe cursor movement does not apply to a local sequence.
            action is KeyAction.SymAction && state == State.Digits &&
                (action.sym.sym == FcitxKeyMapping.FcitxKey_Left ||
                    action.sym.sym == FcitxKeyMapping.FcitxKey_Right) -> Unit

            // Backspace swipe selection does not apply to a local sequence.
            action is KeyAction.MoveSelectionAction && state == State.Digits -> Unit
            action is KeyAction.DeleteSelectionAction && state == State.Digits -> resetState()

            // Symbol keys (and popup symbols): flush the first combination to
            // the engine first, then let the engine handle the punctuation,
            // which normally commits the first candidate plus the symbol.
            action is KeyAction.FcitxKeyAction -> {
                if (state == State.Digits) {
                    val first = combos.firstOrNull()
                    if (first != null) sendCombo(first, confirm = false) else resetState()
                }
                super.onAction(action, source)
            }

            else -> super.onAction(action, source)
        }
    }

    // ---- BaseKeyboard callbacks -------------------------------------------

    override fun onAttach() {
        super.onAttach()
        refreshBar()
    }

    override fun onDetach() {
        super.onDetach()
        // Do not carry a stale sequence/composition across layout switches.
        resetState()
    }

    override fun onReturnDrawableUpdate(returnDrawable: Int) {
        `return`.img.imageResource = returnDrawable
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        allViews.filterIsInstance(TextKeyView::class.java).forEach { view ->
            val def = view.def as? KeyDef.Appearance.Text ?: return@forEach
            if (def.displayText in SYMBOL_ASCII) {
                view.mainText.text = mapping[def.displayText] ?: def.displayText
            }
        }
    }

    override fun onInputMethodUpdate(ime: InputMethodEntry) {
        space.mainText.text = buildString {
            append(ime.displayName)
            ime.subMode.run { label.ifEmpty { name.ifEmpty { null } } }?.let { append(" ($it)") }
        }
        if (ime.uniqueName != "pinyin" || ime.subMode.label == "英") {
            resetState()
        }
    }
}
