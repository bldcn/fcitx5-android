/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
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
 * Flow (iOS nine-grid style): digit keys accumulate a digit sequence and the
 * best pinyin combination is sent to the fcitx pinyin engine immediately, so
 * Chinese word candidates appear directly in the normal candidate bar, like
 * iOS nine-grid. No digit-sequence/combination bar is shown; the automatic
 * best combination from [T9Pinyin] always governs, re-ranked on every digit
 * and backspace. Space confirms the first candidate.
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

    private enum class State { Idle, Composing }

    private var state = State.Idle
    private val digits = StringBuilder()
    private var combos: List<T9Pinyin.Combo> = emptyList()

    /** Combination currently shown in the candidate bar (automatic best). */
    private var currentCombo: T9Pinyin.Combo? = null

    /** Exact letter sequence currently held by the engine composition. */
    private var sentInput: String = ""

    // Key rows built by BaseKeyboard.
    private val keyRowViews: List<View> = (0 until childCount).map { getChildAt(it) }

    private val space: TextKeyView by lazy { findViewById(R.id.button_space) }
    private val `return`: ImageKeyView by lazy { findViewById(R.id.button_return) }

    init {
        applyEdgeInsets(resources.configuration.orientation)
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
        val bottomInset = if (landscape) dp(4) else dp(8)
        keyRowViews.forEachIndexed { index, row ->
            (row.layoutParams as ConstraintLayout.LayoutParams).apply {
                leftMargin = sideMargin
                rightMargin = sideMargin
                marginStart = sideMargin
                marginEnd = sideMargin
                if (index == keyRowViews.lastIndex) {
                    bottomMargin = bottomInset
                }
            }
        }
        requestLayout()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyEdgeInsets(newConfig.orientation)
    }

    // ---- state machine ----------------------------------------------------

    /** Drop local digit/combination state. Engine composition is left alone
     *  unless [cancelEngine]; layout switches keep it for the 26-key layout. */
    fun resetState(cancelEngine: Boolean = false) {
        if (cancelEngine && sentInput.isNotEmpty()) {
            super.onAction(
                KeyAction.SymAction(KeySym(KEYSYM_ESCAPE)),
                KeyActionListener.Source.Keyboard
            )
        }
        digits.setLength(0)
        combos = emptyList()
        currentCombo = null
        sentInput = ""
        state = State.Idle
    }

    /**
     * Called by KeyboardWindow when engine preedit emptiness changes.
     * Preedit becoming empty while composing means a candidate was committed
     * (or composition cancelled externally): clear local state so the next
     * digit starts a fresh word. The one exception is our own sync deleting
     * the old combination down to empty before typing the new one; that
     * transient empty event is expected and ignored via [pendingSyncEmpty].
     */
    private var pendingSyncEmpty = 0
    private var pendingSyncEmptyUntil = 0L

    fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (!empty) {
            pendingSyncEmpty = 0
            return
        }
        if (pendingSyncEmpty > 0 && SystemClock.uptimeMillis() <= pendingSyncEmptyUntil) {
            pendingSyncEmpty--
            return
        }
        pendingSyncEmpty = 0
        if (state == State.Composing) {
            resetState()
        }
    }

    /**
     * Make the engine composition exactly [combo] (or empty when null),
     * incrementally: keep the common prefix, backspace the old tail, type the
     * new tail. Letters therefore never stack and the preedit only passes
     * through empty when the combination changes completely.
     */
    private fun syncEngine(combo: T9Pinyin.Combo?) {
        val target = combo?.engineInput ?: ""
        if (target == sentInput) {
            currentCombo = combo
            return
        }
        var prefix = 0
        val maxPrefix = minOf(sentInput.length, target.length)
        while (prefix < maxPrefix && sentInput[prefix] == target[prefix]) prefix++
        if (prefix == 0 && sentInput.isNotEmpty() && target.isNotEmpty()) {
            // Deleting the whole old combination: expect one transient
            // preedit-empty event from our own backspaces.
            pendingSyncEmpty++
            pendingSyncEmptyUntil = SystemClock.uptimeMillis() + 1000
        }
        repeat(sentInput.length - prefix) {
            super.onAction(
                KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_BackSpace)),
                KeyActionListener.Source.Keyboard
            )
        }
        for (ch in target.substring(prefix)) {
            super.onAction(
                KeyAction.FcitxKeyAction(ch.toString()),
                KeyActionListener.Source.Keyboard
            )
        }
        sentInput = target
        currentCombo = combo
    }

    /** Re-rank combinations for the current digits and show the best one's
     *  Chinese candidates immediately. */
    private fun refreshCandidates() {
        combos = T9Pinyin.combos(digits.toString())
        state = if (digits.isEmpty()) State.Idle else State.Composing
        syncEngine(combos.firstOrNull())
    }

    private fun onDigit(digit: Char) {
        if (digits.length < MAX_DIGITS) {
            digits.append(digit)
            refreshCandidates()
        }
    }

    private fun onBackspace() {
        if (digits.isNotEmpty()) {
            digits.deleteCharAt(digits.lastIndex)
            refreshCandidates()
        }
    }

    private fun onClearKey() {
        resetState(cancelEngine = true)
    }

    /** Confirm first candidate with space, then clear local state. */
    private fun onSpace() {
        if (currentCombo == null) return
        super.onAction(
            KeyAction.SymAction(KeySym(FcitxKeyMapping.FcitxKey_space)),
            KeyActionListener.Source.Keyboard
        )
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
                if (state == State.Composing) {
                    onBackspace()
                } else {
                    super.onAction(action, source)
                }
            }

            action is KeyAction.SymAction &&
                action.sym.sym == FcitxKeyMapping.FcitxKey_space -> {
                if (state == State.Composing) {
                    onSpace()
                } else {
                    super.onAction(action, source)
                }
            }

            action is KeyAction.SymAction &&
                action.sym.sym == FcitxKeyMapping.FcitxKey_Return -> {
                // Engine already holds the combination; Return commits it.
                val composing = state == State.Composing
                super.onAction(action, source)
                if (composing) resetState()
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
            action is KeyAction.SymAction && state == State.Composing &&
                (action.sym.sym == FcitxKeyMapping.FcitxKey_Left ||
                    action.sym.sym == FcitxKeyMapping.FcitxKey_Right) -> Unit

            // Backspace swipe selection does not apply to a local sequence.
            action is KeyAction.MoveSelectionAction && state == State.Composing -> Unit
            action is KeyAction.DeleteSelectionAction && state == State.Composing ->
                resetState(cancelEngine = true)

            // Symbol keys (and popup symbols): the engine already holds the
            // combination, so punctuation commits candidate plus symbol.
            action is KeyAction.FcitxKeyAction -> {
                val composing = state == State.Composing
                super.onAction(action, source)
                if (composing) resetState()
            }

            else -> super.onAction(action, source)
        }
    }

    // ---- BaseKeyboard callbacks -------------------------------------------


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
