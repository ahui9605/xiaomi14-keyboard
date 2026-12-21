/*
 * Copyright (C) 2014 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.android.inputmethod.latin.utils;

import com.kingzcheung.xime.service.english.HeliNative;

/**
 * 改自 HeliBoard 4.2 同名类（BRO-467，2026-12-17）：保留 3 个 native 声明和 calcNormalizedScore，
 * 去掉读词典头、改名、建空词典。
 */
public final class BinaryDictionaryUtils {
    private BinaryDictionaryUtils() {
    }

    static {
        HeliNative.load();
    }

    private static native boolean createEmptyDictFileNative(String filePath, long dictVersion,
            String locale, String[] attributeKeyStringArray, String[] attributeValueStringArray);
    private static native float calcNormalizedScoreNative(int[] before, int[] after, int score);
    private static native int setCurrentTimeForTestNative(int currentTime);

    /** normalized score is >= 0, with 0 being a bad match, ~0.1 ok for autocorrect, and ~1.5 a very good match */
    public static float calcNormalizedScore(final String before, final String after,
            final int score) {
        return calcNormalizedScoreNative(before.codePoints().toArray(),
                after.codePoints().toArray(), score);
    }
}
