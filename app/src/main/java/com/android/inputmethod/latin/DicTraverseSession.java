/*
 * Copyright (C) 2012 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.android.inputmethod.latin;

import com.kingzcheung.xime.service.english.HeliNative;

import java.util.Locale;

/**
 * 改自 HeliBoard 4.2 同名类（BRO-467，2026-12-17）：静态块换成 HeliNative.load()；
 * NativeSuggestOptions 换成 int[5]（内容一样）。
 */
public final class DicTraverseSession {
    static {
        HeliNative.load();
    }
    // Must be equal to MAX_RESULTS in native/jni/src/defines.h
    private static final int MAX_RESULTS = 18;
    public final int[] mInputCodePoints =
            new int[BinaryDictionary.DICTIONARY_MAX_WORD_LENGTH];
    public final int[][] mPrevWordCodePointArrays =
            new int[BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM][];
    public final boolean[] mIsBeginningOfSentenceArray =
            new boolean[BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM];
    public final int[] mOutputSuggestionCount = new int[1];
    public final int[] mOutputCodePoints =
            new int[BinaryDictionary.DICTIONARY_MAX_WORD_LENGTH * MAX_RESULTS];
    public final int[] mSpaceIndices = new int[MAX_RESULTS];
    public final int[] mOutputScores = new int[MAX_RESULTS];
    public final int[] mOutputTypes = new int[MAX_RESULTS];
    // Only one result is ever used
    public final int[] mOutputAutoCommitFirstWordConfidence = new int[1];
    public final float[] mInputOutputWeightOfLangModelVsSpatialModel = new float[1];

    /** 对应 HeliBoard NativeSuggestOptions 的 5 个整数选项 */
    public final int[] mNativeSuggestOptions = new int[5];

    private static native long setDicTraverseSessionNative(String locale, long dictSize);
    private static native void initDicTraverseSessionNative(long nativeDicTraverseSession,
            long dictionary, int[] previousWord, int previousWordLength);
    private static native void releaseDicTraverseSessionNative(long nativeDicTraverseSession);

    private long mNativeDicTraverseSession;

    public DicTraverseSession(Locale locale, long dictionary, long dictSize) {
        mNativeDicTraverseSession = setDicTraverseSessionNative(
                locale != null ? locale.toString() : "", dictSize);
        initDicTraverseSessionNative(mNativeDicTraverseSession, dictionary, null, 0);
    }

    public long getSession() {
        return mNativeDicTraverseSession;
    }

    public void close() {
        if (mNativeDicTraverseSession != 0) {
            releaseDicTraverseSessionNative(mNativeDicTraverseSession);
            mNativeDicTraverseSession = 0;
        }
    }
}
