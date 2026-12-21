/*
 * Copyright (C) 2011 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package com.android.inputmethod.keyboard;

import com.kingzcheung.xime.service.english.HeliNative;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 改自 HeliBoard 4.2 同名类（BRO-467，2026-12-17）：native 声明照抄；邻键网格和
 * createNativeProximityInfo 的算法照抄，Key / TouchPositionCorrection 换成 SimpleKey 和两个 float 数组，
 * 用 Xime 实测的键矩形构建。
 */
public class ProximityInfo {
    // Must be equal to MAX_PROXIMITY_CHARS_SIZE in native/jni/src/defines.h
    public static final int MAX_PROXIMITY_CHARS_SIZE = 16;
    /** Number of key widths from current touch point to search for nearest keys. */
    private static final float SEARCH_DISTANCE = 1.2f;
    private static final float DEFAULT_TOUCH_POSITION_CORRECTION_RADIUS = 0.15f;
    private static final int CODE_SPACE = ' ';
    private static final int NOT_A_CODE = -1;

    /** 一个键：可见矩形（x, y, width, height）+ 命中区（含键间空隙），坐标以键盘左上角为原点。 */
    public static final class SimpleKey {
        public final int mCode;
        public final int mX, mY, mWidth, mHeight;
        public final int mHitLeft, mHitTop, mHitRight, mHitBottom;

        public SimpleKey(int code, int x, int y, int width, int height,
                int hitLeft, int hitTop, int hitRight, int hitBottom) {
            mCode = code;
            mX = x;
            mY = y;
            mWidth = width;
            mHeight = height;
            mHitLeft = hitLeft;
            mHitTop = hitTop;
            mHitRight = hitRight;
            mHitBottom = hitBottom;
        }

        int squaredDistanceToEdge(final int x, final int y) {
            final int left = mX;
            final int right = left + mWidth;
            final int top = mY;
            final int bottom = top + mHeight;
            final int edgeX = x < left ? left : Math.min(x, right);
            final int edgeY = y < top ? top : Math.min(y, bottom);
            final int dx = x - edgeX;
            final int dy = y - edgeY;
            return dx * dx + dy * dy;
        }
    }

    private final int mGridWidth;
    private final int mGridHeight;
    private final int mGridSize;
    private final int mCellWidth;
    private final int mCellHeight;
    private final int mKeyboardMinWidth;
    private final int mKeyboardHeight;
    private final int mMostCommonKeyWidth;
    private final int mMostCommonKeyHeight;
    private final List<SimpleKey> mSortedKeys;
    private final List<SimpleKey>[] mGridNeighbors;
    private long mNativeProximityInfo;

    static {
        HeliNative.load();
    }

    private static native long setProximityInfoNative(int displayWidth, int displayHeight,
            int gridWidth, int gridHeight, int mostCommonKeyWidth, int mostCommonKeyHeight,
            int[] proximityCharsArray, int keyCount, int[] keyXCoordinates, int[] keyYCoordinates,
            int[] keyWidths, int[] keyHeights, int[] keyCharCodes, float[] sweetSpotCenterXs,
            float[] sweetSpotCenterYs, float[] sweetSpotRadii);

    private static native void releaseProximityInfoNative(long nativeProximityInfo);

    /**
     * @param correctionYs / correctionRadii HeliBoard touch_position_correction_data_holo 的每行 Y、半径
     *                     （X 在 HeliBoard 里已作废，恒为 0）；传 null 表示不做触点校正。
     */
    @SuppressWarnings("unchecked")
    public ProximityInfo(final int gridWidth, final int gridHeight, final int minWidth,
            final int height, final int mostCommonKeyWidth, final int mostCommonKeyHeight,
            final List<SimpleKey> sortedKeys, final float[] correctionYs,
            final float[] correctionRadii) {
        mGridWidth = gridWidth;
        mGridHeight = gridHeight;
        mGridSize = mGridWidth * mGridHeight;
        mCellWidth = (minWidth + mGridWidth - 1) / mGridWidth;
        mCellHeight = (height + mGridHeight - 1) / mGridHeight;
        mKeyboardMinWidth = minWidth;
        mKeyboardHeight = height;
        mMostCommonKeyHeight = mostCommonKeyHeight;
        mMostCommonKeyWidth = mostCommonKeyWidth;
        mSortedKeys = sortedKeys;
        mGridNeighbors = new List[mGridSize];
        computeNearestNeighbors();
        mNativeProximityInfo = createNativeProximityInfo(correctionYs, correctionRadii);
    }

    private static boolean needsProximityInfo(final SimpleKey key) {
        // Don't include special keys into ProximityInfo.
        return key.mCode >= CODE_SPACE;
    }

    private long createNativeProximityInfo(final float[] correctionYs,
            final float[] correctionRadii) {
        final int[] proximityCharsArray = new int[mGridSize * MAX_PROXIMITY_CHARS_SIZE];
        Arrays.fill(proximityCharsArray, NOT_A_CODE);
        for (int i = 0; i < mGridSize; ++i) {
            final List<SimpleKey> neighborKeys = mGridNeighbors[i];
            int infoIndex = i * MAX_PROXIMITY_CHARS_SIZE;
            for (final SimpleKey neighborKey : neighborKeys) {
                if (!needsProximityInfo(neighborKey)) continue;
                proximityCharsArray[infoIndex] = neighborKey.mCode;
                infoIndex++;
            }
        }
        int keyCount = 0;
        for (final SimpleKey k : mSortedKeys) if (needsProximityInfo(k)) keyCount++;
        final int[] keyXCoordinates = new int[keyCount];
        final int[] keyYCoordinates = new int[keyCount];
        final int[] keyWidths = new int[keyCount];
        final int[] keyHeights = new int[keyCount];
        final int[] keyCharCodes = new int[keyCount];
        float[] sweetSpotCenterXs = null;
        float[] sweetSpotCenterYs = null;
        float[] sweetSpotRadii = null;
        int infoIndex = 0;
        for (final SimpleKey key : mSortedKeys) {
            if (!needsProximityInfo(key)) continue;
            keyXCoordinates[infoIndex] = key.mX;
            keyYCoordinates[infoIndex] = key.mY;
            keyWidths[infoIndex] = key.mWidth;
            keyHeights[infoIndex] = key.mHeight;
            keyCharCodes[infoIndex] = key.mCode;
            infoIndex++;
        }
        if (correctionYs != null) {
            sweetSpotCenterXs = new float[keyCount];
            sweetSpotCenterYs = new float[keyCount];
            sweetSpotRadii = new float[keyCount];
            final int rows = correctionRadii.length;
            final float defaultRadius = DEFAULT_TOUCH_POSITION_CORRECTION_RADIUS
                    * (float) Math.hypot(mMostCommonKeyWidth, mMostCommonKeyHeight);
            infoIndex = 0;
            for (final SimpleKey key : mSortedKeys) {
                if (!needsProximityInfo(key)) continue;
                final int hitW = key.mHitRight - key.mHitLeft;
                final int hitH = key.mHitBottom - key.mHitTop;
                sweetSpotCenterXs[infoIndex] = (key.mHitLeft + key.mHitRight) / 2f;
                sweetSpotCenterYs[infoIndex] = (key.mHitTop + key.mHitBottom) / 2f;
                sweetSpotRadii[infoIndex] = defaultRadius;
                final int row = key.mHitTop / mMostCommonKeyHeight;
                if (row < rows) {
                    final float hitBoxDiagonal = (float) Math.hypot(hitW, hitH);
                    sweetSpotCenterYs[infoIndex] += correctionYs[row] * hitH;
                    sweetSpotRadii[infoIndex] = correctionRadii[row] * hitBoxDiagonal;
                }
                infoIndex++;
            }
        }
        return setProximityInfoNative(mKeyboardMinWidth, mKeyboardHeight, mGridWidth, mGridHeight,
                mMostCommonKeyWidth, mMostCommonKeyHeight, proximityCharsArray, keyCount,
                keyXCoordinates, keyYCoordinates, keyWidths, keyHeights, keyCharCodes,
                sweetSpotCenterXs, sweetSpotCenterYs, sweetSpotRadii);
    }

    public long getNativeProximityInfo() {
        return mNativeProximityInfo;
    }

    public void release() {
        if (mNativeProximityInfo != 0) {
            releaseProximityInfoNative(mNativeProximityInfo);
            mNativeProximityInfo = 0;
        }
    }

    /** 照抄 HeliBoard：每个网格格子记下「离格子中心 1.2 个键宽以内」的键。 */
    private void computeNearestNeighbors() {
        final int keyCount = mSortedKeys.size();
        final int gridSize = mGridNeighbors.length;
        final int threshold = (int) (mMostCommonKeyWidth * SEARCH_DISTANCE);
        final int thresholdSquared = threshold * threshold;
        final int lastPixelXCoordinate = mGridWidth * mCellWidth - 1;
        final int lastPixelYCoordinate = mGridHeight * mCellHeight - 1;
        final SimpleKey[] neighborsFlatBuffer = new SimpleKey[gridSize * keyCount];
        final int[] neighborCountPerCell = new int[gridSize];
        final int halfCellWidth = mCellWidth / 2;
        final int halfCellHeight = mCellHeight / 2;
        for (final SimpleKey key : mSortedKeys) {
            final int keyX = key.mX;
            final int keyY = key.mY;
            final int topPixelWithinThreshold = keyY - threshold;
            final int yDeltaToGrid = topPixelWithinThreshold % mCellHeight;
            final int yMiddleOfTopCell = topPixelWithinThreshold - yDeltaToGrid + halfCellHeight;
            final int yStart = Math.max(halfCellHeight,
                    yMiddleOfTopCell + (yDeltaToGrid <= halfCellHeight ? 0 : mCellHeight));
            final int yEnd = Math.min(lastPixelYCoordinate, keyY + key.mHeight + threshold);

            final int leftPixelWithinThreshold = keyX - threshold;
            final int xDeltaToGrid = leftPixelWithinThreshold % mCellWidth;
            final int xMiddleOfLeftCell = leftPixelWithinThreshold - xDeltaToGrid + halfCellWidth;
            final int xStart = Math.max(halfCellWidth,
                    xMiddleOfLeftCell + (xDeltaToGrid <= halfCellWidth ? 0 : mCellWidth));
            final int xEnd = Math.min(lastPixelXCoordinate, keyX + key.mWidth + threshold);

            int baseIndexOfCurrentRow = (yStart / mCellHeight) * mGridWidth + (xStart / mCellWidth);
            for (int centerY = yStart; centerY <= yEnd; centerY += mCellHeight) {
                int index = baseIndexOfCurrentRow;
                for (int centerX = xStart; centerX <= xEnd; centerX += mCellWidth) {
                    if (key.squaredDistanceToEdge(centerX, centerY) < thresholdSquared) {
                        neighborsFlatBuffer[index * keyCount + neighborCountPerCell[index]] = key;
                        ++neighborCountPerCell[index];
                    }
                    ++index;
                }
                baseIndexOfCurrentRow += mGridWidth;
            }
        }
        for (int i = 0; i < gridSize; ++i) {
            final int indexStart = i * keyCount;
            final int indexEnd = indexStart + neighborCountPerCell[i];
            final ArrayList<SimpleKey> neighbors = new ArrayList<>(indexEnd - indexStart);
            for (int index = indexStart; index < indexEnd; index++) {
                neighbors.add(neighborsFlatBuffer[index]);
            }
            mGridNeighbors[i] = Collections.unmodifiableList(neighbors);
        }
    }
}
