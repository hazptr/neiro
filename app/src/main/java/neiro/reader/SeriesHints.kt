package neiro.reader

import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import tachiyomi.domain.manga.model.Manga

/** What a series' tags and original language say about how it's read. A guess: its pages can prove it wrong. */
class SeriesHints private constructor(
    /** Null when they don't say. */
    val isStrip: Boolean?,
    /** Which way its pages turn, when it has pages; null when unknown. */
    val direction: ReadingMode?,
) {

    companion object {
        fun of(manga: Manga): SeriesHints {
            val tags = manga.genre.orEmpty().mapTo(HashSet()) { tag -> tag.lowercase().filter(Char::isLetterOrDigit) }
            val language = manga.originalLanguage?.lowercase()?.takeWhile(Char::isLetter)?.ifEmpty { null }
                // A site that puts every kind on a series says nothing
                ?: KINDS.filterValues { names -> names.any(tags::contains) }.keys.singleOrNull()
            return SeriesHints(
                isStrip = when {
                    FOUR_PANELS.any(tags::contains) -> false
                    STRIPS.any(tags::contains) -> true
                    language == JAPANESE -> false
                    language == KOREAN || language == CHINESE -> true
                    else -> null
                },
                direction = when (language) {
                    JAPANESE -> ReadingMode.RIGHT_TO_LEFT

                    // Turned either way, by where and when it was made
                    CHINESE, null -> null

                    else -> ReadingMode.LEFT_TO_RIGHT
                },
            )
        }

        private const val JAPANESE = "ja"
        private const val KOREAN = "ko"
        private const val CHINESE = "zh"

        private val FOUR_PANELS = listOf(
            "4koma", "yonkoma", "4panel", "四コマ", "4コマ", "四格", "四格漫画", "四格漫畫", "4컷", "4컷만화", "네컷만화",
            "ёнкома", "енкома",
        )

        private val STRIPS = listOf(
            "longstrip", "webtoon", "webtoons", "웹툰", "ウェブトゥーン", "縦読み", "縦スクロール", "条漫", "條漫",
            "вебтун", "вебтуны", "เว็บตูน", "ويبتون", "ويبتونز", "tiralarga", "tiravertical",
        )

        /** What a series is called by where it's from, by language. */
        private val KINDS = mapOf(
            JAPANESE to listOf("manga", "манга", "มังงะ", "مانجا", "日漫", "日本漫画"),
            KOREAN to listOf("manhwa", "манхва", "มันฮวา", "مانهوا", "韩漫", "韓漫", "韩国", "韓國"),
            CHINESE to listOf("manhua", "маньхуа", "มันฮัว", "مانها", "国漫", "國漫", "中国漫画"),
        )
    }
}
