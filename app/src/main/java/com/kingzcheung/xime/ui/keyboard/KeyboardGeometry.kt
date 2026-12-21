package com.kingzcheung.xime.ui.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

/**
 * 主键盘的实测几何，供候选展开页复用。
 *
 * 目前只有一项：退格键的窗口矩形。展开页要把删除键摆到和主键盘退格键同一个位置，
 * 而各布局行数不同（26 键退格在第 3 行共 4 行，14/17/18 键在最底行），
 * 按权重推算容易差几个 dp，直接采用键盘渲染时的实测值最准。
 *
 * 同一时刻只有一块键盘在显示，所以用单例保存最后一次测量结果即可。
 */
internal object KeyboardGeometry {
    var deleteKeyBoundsPx: Rect? by mutableStateOf(null)
}
