/*
 * Copyright (C) 2008 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.android.inputmethod.latin;

import com.kingzcheung.xime.service.english.HeliNative;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

/**
 * 改自 HeliBoard 4.2 同名类（BRO-467，2026-12-17）。
 * native 声明逐字保留（类名、方法名、签名须和 libjni_latinime.so 的 RegisterNatives 表一致，
 * 少一个 JNI_OnLoad 就失败）；Java 部分裁成只读查询：打开、格式版本、查词频、词属性、
 * 非滑行查建议、重建遍历和释放。去掉 Dictionary 父类、可写词典、个性化和多会话表。
 * 前缀查询用 {@link #mSession}，可接续；空输入预测每次用独立的新会话，查完即释放（方案 §7.1）。
 * 不是线程安全的：调用方须在同一个串行执行器上使用。
 */
public final class BinaryDictionary {
    public static final int DICTIONARY_MAX_WORD_LENGTH = 48;
    public static final int MAX_PREV_WORD_COUNT_FOR_N_GRAM = 3;
    public static final int NOT_A_PROBABILITY = -1;
    /** 与 HeliBoard Dictionary.NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL 相同 */
    public static final float NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL = -1.0f;

    // 照 4.2：getWordPropertyNative 输出的标志位和概率信息格式
    private static final int FORMAT_WORD_PROPERTY_OUTPUT_FLAG_COUNT = 5;
    private static final int FORMAT_WORD_PROPERTY_IS_NOT_A_WORD_INDEX = 0;
    private static final int FORMAT_WORD_PROPERTY_IS_POSSIBLY_OFFENSIVE_INDEX = 1;
    private static final int FORMAT_WORD_PROPERTY_OUTPUT_PROBABILITY_INFO_COUNT = 4;
    private static final int FORMAT_WORD_PROPERTY_PROBABILITY_INDEX = 0;

    /** 词属性核实结果：查不到、有效真词、标成 not_a_word、属性读不出来。 */
    public static final int WORD_ABSENT = 0;
    public static final int WORD_VALID = 1;
    public static final int WORD_NOT_A_WORD = 2;
    public static final int WORD_UNKNOWN = 3;

    private long mNativeDict;
    private final long mDictSize;
    private final Locale mLocale;
    private final boolean mUseFullEditDistance;
    private DicTraverseSession mSession;

    static {
        HeliNative.load();
    }

    public BinaryDictionary(final String filename, final long offset, final long length,
            final boolean useFullEditDistance, final Locale locale, final boolean isUpdatable) {
        mDictSize = length;
        mLocale = locale;
        mUseFullEditDistance = useFullEditDistance;
        mNativeDict = openNative(filename, offset, length, isUpdatable);
    }

    // ---- 以下 native 声明照抄 HeliBoard 4.2，一个都不能少（RegisterNatives 按整张表注册） ----
    private static native long openNative(String sourceDir, long dictOffset, long dictSize,
            boolean isUpdatable);
    private static native long createOnMemoryNative(long formatVersion,
            String locale, String[] attributeKeyStringArray, String[] attributeValueStringArray);
    private static native void getHeaderInfoNative(long dict, int[] outHeaderSize,
            int[] outFormatVersion, ArrayList<int[]> outAttributeKeys,
            ArrayList<int[]> outAttributeValues);
    private static native boolean flushNative(long dict, String filePath);
    private static native boolean needsToRunGCNative(long dict, boolean mindsBlockByGC);
    private static native boolean flushWithGCNative(long dict, String filePath);
    private static native void closeNative(long dict);
    private static native int getFormatVersionNative(long dict);
    private static native int getProbabilityNative(long dict, int[] word);
    private static native int getMaxProbabilityOfExactMatchesNative(long dict, int[] word);
    private static native int getNgramProbabilityNative(long dict, int[][] prevWordCodePointArrays,
            boolean[] isBeginningOfSentenceArray, int[] word);
    private static native void getWordPropertyNative(long dict, int[] word,
            boolean isBeginningOfSentence, int[] outCodePoints, boolean[] outFlags,
            int[] outProbabilityInfo, ArrayList<int[][]> outNgramPrevWordsArray,
            ArrayList<boolean[]> outNgramPrevWordIsBeginningOfSentenceArray,
            ArrayList<int[]> outNgramTargets, ArrayList<int[]> outNgramProbabilityInfo,
            ArrayList<int[]> outShortcutTargets, ArrayList<Integer> outShortcutProbabilities);
    private static native int getNextWordNative(long dict, int token, int[] outCodePoints,
            boolean[] outIsBeginningOfSentence);
    private static native void getSuggestionsNative(long dict, long proximityInfo,
            long traverseSession, int[] xCoordinates, int[] yCoordinates, int[] times,
            int[] pointerIds, int[] inputCodePoints, int inputSize, int[] suggestOptions,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray,
            int prevWordCount, int[] outputSuggestionCount, int[] outputCodePoints,
            int[] outputScores, int[] outputIndices, int[] outputTypes,
            int[] outputAutoCommitFirstWordConfidence,
            float[] inOutWeightOfLangModelVsSpatialModel);
    private static native boolean addUnigramEntryNative(long dict, int[] word, int probability,
            int[] shortcutTarget, int shortcutProbability, boolean isBeginningOfSentence,
            boolean isNotAWord, boolean isPossiblyOffensive, int timestamp);
    private static native boolean removeUnigramEntryNative(long dict, int[] word);
    private static native boolean addNgramEntryNative(long dict,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray,
            int[] word, int probability, int timestamp);
    private static native boolean removeNgramEntryNative(long dict,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray, int[] word);
    private static native boolean updateEntriesForWordWithNgramContextNative(long dict,
            int[][] prevWordCodePointArrays, boolean[] isBeginningOfSentenceArray,
            int[] word, boolean isValidWord, int count, int timestamp);
    private static native int updateEntriesForInputEventsNative(long dict,
            com.android.inputmethod.latin.utils.WordInputEventForPersonalization[] inputEvents,
            int startIndex);
    private static native String getPropertyNative(long dict, String query);
    private static native boolean isCorruptedNative(long dict);
    private static native boolean migrateNative(long dict, String dictFilePath,
            long newFormatVersion);

    public boolean isValidDictionary() {
        return mNativeDict != 0;
    }

    public int getFormatVersion() {
        return getFormatVersionNative(mNativeDict);
    }

    public boolean isCorrupted() {
        return isValidDictionary() && isCorruptedNative(mNativeDict);
    }

    /** 照 4.2 getHeader：把头部属性读成「键=值」两列，给加载器核对 locale、version 等。 */
    public ArrayList<String[]> getHeaderAttributes() {
        final ArrayList<String[]> out = new ArrayList<>();
        if (!isValidDictionary()) return out;
        final int[] outHeaderSize = new int[1];
        final int[] outFormatVersion = new int[1];
        final ArrayList<int[]> keys = new ArrayList<>();
        final ArrayList<int[]> values = new ArrayList<>();
        getHeaderInfoNative(mNativeDict, outHeaderSize, outFormatVersion, keys, values);
        for (int i = 0; i < keys.size() && i < values.size(); i++) {
            out.add(new String[] { fromNullTerminated(keys.get(i)), fromNullTerminated(values.get(i)) });
        }
        return out;
    }

    private static String fromNullTerminated(final int[] cps) {
        int len = 0;
        while (len < cps.length && cps[len] != 0) len++;
        return new String(cps, 0, len);
    }

    public int getFrequency(final String word) {
        if (word == null || word.isEmpty() || !isValidDictionary()) return NOT_A_PROBABILITY;
        return getProbabilityNative(mNativeDict, word.codePoints().toArray());
    }

    /**
     * 按原形核实是不是真词（方案 §2 第 3 步）：词频非负再看原生词属性，
     * 标成 not_a_word 的纠错入口不算真词；属性读出来对不上原词时报 UNKNOWN。
     */
    public int checkWord(final String word) {
        return checkWord(word, false);
    }

    public boolean isSafePrediction(final String word) {
        return checkWord(word, true) == WORD_VALID;
    }

    private int checkWord(final String word, final boolean filterOffensive) {
        if (word == null || word.isEmpty() || !isValidDictionary()) return WORD_UNKNOWN;
        final int[] codePoints = word.codePoints().toArray();
        if (codePoints.length >= DICTIONARY_MAX_WORD_LENGTH) return WORD_UNKNOWN;
        final int probability = getProbabilityNative(mNativeDict, codePoints);
        if (probability == NOT_A_PROBABILITY) return WORD_ABSENT;
        final int[] outCodePoints = new int[DICTIONARY_MAX_WORD_LENGTH];
        final boolean[] outFlags = new boolean[FORMAT_WORD_PROPERTY_OUTPUT_FLAG_COUNT];
        final int[] outProbabilityInfo = new int[FORMAT_WORD_PROPERTY_OUTPUT_PROBABILITY_INFO_COUNT];
        Arrays.fill(outProbabilityInfo, NOT_A_PROBABILITY);
        getWordPropertyNative(mNativeDict, codePoints, false, outCodePoints, outFlags,
                outProbabilityInfo, new ArrayList<int[][]>(), new ArrayList<boolean[]>(),
                new ArrayList<int[]>(), new ArrayList<int[]>(), new ArrayList<int[]>(),
                new ArrayList<Integer>());
        if (!Arrays.equals(Arrays.copyOf(outCodePoints, codePoints.length), codePoints)
                || (codePoints.length < outCodePoints.length && outCodePoints[codePoints.length] != 0)
                || outProbabilityInfo[FORMAT_WORD_PROPERTY_PROBABILITY_INDEX] < 0) {
            return WORD_UNKNOWN;
        }
        if (filterOffensive && outFlags[FORMAT_WORD_PROPERTY_IS_POSSIBLY_OFFENSIVE_INDEX]) return WORD_NOT_A_WORD;
        return outFlags[FORMAT_WORD_PROPERTY_IS_NOT_A_WORD_INDEX] ? WORD_NOT_A_WORD : WORD_VALID;
    }

    /** 一条原始建议：native 输出的词、分数、种类和标志、拆词位置（-1 表示没拆）。 */
    public static final class RawSuggestion {
        public final String mWord;
        public final int mScore;
        public final int mKindAndFlags;
        public final int mIndexOfTouchPointOfSecondWord;

        RawSuggestion(final String word, final int score, final int kindAndFlags,
                final int indexOfSecondWord) {
            mWord = word;
            mScore = score;
            mKindAndFlags = kindAndFlags;
            mIndexOfTouchPointOfSecondWord = indexOfSecondWord;
        }
    }

    /**
     * 照 4.2 BinaryDictionary#getSuggestions 的非滑行分支查当前前缀，用可接续的前缀遍历会话。
     * prevWords / isBos 照 NgramContext#outputToArray 填好三个槽，prevWordCount 只传 1（§2.1）。
     * times 全 0、pointerIds 全 0，weightForLocale 固定 1。
     */
    public ArrayList<RawSuggestion> getSuggestions(final long proximityInfoHandle,
            final int[] xs, final int[] ys, final int[] codePoints, final int inputSize,
            final int[][] prevWords, final boolean[] isBos, final int prevWordCount,
            final boolean blockOffensive) {
        if (!isValidDictionary()) return null;
        if (mSession == null) {
            mSession = new DicTraverseSession(mLocale, mNativeDict, mDictSize);
        }
        return run(mSession, proximityInfoHandle, xs, ys, codePoints, inputSize,
                prevWords, isBos, prevWordCount, blockOffensive);
    }

    /** 空输入预测：同一上文，单独开一个新会话，查完复制结果并释放，不碰前缀遍历。 */
    public ArrayList<RawSuggestion> getEmptyInputSuggestions(final long proximityInfoHandle,
            final int[][] prevWords, final boolean[] isBos, final int prevWordCount,
            final boolean blockOffensive) {
        if (!isValidDictionary()) return null;
        final DicTraverseSession session = new DicTraverseSession(mLocale, mNativeDict, mDictSize);
        try {
            return run(session, proximityInfoHandle, new int[0], new int[0], new int[0], 0,
                    prevWords, isBos, prevWordCount, blockOffensive);
        } finally {
            session.close();
        }
    }

    /** 方案 §7.1：作废续搜资格。关闭并置空前缀遍历会话，保留只读词典，下次查词新建。 */
    public void resetTraversal() {
        if (mSession != null) {
            mSession.close();
            mSession = null;
        }
    }

    private ArrayList<RawSuggestion> run(final DicTraverseSession session,
            final long proximityInfoHandle, final int[] xs, final int[] ys,
            final int[] codePoints, final int inputSize, final int[][] prevWords,
            final boolean[] isBos, final int prevWordCount, final boolean blockOffensive) {
        Arrays.fill(session.mInputCodePoints, -1 /* Constants.NOT_A_CODE */);
        System.arraycopy(codePoints, 0, session.mInputCodePoints, 0, inputSize);
        for (int i = 0; i < MAX_PREV_WORD_COUNT_FOR_N_GRAM; i++) {
            session.mPrevWordCodePointArrays[i] = i < prevWords.length ? prevWords[i] : new int[0];
            session.mIsBeginningOfSentenceArray[i] = i < isBos.length && isBos[i];
        }
        final int[] options = session.mNativeSuggestOptions;
        options[0] = 0; // IS_GESTURE
        options[1] = mUseFullEditDistance ? 1 : 0; // USE_FULL_EDIT_DISTANCE
        options[2] = blockOffensive ? 1 : 0; // BLOCK_OFFENSIVE_WORDS
        options[3] = 0; // SPACE_AWARE_GESTURE_ENABLED（只管滑行）
        options[4] = 1000; // WEIGHT_FOR_LOCALE_IN_THOUSANDS = 1.0
        session.mInputOutputWeightOfLangModelVsSpatialModel[0] =
                NOT_A_WEIGHT_OF_LANG_MODEL_VS_SPATIAL_MODEL;
        Arrays.fill(session.mOutputCodePoints, 0);
        session.mOutputSuggestionCount[0] = 0;
        final int n = Math.max(inputSize, 1);
        getSuggestionsNative(mNativeDict, proximityInfoHandle, session.getSession(),
                Arrays.copyOf(xs, n), Arrays.copyOf(ys, n), new int[n], new int[n],
                session.mInputCodePoints, inputSize, options,
                session.mPrevWordCodePointArrays, session.mIsBeginningOfSentenceArray,
                prevWordCount, session.mOutputSuggestionCount, session.mOutputCodePoints,
                session.mOutputScores, session.mSpaceIndices, session.mOutputTypes,
                session.mOutputAutoCommitFirstWordConfidence,
                session.mInputOutputWeightOfLangModelVsSpatialModel);
        final int count = Math.min(session.mOutputSuggestionCount[0], session.mOutputScores.length);
        final ArrayList<RawSuggestion> out = new ArrayList<>();
        for (int j = 0; j < count; ++j) {
            final int start = j * DICTIONARY_MAX_WORD_LENGTH;
            int len = 0;
            while (len < DICTIONARY_MAX_WORD_LENGTH
                    && session.mOutputCodePoints[start + len] != 0) {
                ++len;
            }
            if (len > 0) {
                out.add(new RawSuggestion(new String(session.mOutputCodePoints, start, len),
                        session.mOutputScores[j], session.mOutputTypes[j],
                        session.mSpaceIndices[j]));
            }
        }
        return out;
    }

    public void close() {
        resetTraversal();
        if (mNativeDict != 0) {
            closeNative(mNativeDict);
            mNativeDict = 0;
        }
    }
}
