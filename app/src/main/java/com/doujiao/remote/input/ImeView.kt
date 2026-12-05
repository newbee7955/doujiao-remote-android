package com.doujiao.remote.input

import android.content.Context
import android.text.InputType
import android.text.Selection
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.TextAttribute
import androidx.annotation.RequiresApi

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
        val next = if (android.os.Build.VERSION.SDK_INT >= 34)
            ReplacingInputConnection(this, sender, unicode, failed)
        else RemoteInputConnection(this, sender, unicode, failed)
        connection = next
        return next
    }

    // Some keyboards deliver post-IME key events to the focused View, bypassing the
    // InputConnection callbacks. Consume them here only when this editor is still focused.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (hasFocus() && connection?.sendKeyEvent(event) == true) || super.dispatchKeyEvent(event)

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

internal open class RemoteInputConnection(
    private val targetView: View, private val sender: InputSender, private val unicode: Boolean,
    private val failed: () -> Unit
) : BaseInputConnection(targetView, true) {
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
        targetView.context.getSystemService(InputMethodManager::class.java)?.updateSelection(targetView, 0, 0, -1, -1)
    }

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText {
        val text = editable?.toString().orEmpty()
        return ExtractedText().apply {
            this.text = text
            startOffset = 0
            selectionStart = Selection.getSelectionStart(editable).coerceAtLeast(0)
            selectionEnd = Selection.getSelectionEnd(editable).coerceAtLeast(0)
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

    // Android 14+ can confirm a candidate by replacing a range without calling commitText.
    // This editor holds only the current composition. Never infer edits in remote text.
    protected fun replaceDraft(start: Int, end: Int, text: CharSequence): Boolean {
        val draft = editable ?: return false
        if (!active || start !in 0..draft.length || end !in 0..draft.length) return false
        return commit(draft.toString().replaceRange(minOf(start, end), maxOf(start, end), text))
    }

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
        @Suppress("DEPRECATION")
        if (event.action == KeyEvent.ACTION_MULTIPLE && event.keyCode == KeyEvent.KEYCODE_UNKNOWN) {
            return event.characters?.takeIf { it.isNotEmpty() }?.let(::commit) ?: false
        }
        if (event.action != KeyEvent.ACTION_UP && event.action != KeyEvent.ACTION_DOWN) return false
        // Leave Android navigation, system keys and hardware shortcuts to their normal handlers.
        if (event.isSystem || event.isCtrlPressed || event.isMetaPressed) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        val code = when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> return !down || deleteSurroundingText(1, 0)
            KeyEvent.KEYCODE_FORWARD_DEL -> return !down || deleteSurroundingText(0, 1)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
            KeyEvent.KEYCODE_TAB -> "Tab"
            KeyEvent.KEYCODE_DPAD_LEFT -> "ArrowLeft"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "ArrowRight"
            KeyEvent.KEYCODE_DPAD_UP -> "ArrowUp"
            KeyEvent.KEYCODE_DPAD_DOWN -> "ArrowDown"
            else -> {
                val point = event.unicodeChar
                return point > 0 && Character.isValidCodePoint(point) &&
                    (!down || commit(String(Character.toChars(point))))
            }
        }
        return !down || sender.chord(code)
    }
}

@RequiresApi(34)
private class ReplacingInputConnection(
    view: View, sender: InputSender, unicode: Boolean, failed: () -> Unit
) : RemoteInputConnection(view, sender, unicode, failed) {
    override fun replaceText(
        start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?
    ) = replaceDraft(start, end, text)
}
