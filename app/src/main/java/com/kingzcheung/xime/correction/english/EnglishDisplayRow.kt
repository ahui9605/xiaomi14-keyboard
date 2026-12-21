package com.kingzcheung.xime.correction.english

enum class EnglishCellKind { ORIGINAL, CORRECTION, COMPLETION, PREDICTION }
data class EnglishPickToken(val key: QueryKey, val index: Int, val text: String, val kind: EnglishCellKind)
data class EnglishCell(val token: EnglishPickToken, val automatic: Boolean = false)
data class EnglishDisplayRow(val key: QueryKey, val cells: List<EnglishCell>) {
    fun accepts(token: EnglishPickToken) = token.key == key && cells.getOrNull(token.index)?.token == token

    companion object {
        fun create(key: QueryKey, result: ResultEn?, legacy: List<String> = emptyList()): EnglishDisplayRow {
            val cells = mutableListOf<EnglishCell>()
            fun add(text: String, kind: EnglishCellKind, auto: Boolean = false) {
                if (text.isEmpty() || cells.any { it.token.text == text }) return
                cells += EnglishCell(EnglishPickToken(key, cells.size, text, kind), auto)
            }
            add(key.raw, EnglishCellKind.ORIGINAL)
            if (result?.decision == Decision.AUTO) result.autoText?.let { add(it, EnglishCellKind.CORRECTION, true) }
            result?.corrections?.forEach { add(it.text, EnglishCellKind.CORRECTION) }
            result?.completions?.forEach { add(it.text, EnglishCellKind.COMPLETION) }
            legacy.filter { it.isEnglishWord() }.forEach { add(it, EnglishCellKind.COMPLETION) }
            return EnglishDisplayRow(key, cells)
        }
    }
}
