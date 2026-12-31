package neiro.details

import neiro.preview.isWebUrl
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.MangaStatus

/** One of a series' details that has a single value. */
internal class OneField<T>(
    val given: (SeriesDetails) -> T,
    val edit: (SeriesEdits) -> Edit<T>?,
    /** What it says while nothing is known. */
    val blank: T,
    private val with: (SeriesEdits, Edit<T>?) -> SeriesEdits,
) {
    fun shown(series: EditedSeries): T = edit(series.edits).let { if (it == null) given(series.given) else it.value }

    /** The edits of [series] with [value] here; the source's own is no edit. */
    fun set(series: EditedSeries, value: T, from: Origin? = null): SeriesEdits =
        with(series.edits, Edit(value, from).takeIf { value != given(series.given) })

    companion object {
        val Status =
            OneField(SeriesDetails::status, SeriesEdits::status, MangaStatus.Unknown) { edits, edit ->
                edits.copy(status = edit)
            }
        val ContentRating = OneField<ContentRating?>(SeriesDetails::contentRating, SeriesEdits::contentRating, null) {
                edits,
                edit,
            ->
            edits.copy(contentRating = edit)
        }
        val Banner = words(SeriesDetails::banner, SeriesEdits::banner) { edits, edit -> edits.copy(banner = edit) }
        val OriginalLanguage = words(SeriesDetails::originalLanguage, SeriesEdits::originalLanguage) { edits, edit ->
            edits.copy(originalLanguage = edit)
        }
        val Language = words(SeriesDetails::language, SeriesEdits::language) { edits, edit ->
            edits.copy(language = edit)
        }

        /** Blank for none. */
        internal fun words(
            given: (SeriesDetails) -> String?,
            edit: (SeriesEdits) -> Edit<String>?,
            with: (SeriesEdits, Edit<String>?) -> SeriesEdits,
        ) = OneField({ given(it).orEmpty().trim() }, edit, blank = "", with)

        /** Its digits; blank for none, which 0 is too. */
        internal fun digits(
            given: (SeriesDetails) -> Long?,
            edit: (SeriesEdits) -> Edit<Long?>?,
            with: (SeriesEdits, Edit<Long?>?) -> SeriesEdits,
        ): OneField<String> {
            fun written(number: Long?) = number?.takeIf { it > 0 }?.toString().orEmpty()
            return OneField(
                { written(given(it)) },
                { edits -> edit(edits)?.let { Edit(written(it.value), it.from) } },
                blank = "",
                { edits, edit -> with(edits, edit?.let { Edit(it.value.toLongOrNull(), it.from) }) },
            )
        }
    }
}

/** A detail that is typed where it stands; a number, up to [most], in digits. */
internal enum class TypedField(val field: OneField<String>, private val most: Long? = null) {
    TITLE(OneField.words(SeriesDetails::title, SeriesEdits::title) { edits, edit -> edits.copy(title = edit) }),
    AUTHOR(OneField.words(SeriesDetails::author, SeriesEdits::author) { edits, edit -> edits.copy(author = edit) }),
    ARTIST(OneField.words(SeriesDetails::artist, SeriesEdits::artist) { edits, edit -> edits.copy(artist = edit) }),
    SUMMARY(
        OneField.words(SeriesDetails::description, SeriesEdits::description) { edits, edit ->
            edits.copy(description = edit)
        },
    ),
    RATING(
        OneField.digits({ it.rating?.score?.toLong() }, { it.score.long() }) { edits, edit ->
            edits.copy(score = edit.int())
        },
        most = 100,
    ),
    VOTES(
        OneField.digits({ it.rating?.votes?.toLong() }, { it.votes.long() }) { edits, edit ->
            edits.copy(votes = edit.int())
        },
        most = Int.MAX_VALUE.toLong(),
    ),
    VIEWS(
        OneField.digits({ it.stats.views }, SeriesEdits::views) { edits, edit -> edits.copy(views = edit) },
        most = MOST,
    ),
    LIKES(
        OneField.digits({ it.stats.likes }, SeriesEdits::likes) { edits, edit -> edits.copy(likes = edit) },
        most = MOST,
    ),
    FOLLOWERS(
        OneField.digits({ it.stats.followers }, SeriesEdits::followers) { edits, edit -> edits.copy(followers = edit) },
        most = MOST,
    ),
    ;

    val isNumber: Boolean get() = most != null

    fun given(series: EditedSeries): String = field.given(series.given)

    fun shown(series: EditedSeries): String = field.shown(series)

    fun edit(edits: SeriesEdits): Edit<String>? = field.edit(edits)

    /** What can be typed here of [text]. */
    fun typed(text: String): String {
        if (most == null) return text
        val digits = text.mapNotNull { it.digitToIntOrNull() }.dropWhile { it == 0 }.joinToString("")
        return if (digits.isEmpty()) "" else minOf(digits.toLongOrNull() ?: most, most).toString()
    }

    /** The edits of [series] with [text] here. */
    fun set(series: EditedSeries, text: String, from: Origin? = null): SeriesEdits =
        field.set(series, text.trim(), from)
}

private const val MOST = 999_999_999_999L

private fun Edit<Int?>?.long(): Edit<Long?>? = this?.let { Edit(it.value?.toLong(), it.from) }

private fun Edit<Long?>?.int(): Edit<Int?>? = this?.let { Edit(it.value?.toInt(), it.from) }

/**
 * One of a series' details that is a list. A line is written in [parts]; [read] makes one of them, in the place of
 * another, and gives null for what is none.
 */
internal class ManyField<T>(
    private val list: ListField<T>,
    private val given: (SeriesDetails) -> List<T>,
    private val edit: (SeriesEdits) -> ListEdit<T>,
    private val with: (SeriesEdits, ListEdit<T>) -> SeriesEdits,
    val parts: (T) -> List<String>,
    private val read: (List<String>, T?) -> T?,
) {
    fun lines(series: EditedSeries): List<ListLine<T>> = list.lines(given(series.given), edit(series.edits))

    fun shown(series: EditedSeries): List<T> = list.shown(given(series.given), edit(series.edits))

    fun isEdited(edits: SeriesEdits): Boolean = edit(edits) != ListEdit<T>()

    /** What the list lacks of the one in [told]; of names, not the one the series goes by. */
    fun missing(series: EditedSeries, told: SeriesDetails): List<T> {
        val title = TypedField.TITLE.shown(series)
        return list.missing(given(series.given), edit(series.edits), given(told).filter { it != title })
    }

    /** Whose the list is, where it filled a blank one. */
    fun origin(series: EditedSeries): Origin? =
        if (given(series.given).isEmpty()) edit(series.edits).own.map { it.from }.distinct().singleOrNull() else null

    fun add(series: EditedSeries, lines: List<T>, from: Origin? = null): SeriesEdits =
        series.with { list.add(given(series.given), it, lines, from) }

    /** [line] taken out, or back. */
    fun toggle(series: EditedSeries, line: ListLine<T>): SeriesEdits = series.with {
        val given = given(series.given)
        if (line.isOn) list.takeOut(given, it, line.value) else list.bringBack(given, it, line.value)
    }

    fun clear(series: EditedSeries): SeriesEdits = series.with { list.clear(given(series.given), it) }

    fun reset(series: EditedSeries): SeriesEdits = series.with { ListEdit() }

    /** The one of [written] that keeps it from being a line; null too where all are empty. */
    fun bad(written: List<String>): Int? = when {
        written.all(String::isBlank) -> null
        written.any(String::isBlank) -> written.indexOfFirst(String::isBlank)
        read(written.map(String::trim), null) == null -> written.lastIndex
        else -> null
    }

    /** The edits of [series] with what is [written] in the place of [line], or as a new one; emptied it is taken out. */
    fun write(series: EditedSeries, line: T?, written: List<String>): SeriesEdits {
        if (line != null &&
            written.all(String::isBlank)
        ) {
            return series.with { list.takeOut(given(series.given), it, line) }
        }
        if (written.any(String::isBlank)) return series.edits
        val to = read(written.map(String::trim), line) ?: return series.edits
        return if (line == null) add(series, listOf(to)) else series.with { list.change(it, line, to) }
    }

    private fun EditedSeries.with(change: (ListEdit<T>) -> ListEdit<T>) = with(edits, change(edit(edits)))

    companion object {
        val Tags = ManyField(
            ListField.Genre,
            { it.genre.orEmpty() },
            SeriesEdits::genre,
            { edits, edit -> edits.copy(genre = edit) },
            parts = { listOf(it) },
            read = { parts, _ -> parts.single() },
        )
        val Titles = ManyField(
            ListField.AltTitles,
            SeriesDetails::altTitles,
            SeriesEdits::altTitles,
            { edits, edit -> edits.copy(altTitles = edit) },
            parts = { listOf(it) },
            read = { parts, _ -> parts.single() },
        )
        val Links = ManyField(
            ListField.Links,
            SeriesDetails::externalLinks,
            SeriesEdits::links,
            { edits, edit -> edits.copy(links = edit) },
            parts = { listOf(it.label, it.url) },
            read = { (label, address), old ->
                addressOf(address)?.let { old?.copy(label = label, url = it) ?: ExternalLink(label, it) }
            },
        )
        val Info = ManyField(
            ListField.Info,
            SeriesDetails::extraInfo,
            SeriesEdits::info,
            { edits, edit -> edits.copy(info = edit) },
            parts = { listOf(it.label, it.value) },
            read = { (label, value), _ -> ExtraInfo(label, value) },
        )
    }
}

/** The web address in [text], which may lack its start; null for none. */
internal fun addressOf(text: String): String? {
    val address = text.trim().let { if ("://" in it) it else "https://$it" }
    return address.takeIf { isWebUrl(it) && '.' in it.substringAfter("://").trim('.') }
}

/** The tags in [text], between commas, each as one of [known] is written. */
internal fun tagsIn(text: String, known: List<String>): List<String> = text.split(',')
    .map(String::trim).filter(String::isNotEmpty)
    .map { word -> known.firstOrNull { it.equals(word, ignoreCase = true) } ?: word }

/**
 * What [text] may become a tag as: itself, unless it is one of [known], then those with it in them, first the ones that
 * begin so; none that is [on] already.
 */
internal fun tagsLike(text: String, known: List<String>, on: List<String>): List<String> {
    val word = text.trim()
    if (word.isEmpty()) return emptyList()
    val taken = on.mapTo(HashSet(), String::lowercase)
    val found = known.filter { it.contains(word, ignoreCase = true) }.distinctBy(String::lowercase)
        .sortedByDescending { it.startsWith(word, ignoreCase = true) }
    val all = if (found.any { it.equals(word, ignoreCase = true) }) found else listOf(word) + found
    return all.filter { it.lowercase() !in taken }.take(TAG_ROWS)
}

private const val TAG_ROWS = 8

/** Everything of a series that is on the page behind the editor. */
internal fun moreEdits(series: EditedSeries): List<Origin?> = with(series.edits) {
    listOfNotNull(banner, originalLanguage, language, contentRating, score, votes, views, likes, followers)
        .map { it.from } +
        listOf(ManyField.Titles, ManyField.Links, ManyField.Info).filter { it.isEdited(this) }
            .map { it.origin(series) }
}
