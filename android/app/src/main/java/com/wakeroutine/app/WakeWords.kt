package com.wakeroutine.app

/**
 * A wake phrase the user can choose. Each option has its own pre-encoded keyword asset,
 * so a listening session loads exactly one phrase instead of appending to a shared list.
 */
data class WakeWordOption(
    val id: String,
    val phrase: String,
    val keywordAsset: String,
) {
    /** Two short lines keep the centre of the signal dial readable for four-character phrases. */
    val dialLines: List<String>
        get() = phrase.chunked(2)
}

object WakeWordCatalog {
    val options: List<WakeWordOption> = listOf(
        WakeWordOption(
            id = "doubao_doubao",
            phrase = "豆包豆包",
            keywordAsset = "kws/keywords.txt",
        ),
        WakeWordOption(
            id = "xiaoai_tongxue",
            phrase = "小爱同学",
            keywordAsset = "kws/keywords_xiaoai_tongxue.txt",
        ),
        WakeWordOption(
            id = "xiaoyi_xiaoyi",
            phrase = "小艺小艺",
            keywordAsset = "kws/keywords_xiaoyi_xiaoyi.txt",
        ),
        WakeWordOption(
            id = "xiaodu_xiaodu",
            phrase = "小度小度",
            keywordAsset = "kws/keywords_xiaodu_xiaodu.txt",
        ),
        WakeWordOption(
            id = "xiaobu_xiaobu",
            phrase = "小布小布",
            keywordAsset = "kws/keywords_xiaobu_xiaobu.txt",
        ),
    )

    val default: WakeWordOption = options.first()

    /** Returns the persisted option, or the original 豆包豆包 phrase for a missing/unknown id. */
    fun find(id: String?): WakeWordOption =
        options.firstOrNull { it.id == id } ?: default
}
