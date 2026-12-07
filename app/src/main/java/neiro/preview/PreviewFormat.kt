package neiro.preview

import android.icu.text.CompactDecimalFormat
import android.icu.text.CompactDecimalFormat.CompactStyle
import android.icu.text.DisplayContext
import android.icu.text.LocaleDisplayNames
import android.icu.util.ULocale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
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

@Composable
@ReadOnlyComposable
internal fun appLocale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

/** A percentile [score] out of 10 with one fraction digit (`92` is `9.2`), in [locale]'s digits and decimal mark. */
internal fun ratingValue(score: Int, locale: Locale): String = ratingFormat(locale).format(score / 10.0)

/** The format of [ratingValue], for a score divided by 10; keep one for many values. */
internal fun ratingFormat(locale: Locale): NumberFormat = NumberFormat.getNumberInstance(locale).apply {
    maximumFractionDigits = 1
    minimumFractionDigits = 1
}

/** The top of the rating scale, `10`, in [locale]'s digits. */
internal fun ratingScale(locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(10)

/** [count] shortened for [locale], e.g. `1.2K` or `3.4M`. */
internal fun compactCount(count: Long, locale: Locale): String = compactFormat(locale).format(count)

/** The format of [compactCount]; keep one for many values. */
internal fun compactFormat(locale: Locale): CompactDecimalFormat =
    CompactDecimalFormat.getInstance(locale, CompactStyle.SHORT)

/**
 * `Latin American Spanish` for `es-419`, `Simplified Chinese` for `zh-Hans`: CLDR's dialect name in [locale]'s
 * language, else the language with its script or region in brackets; the tag itself when ICU doesn't know it.
 */
internal fun languageName(tag: String, locale: Locale): String =
    LocaleDisplayNames.getInstance(
        ULocale.forLocale(locale),
        DisplayContext.DIALECT_NAMES,
        DisplayContext.CAPITALIZATION_FOR_STANDALONE,
    ).localeDisplayName(Locale.forLanguageTag(tag))
        .takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
        ?: tag

@Composable
internal fun rememberPreviewStore(): PreviewMetaStore {
    val context = LocalContext.current
    return remember { context.metroGraph<PreviewGraph>().previewMetaStore }
}

/** The series' stored facts, or null when its source sets none; read once per screen and passed down. */
@Composable
internal fun rememberMangaMeta(mangaId: Long): State<MangaMeta?> {
    val store = rememberPreviewStore()
    return produceState<MangaMeta?>(null, mangaId) {
        store.mangaMetaFlow(mangaId).flowOn(Dispatchers.IO).collect { value = it }
    }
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
