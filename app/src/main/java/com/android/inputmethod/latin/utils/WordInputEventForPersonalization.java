/*
 * Copyright (C) 2014 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.android.inputmethod.latin.utils;

/**
 * 改自 HeliBoard 4.2 同名类（BRO-467，2026-12-17）：只为 JNI 注册时能找到类型，字段名照抄；
 * 不启用个性化，不调用 updateEntriesForInputEventsNative。
 */
public final class WordInputEventForPersonalization {
    public final int[] mTargetWord;
    public final int mPrevWordsCount;
    public final int[][] mPrevWordArray = new int[3][];
    public final boolean[] mIsPrevWordBeginningOfSentenceArray = new boolean[3];
    // Time stamp in seconds.
    public final int mTimestamp;

    public WordInputEventForPersonalization(final int[] targetWord, final int timestamp) {
        mTargetWord = targetWord;
        mPrevWordsCount = 0;
        mTimestamp = timestamp;
    }
}
