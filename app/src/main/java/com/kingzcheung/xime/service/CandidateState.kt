package com.kingzcheung.xime.service

import com.kingzcheung.xime.association.AssociationOrigin
import com.kingzcheung.xime.rime.RimeCandidate

data class CandidateState(
    val candidates: List<String> = emptyList(),
    val candidateComments: List<String> = emptyList(),
    val inputText: String = "",
    val preeditText: String = "",
    val isComposing: Boolean = false,
    val hasNextPage: Boolean = false,
    val hasPrevPage: Boolean = false,
    val associationCandidates: List<String> = emptyList(),
    val pendingEnglishText: String = "",
    val englishRow: com.kingzcheung.xime.correction.english.EnglishDisplayRow? = null,
    val isShowingRecentClipboard: Boolean = false,
    /** 当前宿主是否支持英文候选的"回删替换"（终端等受限宿主为 false，不展示英文候选）。 */
    val englishReplaceSupported: Boolean = true,
    /** 候选词变换映射（插件 candidate_transform 能力）：与 [candidates] 平行；
     *  空列表 = 纯引擎语义（显示 index 即引擎 index）。见 CandidateAction。 */
    val candidateActions: List<CandidateAction> = emptyList(),
    /** 跨页全量候选（仅候选展开态时由服务层填充，供本地分页与单字筛选）。
     *  空列表 = 未填充或引擎无候选。全局索引用于 selectCandidateByGlobalIndex。 */
    val expandedCandidates: List<RimeCandidate> = emptyList(),
    /** 与 [expandedCandidates] 平行的上屏动作（引擎引用 / 外部纠错候选）。空 = 纯引擎语义。 */
    val expandedActions: List<CandidateAction> = emptyList(),
    /** 编码显示串中的光标偏移（字符，-1 = 末尾/非编辑态）。
     *  全键盘组合态滑动编辑时由服务层从 editingCaretPos 映射（快照比对自愈），供气泡竖线与输入框光标。 */
    val preeditCaretPos: Int = -1,
    /** 滑动解码进行中（抬手结果确定前为 true）：候选栏底部显示滚动 loading 条。 */
    val isGlideDecoding: Boolean = false,
    /** 拼音编码正显示在输入框里（行内 composing，BRO-518）：为 true 时候选栏不画编码气泡。 */
    val preeditInInputBox: Boolean = false,
    val associationOrigin: AssociationOrigin = AssociationOrigin.NONE,
    val associationBatchId: Long = 0L,
    /** T9 displays letters in inputText while Rime keeps the raw code. */
    val t9RawInput: String? = null,
)

/**
 * 撤掉联想候选（其余状态原样保留）。
 *
 * 上屏时算出的联想针对的是"刚上屏那个词之后"，光标一移动就不代表当前位置——继续
 * 挂着是错误信息。空列表时返回自身，避免无意义的状态写入触发重组。
 */
internal fun CandidateState.withoutAssociations(): CandidateState =
    if (associationCandidates.isEmpty() && !associationOrigin.personal) this else copy(
        associationCandidates = emptyList(), associationOrigin = AssociationOrigin.NONE, associationBatchId = 0L,
    )
