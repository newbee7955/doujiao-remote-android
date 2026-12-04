package com.doujiao.remote.input

/** Physical DOM codes supported by remote-input-helper, assuming a US keyboard layout. */
internal object KeyMapper {
    data class Stroke(val code: String, val shift: Boolean = false)

    private val keys = buildMap {
        for (letter in 'a'..'z') {
            val upper = letter.uppercaseChar()
            put(letter, Stroke("Key$upper"))
            put(upper, Stroke("Key$upper", true))
        }
        fun pair(plain: Char, shifted: Char, code: String) {
            put(plain, Stroke(code))
            put(shifted, Stroke(code, true))
        }
        for ((digit, symbol) in ")!@#$%^&*(".withIndex()) {
            pair('0' + digit, symbol, "Digit$digit")
        }
        pair('-', '_', "Minus")
        pair('=', '+', "Equal")
        pair('[', '{', "BracketLeft")
        pair(']', '}', "BracketRight")
        pair('\\', '|', "Backslash")
        pair(';', ':', "Semicolon")
        pair('\'', '"', "Quote")
        pair('`', '~', "Backquote")
        pair(',', '<', "Comma")
        pair('.', '>', "Period")
        pair('/', '?', "Slash")
        put(' ', Stroke("Space"))
        put('\t', Stroke("Tab"))
        put('\b', Stroke("Backspace"))
        put('\n', Stroke("Enter"))
        put('\r', Stroke("Enter"))
    }

    private val codes = keys.values.mapTo(mutableSetOf()) { it.code } + setOf(
        "Escape", "ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Delete", "Insert",
        "Home", "End", "PageUp", "PageDown", "CapsLock", "NumpadEnter",
        "ControlLeft", "ShiftLeft", "AltLeft", "ControlRight", "ShiftRight", "AltRight", "MetaLeft", "MetaRight"
    ) + (1..12).map { "F$it" }

    fun stroke(char: Char): Stroke? = keys[char]

    fun modifier(name: String): String? = when (name) {
        "Control", "Ctrl", "ControlLeft" -> "Control"
        "Shift", "ShiftLeft" -> "Shift"
        "Alt", "AltLeft" -> "Alt"
        "Win", "Meta", "MetaLeft" -> "Meta"
        else -> null
    }

    fun supported(code: String) = code in codes
}
