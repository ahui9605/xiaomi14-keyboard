package com.kingzcheung.xime.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil.request.ImageRequest
import coil.size.Precision
import coil.request.CachePolicy
import coil.size.Scale

/**
 * 原图没有 4096px 限制，不能依赖父布局提供有界约束。
 * 按各显示区域显式指定目标尺寸，Coil 以 FIT 采样，实际解码尺寸允许略大于请求框。
 */
const val CLIPBOARD_CARD_MAX_PX = 512

/** 面板相册行的 64dp 缩略图。 */
const val CLIPBOARD_GALLERY_MAX_PX = 256

/** 候选栏图片芯片（圆角缩略图）。 */
const val CLIPBOARD_CHIP_MAX_PX = 128

/**
 * 构造剪贴板图片请求：[maxWidthPx]×[maxHeightPx] 为解码上限方框。
 *
 * 传入屏幕尺寸即"按屏幕解码"（全屏预览用，保证放大后仍清晰，同时仍有界）；
 * 传入 [CLIPBOARD_CARD_MAX_PX] / [CLIPBOARD_CHIP_MAX_PX] 即小图缩略图。
 */
@Composable
fun rememberClipboardImageRequest(
    source: Any,
    maxWidthPx: Int,
    maxHeightPx: Int = maxWidthPx,
): ImageRequest {
    val context = LocalContext.current
    return remember(source, maxWidthPx, maxHeightPx) {
        ImageRequest.Builder(context)
            .data(source)
            .diskCachePolicy(CachePolicy.DISABLED)
            .scale(Scale.FIT)
            .size(maxWidthPx, maxHeightPx)
            .precision(Precision.INEXACT)
            .build()
    }
}