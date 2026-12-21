package com.kingzcheung.xime.clipboard

import java.util.Locale

internal fun normalizeMime(raw: String?): String? {
    val mime = raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    return when (mime) {
        null, "" -> null
        "image/jpg" -> "image/jpeg"
        "image/x-ms-bmp" -> "image/bmp"
        "image/heif" -> "image/heic"
        else -> mime
    }
}

private val concreteImage = Regex("image/[a-z0-9!#$&^_.+-]+")
private val staticFormats = setOf("image/jpeg", "image/png", "image/webp", "image/bmp", "image/heic", "image/avif")

internal fun supportsMimeType(declaredMimeTypes: Array<String>?, actualMime: String?): Boolean {
    val actual = normalizeMime(actualMime)?.takeIf(concreteImage::matches) ?: return false
    // 对具体图片类型，等价于 ClipDescription.compareMimeTypes(actual, declared)。
    return declaredMimeTypes?.any {
        when (normalizeMime(it)) {
            "*/*", "image/*", actual -> true
            else -> false
        }
    } == true
}

internal fun chooseTranscodeTarget(declaredMimeTypes: Array<String>?, actualMime: String?): String? {
    val actual = normalizeMime(actualMime)
    if (declaredMimeTypes.isNullOrEmpty() || actual !in staticFormats ||
        supportsMimeType(declaredMimeTypes, actual)
    ) return null
    return when {
        supportsMimeType(declaredMimeTypes, "image/png") -> "image/png"
        supportsMimeType(declaredMimeTypes, "image/jpeg") -> "image/jpeg"
        else -> null
    }
}
