package com.kingzcheung.xime.association

/**
 * 联想模型的编码约定：v1 系模型训练时序列前置 [BOS]，v2 起训练语料是连续 token 流，
 * 模型侧明确要求不加。加错会让候选整体跑偏（喂进没训练过的 embedding）。
 *
 * 模型 id 就是模型目录名（filesDir/models/<id>/），所以由加载路径反查即可。
 */
internal object PredictionModelProfile {

    /** 训练时前置 [BOS] 的模型：small/base 及本分支自训的历史模型。 */
    private val BOS_PREFIX_MODELS = setOf(
        "predictive-text-small",
        "predictive-text-base",
        "ximegboard-prediction",
    )

    /** 模型 id 未知（如用户自打包的模型）时按新约定处理：不前置 [BOS]。 */
    fun prefixesBos(modelId: String?): Boolean = modelId?.trim().orEmpty() in BOS_PREFIX_MODELS
}
