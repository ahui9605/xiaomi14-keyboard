package com.kingzcheung.xime.service

import android.view.inputmethod.InputConnection

internal enum class EditorKind { HOST, QUICK_TEXT, QUICK_CODE, TOOL, EMOJI }

internal class EditorTarget(
    val session: Long,
    private val host: InputConnection?,
    val packageName: String?,
    val learning: Boolean,
    val kind: EditorKind = EditorKind.HOST,
    val instance: Any? = null,
    val focusGeneration: Long = 0L,
    val searchGeneration: Int? = null,
) {
    val connection get() = host.takeIf { kind == EditorKind.HOST }

    fun matches(
        id: Long, input: InputConnection?, pkg: String?, type: EditorKind = EditorKind.HOST,
        box: Any? = null, generation: Long = 0L, search: Int? = null,
    ) = session == id && host === input && packageName == pkg && kind == type &&
        instance === box && focusGeneration == generation && searchGeneration == search

    fun matches(other: EditorTarget) = matches(other.session, other.host, other.packageName,
        other.kind, other.instance, other.focusGeneration, other.searchGeneration)

    fun permits(current: Boolean) = learning && current && connection != null
}

internal data class PredictionAnchor(
    val batch: Long, val editor: EditorTarget, val start: Int, val end: Int, val revision: Long,
) {
    fun matches(id: Long, target: EditorTarget?, from: Int, to: Int, version: Long) =
        batch == id && editor === target && start == from && end == to && revision == version
}
