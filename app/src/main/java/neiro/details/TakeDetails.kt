package neiro.details

/** One value or list of a tracker's, put into the edits of a series. */
internal typealias Take = (EditedSeries) -> SeriesEdits

/** What a filling fills in, all but the numbers: a copy would stop the source's. The cover isn't one of the edits. */
private val ONES = with(OneField) {
    listOf(
        TypedField.TITLE.field,
        TypedField.AUTHOR.field,
        TypedField.ARTIST.field,
        TypedField.SUMMARY.field,
        Status,
        Banner,
        OriginalLanguage,
        ContentRating,
    )
}
private val LISTS = with(ManyField) { listOf(Tags, Titles, Links, Info) }

/**
 * What [told] have for [series], for each field from the first that has it: where it is blank and the user hasn't left
 * it so, and where it came from that one before; with [isAll] wherever it is something else.
 */
internal fun takes(series: EditedSeries, told: List<Reply.Told>, isAll: Boolean): List<Take> {
    val ones = ONES.flatMap { field -> inTurn(series, told) { now, one -> field.take(now, one, isAll) } }
    // A title taken is no other title
    val titled = ones.fold(series) { now, take -> now.copy(edits = take(now)) }
    return ones + LISTS.flatMap { field -> inTurn(titled, told) { now, one -> field.take(now, one, isAll) } }
}

private fun inTurn(
    series: EditedSeries,
    told: List<Reply.Told>,
    take: (EditedSeries, Reply.Told) -> Take?,
): List<Take> {
    var now = series
    return told.mapNotNull { one -> take(now, one)?.also { now = now.copy(edits = it(now)) } }
}

private fun <T> OneField<T>.take(series: EditedSeries, told: Reply.Told, isAll: Boolean): Take? {
    val value = given(told.details)
    if (value == blank || value == shown(series)) return null
    val edit = edit(series.edits)
    val isOpen = isAll || if (edit == null) given(series.given) == blank else edit.from == told.origin
    return if (isOpen) { now -> set(now, value, told.origin) } else null
}

private fun <T> ManyField<T>.take(series: EditedSeries, told: Reply.Told, isAll: Boolean): Take? {
    val isBlank = !isEdited(series.edits) && lines(series).isEmpty()
    if (!isAll && !isBlank && origin(series) != told.origin) return null
    val missing = missing(series, told.details).ifEmpty { return null }
    return { now -> add(now, missing, told.origin) }
}

/** Whether there is anything to take from [told], a cover too where it is known to be larger. */
internal fun SeriesDraft.hasMore(told: Reply.Told): Boolean =
    takes(series, listOf(told), isAll = true).isNotEmpty() || isLarger(told.cover)

private fun SeriesDraft.isLarger(theirs: PictureFrom?): Boolean {
    val picture = theirs?.let(::looked) ?: return false
    val shown = looked(shownCover ?: return true)
    return shown != null && picture.isLargerThan(shown)
}

/** The picture [from] somewhere if it was looked at. One that was taken is one of them under another name. */
internal fun SeriesDraft.looked(from: PictureFrom): Picture? {
    val pictures = load?.pictures.orEmpty()
    return pictures[from] ?: pictures.values.find { from is PictureFrom.Kept && it?.file == from.file }
}

/** Where the cover that shows is, null without one. */
internal val SeriesDraft.shownCover: PictureFrom?
    get() = cover?.let { PictureFrom.Kept(it.file) }
        ?: source.url?.takeIf(String::isNotBlank)?.let { PictureFrom.Source(it, source.sourceId) }

/** A [value] of a field and [who] has it, the source being null. The first of them is whose it is, taken. */
internal class Voice<T>(val value: T, val who: List<Origin?>)

/** What there is to choose for this field, each value once: the source's, then those of the trackers. */
internal fun <T> OneField<T>.voices(draft: SeriesDraft): List<Voice<T>> {
    val all = listOf(null to given(draft.series.given)) +
        draft.load?.told.orEmpty().map { it.origin to given(it.details) }
    return all.filter { (_, value) ->
        value != blank
    }.groupBy({ it.second }, { it.first }).map { Voice(it.key, it.value) }
}

/** What each tracker has for a list that it lacks, under the first that has it. */
internal fun <T> ManyField<T>.offered(draft: SeriesDraft, series: EditedSeries): List<Pair<Reply.Told, List<T>>> {
    var now = series
    return draft.load?.told.orEmpty().mapNotNull { one ->
        val lines = missing(now, one.details)
        now = now.copy(edits = add(now, lines, one.origin))
        if (lines.isEmpty()) null else one to lines
    }
}
