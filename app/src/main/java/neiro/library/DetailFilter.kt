package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import mihon.core.metro.metroGraph
import neiro.data.db.NeiroDb
import neiro.preview.appLocale
import neiro.preview.contentRatingLabel
import neiro.preview.languageName
import neiro.preview.languageTag
import neiro.preview.shown
import neiro.preview.shownRating
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.data.MangaRatingColumnAdapter
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.TriStateItem
import tachiyomi.presentation.core.i18n.stringResource

/** The library's filters by what sources say of a series: the ages it is for and the language it was first in. */
@Inject
@SingleIn(AppScope::class)
class DetailFilter(preferenceStore: PreferenceStore, private val db: NeiroDb) {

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
        val series = db.query(
            """
            SELECT id, remote_content_rating, remote_original_language, remote_rating FROM manga
            WHERE user_favorite_at IS NOT NULL
            AND (remote_content_rating IS NOT NULL OR remote_original_language IS NOT NULL OR remote_rating IS NOT NULL)
            """,
        ) {
            val rating = getLong(1)?.let { ContentRating.fromCode(it.toInt()) }
            Triple(
                getLong(0)!!,
                Value.of(rating, getString(2)),
                getString(3)?.let(MangaRatingColumnAdapter::decode)?.shown != null,
            )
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

/** Their rows in the library's filter sheet, for values the library has more than one of, and those that are on. */
@Composable
fun DetailFilterItems() {
    val context = LocalContext.current
    val filter = remember { context.metroGraph<LibraryControlsGraph>().detailFilter }
    val offer by produceState(DetailFilter.Offer()) { value = filter.offer() }
    val rules by remember { filter.rules }.collectAsState(DetailFilter.Rules())
    val states = rules.states
    val locale = appLocale()
    val (ages, languages) = (offer.values + states.keys).distinct().partition { it is DetailFilter.Value.Ages }

    @Composable
    fun Group(heading: StringResource, values: List<Pair<String, DetailFilter.Value>>) {
        if (values.isEmpty()) return
        HeadingItem(heading)
        values.forEach { (label, value) ->
            TriStateItem(label, states[value] ?: TriState.DISABLED) { filter.set(value, it) }
        }
    }
    Group(
        MR.strings.preview_content_rating,
        ages.filterIsInstance<DetailFilter.Value.Ages>().sortedBy { it.rating }
            .map { stringResource(contentRatingLabel(it.rating)) to it },
    )
    Group(
        MR.strings.preview_original_language,
        languages.filterIsInstance<DetailFilter.Value.Language>()
            .map { languageName(it.tag, locale) to it }.sortedBy { it.first },
    )
}

/** Whether to offer sorting by score: once a series in the library has one. */
@Composable
fun offersScores(): Boolean {
    val context = LocalContext.current
    val offers by produceState(false) {
        value = context.metroGraph<LibraryControlsGraph>().detailFilter.offer().hasScores
    }
    return offers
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
