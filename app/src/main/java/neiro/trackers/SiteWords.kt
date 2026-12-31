package neiro.trackers

import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.math.roundToInt

/** Who writes and who draws, from [people] as names with their roles. The others, as translators, are left out. */
internal class Credits(people: List<Pair<String?, String?>>) {
    val authors: List<String> = people.of(WRITES)
    val artists: List<String> = people.of(DRAWS)

    private fun List<Pair<String?, String?>>.of(roles: Set<String>) = filter { (_, role) ->
        // "Story & Art (vols 1-41)"
        role.orEmpty().substringBefore('(').split('&', ',', '/').any { it.trim().lowercase() in roles }
    }.map { (name, _) -> name.orEmpty().trim() }.filter { it.isNotEmpty() }.distinct()

    private companion object {
        val WRITES = setOf("story", "author", "writer", "original story", "original creator")
        val DRAWS = setOf("art", "artist", "illustration", "illustrator", "penciller")
    }
}

/** What kind of comic a site says it is, and the language that comes from. */
internal enum class Origin(val language: String) {
    MANGA("ja"),
    MANHWA("ko"),
    MANHUA("zh"),
    ;

    companion object {
        fun of(kind: String?): Origin? = entries.find { it.name.equals(kind, ignoreCase = true) }

        /** By its country, as AniList and Comick have it. */
        fun ofCountry(code: String?): Origin? = when (code?.uppercase()) {
            "JP" -> MANGA
            "KR" -> MANHWA
            "CN", "TW", "HK" -> MANHUA
            else -> null
        }
    }
}

/** The other names of [title], each once. */
internal fun namesBeside(title: String?, names: List<Name?>): List<Name> = names.filterNotNull()
    .map { it.copy(text = it.text.trim()) }
    .filter { it.text.isNotEmpty() && it.text != title?.trim() }
    // The one with a language says more
    .sortedBy { it.language == null }
    .distinctBy { it.text }

internal fun nameOf(text: String?, language: String? = null): Name? = text?.let { Name(it, language) }

/** By the words the sites have for it. */
internal fun statusOf(word: String?): MangaStatus? = when (word?.lowercase()) {
    "ongoing", "releasing", "current", "currently_publishing" -> MangaStatus.Ongoing
    "completed", "complete", "finished", "released", "ended" -> MangaStatus.Completed
    "hiatus", "on_hiatus", "paused" -> MangaStatus.OnHiatus
    "cancelled", "discontinued", "abandoned" -> MangaStatus.Cancelled
    "upcoming", "announced", "anons", "unreleased", "not_yet_released", "not_yet_published" -> MangaStatus.Upcoming
    else -> null
}

/** Those of [publishers], as names with what they are, that brought out the original and the English one. */
internal fun publishers(publishers: List<Pair<String?, String?>>): List<Fact> = publishers.mapNotNull { (name, type) ->
    val kind = when (type) {
        "Original" -> Fact.Kind.PUBLISHER
        "English" -> Fact.Kind.LICENSEE
        else -> null
    }
    if (name == null || kind == null) null else Fact(kind, name)
}

internal fun magazines(names: List<String?>): List<Fact> = names.filterNotNull().map { Fact(Fact.Kind.MAGAZINE, it) }

/** The year [date] begins with. */
internal fun yearOf(date: String?): Int? = date?.take(4)?.toIntOrNull()?.takeIf { it > 0 }

/** [score] of 100. Sites say 0 for none. */
internal fun ratingOf(score: Double?): Int? = score?.takeIf { it > 0 }?.roundToInt()?.coerceIn(1, 100)

/** For the sites that have MyAnimeList's genres, whose only ages are these. */
internal fun ageOf(genres: List<String?>): ContentRating? = when {
    genres.any { it.equals("Hentai", ignoreCase = true) } -> ContentRating.Adults
    genres.any { it.equals("Erotica", ignoreCase = true) } -> ContentRating.Mature
    else -> null
}

/** The tag of a language by its English name. */
internal fun languageNamed(name: String?): String? = when (name) {
    "English" -> "en"
    "Japanese" -> "ja"
    "Korean" -> "ko"
    "Chinese" -> "zh"
    "French" -> "fr"
    "German" -> "de"
    "Spanish" -> "es"
    "Italian" -> "it"
    "Portuguese" -> "pt"
    "Polish" -> "pl"
    "Russian" -> "ru"
    "Turkish" -> "tr"
    "Thai" -> "th"
    "Vietnamese" -> "vi"
    "Indonesian" -> "id"
    "Arabic" -> "ar"
    "Ukrainian" -> "uk"
    "Czech" -> "cs"
    else -> null
}
