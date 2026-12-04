package com.doujiao.remote.input

import android.content.Context
import android.text.InputType
import android.text.Selection
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager

/** A keyboard target without a visible editor. Only the IME's unfinished composition stays here. */
internal class ImeView(
    context: Context, private val sender: InputSender, private val unicode: Boolean,
    private val failed: () -> Unit
) : View(context) {
    private val ime = context.getSystemService(InputMethodManager::class.java)
    private var connection: RemoteInputConnection? = null
    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onCheckIsTextEditor() = true

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post {
            if (isAttachedToWindow && requestFocus()) ime.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): RemoteInputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_ACTION_NONE
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        connection?.invalidateInput()
        return RemoteInputConnection(this, sender, unicode, failed).also { connection = it }
    }

    fun dismiss() {
        connection?.invalidateInput()
        connection = null
        if (hasFocus()) {
            ime.hideSoftInputFromWindow(windowToken, 0)
            clearFocus()
        }
    }

    override fun onDetachedFromWindow() {
        dismiss()
        super.onDetachedFromWindow()
    }
}

internal class RemoteInputConnection(
    view: View, private val sender: InputSender, private val unicode: Boolean,
    private val failed: () -> Unit
) : BaseInputConnection(view, true) {
    private var active = true

    fun invalidateInput() {
        active = false
        resetDraft()
    }

    private fun resetDraft() {
        editable?.let {
            removeComposingSpans(it)
            it.clear()
            Selection.setSelection(it, 0)
        }
    }

    override fun closeConnection() {
        invalidateInput()
        super.closeConnection()
    }

    private fun commit(value: String): Boolean {
        if (!active) return false
        resetDraft()
        if (value.isEmpty()) return true
        return sender.commitText(value, unicode).also { if (!it) failed() }
    }

    override fun commitText(text: CharSequence?, newCursorPosition: Int) = commit(text?.toString().orEmpty())

    override fun finishComposingText(): Boolean {
        val value = editable?.toString().orEmpty()
        super.finishComposingText()
        return commit(value)
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (!active || beforeLength !in 0..64 || afterLength !in 0..64) return false
        val draft = editable
        if (!draft.isNullOrEmpty()) {
            draft.delete((draft.length - beforeLength).coerceAtLeast(0), draft.length)
            return true
        }
        repeat(beforeLength) { if (!sender.chord("Backspace")) return false }
        repeat(afterLength) { if (!sender.chord("Delete")) return false }
        return true
    }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
        deleteSurroundingText(beforeLength, afterLength)

    override fun performEditorAction(actionCode: Int) = active && sender.chord("Enter")

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (!active) return false
        if (event.action == KeyEvent.ACTION_UP) return true
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val code = when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> return deleteSurroundingText(1, 0)
            KeyEvent.KEYCODE_FORWARD_DEL -> return deleteSurroundingText(0, 1)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
            KeyEvent.KEYCODE_TAB -> "Tab"
            KeyEvent.KEYCODE_DPAD_LEFT -> "ArrowLeft"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "ArrowRight"
            KeyEvent.KEYCODE_DPAD_UP -> "ArrowUp"
            KeyEvent.KEYCODE_DPAD_DOWN -> "ArrowDown"
            else -> {
                val point = event.unicodeChar
                return point > 0 && Character.isValidCodePoint(point) && commit(String(Character.toChars(point)))
            }
        }
        return sender.chord(code)
    }
}
