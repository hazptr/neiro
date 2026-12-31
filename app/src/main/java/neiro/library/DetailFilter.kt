package neiro.library

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import neiro.data.db.NeiroDb
import neiro.details.SeriesDetails
import neiro.details.SeriesEditStore
import neiro.preview.languageTag
import neiro.preview.shown
import neiro.preview.shownRating
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.data.MangaRatingColumnAdapter
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga

/** The library's filters by what is said of a series: the ages it is for and the language it was first in. */
@Inject
@SingleIn(AppScope::class)
class DetailFilter(preferenceStore: PreferenceStore, private val db: NeiroDb, private val edits: SeriesEditStore) {

    /** The values filtered by, each as [Value.key] after a `+` or, left out, a `-`. */
    private val chosen: Preference<Set<String>> = preferenceStore.getStringSet("pref_neiro_filter_details")

    val rules: Flow<Rules> = chosen.changes().map(::Rules)

    /** One value a series can have. */
    sealed interface Value {
        val key: String

        data class Ages(val rating: ContentRating) : Value {
            override val key = "$AGES${rating.code}"
        }

        /** Without script and region, in which translations of one original differ. */
        data class Language(val tag: String) : Value {
            override val key = "$LANGUAGE$tag"
        }

        companion object {
            private const val AGES = "ages/"
            private const val LANGUAGE = "language/"

            fun of(key: String): Value? = when {
                key.startsWith(AGES) -> key.removePrefix(AGES).toIntOrNull()?.let(ContentRating::fromCode)?.let(::Ages)
                key.startsWith(LANGUAGE) -> Language(key.removePrefix(LANGUAGE))
                else -> null
            }

            fun of(rating: ContentRating?, originalLanguage: String?): List<Value> = listOfNotNull(
                rating?.let(::Ages),
                languageTag(originalLanguage)?.let { Language(it.substringBefore('-').lowercase()) },
            )
        }
    }

    /** The filters as set. */
    data class Rules(private val chosen: Set<String> = emptySet()) {
        val states: Map<Value, TriState> = chosen.mapNotNull { entry ->
            val state = if (entry.startsWith('-')) TriState.ENABLED_NOT else TriState.ENABLED_IS
            Value.of(entry.drop(1))?.let { it to state }
        }.toMap()
        private val wanted = states.filterValues { it == TriState.ENABLED_IS }.keys

        /** One of the wanted ages and of the wanted languages, and none of those left out. */
        fun shows(manga: Manga): Boolean {
            if (states.isEmpty()) return true
            val values = Value.of(manga.contentRating, manga.originalLanguage)
            return values.none { states[it] == TriState.ENABLED_NOT } &&
                wanted.groupBy { it::class }.values.all { any -> any.any(values::contains) }
        }
    }

    /** What the library has: the values worth a filter, and whether any series has a score. */
    data class Offer(val values: List<Value> = emptyList(), val hasScores: Boolean = false)

    suspend fun offer(): Offer {
        val edited = edits.edits()
        val series = db.query(
            """
            SELECT id, remote_content_rating, remote_original_language, remote_rating FROM manga
            WHERE user_favorite_at IS NOT NULL
            AND (remote_content_rating IS NOT NULL OR remote_original_language IS NOT NULL OR remote_rating IS NOT NULL
                OR id IN (SELECT value FROM json_each(?)))
            """,
            Json.encodeToString(edited.keys),
        ) {
            val id = getLong(0)!!
            val given = SeriesDetails(
                title = "",
                contentRating = getLong(1)?.let { ContentRating.fromCode(it.toInt()) },
                originalLanguage = getString(2),
                rating = getString(3)?.let(MangaRatingColumnAdapter::decode),
            )
            val shown = edited[id]?.on(given) ?: given
            Triple(id, Value.of(shown.contentRating, shown.originalLanguage), shown.rating?.shown != null)
        }.let { series -> HiddenSeries.awaitVisible(series) { it.first } }
        return Offer(
            values = series.flatMap { it.second }.distinct()
                .groupBy { it::class }.values.filter { it.size > 1 }.flatten(),
            hasScores = series.any { it.third },
        )
    }

    fun set(value: Value, state: TriState) {
        val others = chosen.get().filterNot { it.drop(1) == value.key }.toSet()
        chosen.set(
            when (state) {
                TriState.DISABLED -> others
                TriState.ENABLED_IS -> others + "+${value.key}"
                TriState.ENABLED_NOT -> others + "-${value.key}"
            },
        )
    }

    fun clear() = chosen.set(emptySet())
}

/** By score; reversed too, those without one come last. */
fun compareScores(a: Manga, b: Manga, isAscending: Boolean): Int {
    val (first, second) = a.shownRating?.score to b.shownRating?.score
    return when {
        first == second -> 0
        first == null -> if (isAscending) 1 else -1
        second == null -> if (isAscending) -1 else 1
        else -> first.compareTo(second)
    }
}
