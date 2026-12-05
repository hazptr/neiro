package neiro.preview

import android.icu.text.CompactDecimalFormat
import android.icu.text.CompactDecimalFormat.CompactStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import mihon.core.metro.metroGraph
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

@Composable
@ReadOnlyComposable
internal fun appLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

/** A percentile [score] out of 10 with one fraction digit (`92` is `9.2`), in [locale]'s digits and decimal mark. */
internal fun ratingValue(score: Int, locale: Locale): String = NumberFormat.getNumberInstance(locale).apply {
    maximumFractionDigits = 1
    minimumFractionDigits = 1
}.format(score / 10.0)

/** [count] shortened for [locale], e.g. `1.2K` or `3.4M`. */
internal fun compactCount(count: Long, locale: Locale): String =
    CompactDecimalFormat.getInstance(locale, CompactStyle.SHORT).format(count)

/** A percentile [score] in half stars out of five, to the nearest half. */
internal fun ratingHalfStars(score: Int): Int = (score / 10.0).roundToInt().coerceIn(0, 10)

/** `Spanish (Latin America)` for `es-419`, in [locale]'s language; the tag itself when Java doesn't know it. */
internal fun languageName(tag: String, locale: Locale): String =
    Locale.forLanguageTag(tag).getDisplayName(locale)
        .takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
        ?.replaceFirstChar { it.titlecase(locale) }
        ?: tag

@Composable
internal fun rememberPreviewStore(): PreviewMetaStore {
    val context = LocalContext.current
    return remember { context.metroGraph<PreviewGraph>().previewMetaStore }
}

/** The series' stored facts, or null when its source sets none. */
@Composable
internal fun rememberMangaMeta(mangaId: Long): MangaMeta? {
    val store = rememberPreviewStore()
    val meta by produceState<MangaMeta?>(null, mangaId) {
        store.mangaMetaFlow(mangaId).flowOn(Dispatchers.IO).collect { value = it }
    }
    return meta
}

/** The chapter facts of one series, and whether its chapters come in more than one language. */
class ChapterMetas(val byId: Map<Long, ChapterMeta>) {
    val mixedLanguages: Boolean = byId.values.mapNotNullTo(HashSet()) { it.language }.size > 1

    companion object {
        val EMPTY = ChapterMetas(emptyMap())
    }
}

/**
 * One shared state per series for its chapter rows, so a long list reads the table once rather than once per row.
 * The last few series stay cached while their screen is open.
 */
internal object ChapterMetaStates {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val states = object : LinkedHashMap<Long, StateFlow<ChapterMetas>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, StateFlow<ChapterMetas>>?) = size > 8
    }

    @Synchronized
    fun state(store: PreviewMetaStore, mangaId: Long): StateFlow<ChapterMetas> = states.getOrPut(mangaId) {
        store.chapterMetasFlow(mangaId)
            .map(::ChapterMetas)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), ChapterMetas.EMPTY)
    }
}
