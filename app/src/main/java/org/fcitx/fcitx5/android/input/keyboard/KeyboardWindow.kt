/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.transition.Slide
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.CapabilityFlag
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.InputBroadcastReceiver
import org.fcitx.fcitx5.android.input.broadcast.ReturnKeyDrawableComponent
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.wm.EssentialWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class KeyboardWindow : InputWindow.SimpleInputWindow<KeyboardWindow>(), EssentialWindow,
    InputBroadcastReceiver {

    private val service by manager.inputMethodService()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val windowManager: InputWindowManager by manager.must()
    private val popup: PopupComponent by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private val returnKeyDrawable: ReturnKeyDrawableComponent by manager.must()

    companion object : EssentialWindow.Key

    override val key: EssentialWindow.Key
        get() = KeyboardWindow

    override fun enterAnimation(lastWindow: InputWindow) = Slide().apply {
        slideEdge = Gravity.BOTTOM
    }.takeIf {
        // disable animation switching between picker
        lastWindow !is PickerWindow
    }

    override fun exitAnimation(nextWindow: InputWindow) =
        super.exitAnimation(nextWindow).takeIf {
            // disable animation switching between picker
            nextWindow !is PickerWindow
        }

    private lateinit var keyboardView: FrameLayout

    private val t9Keyboard: T9Keyboard by lazy { T9Keyboard(context, theme) }

    private val keyboards: HashMap<String, BaseKeyboard> by lazy {
        hashMapOf(
            TextKeyboard.Name to TextKeyboard(context, theme),
            NumberKeyboard.Name to NumberKeyboard(context, theme),
            T9Keyboard.Name to t9Keyboard
        )
    }
    private var currentKeyboardName = ""
    private var lastSymbolType: String by AppPrefs.getInstance().internal.lastSymbolLayout

    /** Whether the current input method is the pinyin engine. */
    private var isPinyinIme = false

    /** Last punctuation mapping, re-applied when a keyboard is attached. */
    private var lastPunctuationMapping: Map<String, String> = emptyMap()

    private val currentKeyboard: BaseKeyboard? get() = keyboards[currentKeyboardName]

    private val keyActionListener = KeyActionListener { it, source ->
        if (it is KeyAction.LayoutSwitchAction) {
            // Only a switch key on the keyboard itself updates the remembered
            // pinyin layout; picker "ABC" keys must not flip the preference.
            switchLayout(it.act, savePinyinLayout = true)
        } else {
            commonKeyActionListener.listener.onKeyAction(it, source)
        }
    }

    private val popupActionListener: PopupActionListener by lazy {
        popup.listener
    }

    // This will be called EXACTLY ONCE
    override fun onCreateView(): View {
        keyboardView = context.frameLayout(R.id.keyboard_view)
        attachLayout(TextKeyboard.Name)
        return keyboardView
    }

    private fun detachCurrentLayout() {
        currentKeyboard?.also {
            it.onDetach()
            keyboardView.removeView(it)
            it.keyActionListener = null
            it.popupActionListener = null
        }
    }

    private fun attachLayout(target: String) {
        currentKeyboardName = target
        currentKeyboard?.let {
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            keyboardView.apply { add(it, lParams(matchParent, matchParent)) }
            it.onAttach()
            it.onReturnDrawableUpdate(returnKeyDrawable.resourceId)
            if (lastPunctuationMapping.isNotEmpty()) {
                it.onPunctuationUpdate(lastPunctuationMapping)
            }
            it.onInputMethodUpdate(fcitx.runImmediately { inputMethodEntryCached })
        }
    }

    fun switchLayout(
        to: String,
        remember: Boolean = true,
        savePinyinLayout: Boolean = false
    ) {
        // An empty target means "last symbol layout"; never resolve it to a
        // pinyin layout, otherwise "?123"/"123" would stop opening symbols.
        val target = to.ifEmpty {
            lastSymbolType.takeUnless {
                it == TextKeyboard.Name || it == T9Keyboard.Name
            } ?: PickerWindow.Key.Symbol.name
        }
        ContextCompat.getMainExecutor(service).execute {
            if (keyboards.containsKey(target)) {
                if (remember) {
                    when {
                        // Manual 26-key <-> nine-grid switch: remember it as
                        // the pinyin layout preference, not as a symbol layout.
                        savePinyinLayout && target == T9Keyboard.Name &&
                            currentKeyboardName == TextKeyboard.Name ->
                            PinyinLayoutPreference.setT9(context, true)
                        savePinyinLayout && target == TextKeyboard.Name &&
                            currentKeyboardName == T9Keyboard.Name ->
                            PinyinLayoutPreference.setT9(context, false)
                        target != TextKeyboard.Name && target != T9Keyboard.Name ->
                            lastSymbolType = target
                    }
                }
                if (target == currentKeyboardName) return@execute
                detachCurrentLayout()
                attachLayout(target)
                if (windowManager.isAttached(this)) {
                    notifyBarLayoutChanged()
                }
            } else {
                if (remember) {
                    lastSymbolType = PickerWindow.Key.Symbol.name
                }
                windowManager.attachWindow(PickerWindow.Key.Symbol)
            }
        }
    }

    /** Layout for ordinary text fields: nine-grid for pinyin if preferred. */
    private fun preferredTextLayout(): String =
        if (isPinyinIme && PinyinLayoutPreference.isT9(context)) {
            T9Keyboard.Name
        } else {
            TextKeyboard.Name
        }

    override fun onStartInput(info: EditorInfo, capFlags: CapabilityFlags) {
        isPinyinIme =
            fcitx.runImmediately { inputMethodEntryCached }.uniqueName == "pinyin"
        if (currentKeyboardName == T9Keyboard.Name) {
            t9Keyboard.resetState()
        }
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val targetLayout = when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER -> NumberKeyboard.Name
            InputType.TYPE_CLASS_PHONE -> NumberKeyboard.Name
            else -> when {
                // Password / email / URL fields always get the 26-key layout.
                capFlags.has(CapabilityFlag.Password) ||
                    capFlags.has(CapabilityFlag.Email) ||
                    capFlags.has(CapabilityFlag.Url) ||
                    variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                    variation == InputType.TYPE_TEXT_VARIATION_URI ->
                    TextKeyboard.Name
                else -> preferredTextLayout()
            }
        }
        switchLayout(targetLayout, remember = false)
    }

    override fun onImeUpdate(ime: InputMethodEntry) {
        isPinyinIme = ime.uniqueName == "pinyin"
        currentKeyboard?.onInputMethodUpdate(ime)
        // Follow input-method switches (e.g. 中/英 key): pinyin uses the
        // remembered layout, everything else uses the 26-key layout.
        // The number layout (number/phone fields) is left alone.
        if (currentKeyboardName == TextKeyboard.Name ||
            currentKeyboardName == T9Keyboard.Name
        ) {
            val desired = preferredTextLayout()
            if (desired != currentKeyboardName) {
                switchLayout(desired, remember = false)
            }
        }
    }

    override fun onPunctuationUpdate(mapping: Map<String, String>) {
        lastPunctuationMapping = mapping
        currentKeyboard?.onPunctuationUpdate(mapping)
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        // Lets the nine-grid know a sent pinyin composition was committed.
        if (currentKeyboardName == T9Keyboard.Name) {
            t9Keyboard.onPreeditEmptyStateUpdate(empty)
        }
    }

    override fun onReturnKeyDrawableUpdate(resourceId: Int) {
        currentKeyboard?.onReturnDrawableUpdate(resourceId)
    }

    override fun onAttached() {
        currentKeyboard?.let {
            it.keyActionListener = keyActionListener
            it.popupActionListener = popupActionListener
            it.onAttach()
        }
        notifyBarLayoutChanged()
    }

    override fun onDetached() {
        currentKeyboard?.let {
            it.onDetach()
            it.keyActionListener = null
            it.popupActionListener = null
        }
        popup.dismissAll()
    }

    // Call this when
    // 1) the keyboard window was newly attached
    // 2) currently keyboard window is attached and switchLayout was used
    private fun notifyBarLayoutChanged() {
        bar.onKeyboardLayoutSwitched(currentKeyboardName == NumberKeyboard.Name)
    }
}