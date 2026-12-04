package com.doujiao.remote

enum class FormIssue { DEVICE, PAIRING }

fun normalizeDeviceCode(raw: String): String? =
    raw.filterNot(Char::isWhitespace).takeIf { it.matches(Regex("[0-9]{9}")) }

fun validateForm(device: String, pairing: String): FormIssue? = when {
    normalizeDeviceCode(device) == null -> FormIssue.DEVICE
    pairing.isNotBlank() && !pairing.trim().matches(Regex("[0-9]{6}")) -> FormIssue.PAIRING
    else -> null
}
