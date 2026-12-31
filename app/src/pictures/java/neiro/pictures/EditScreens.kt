package neiro.pictures

import androidx.compose.runtime.Composable
import neiro.details.Edit
import neiro.details.EditActions
import neiro.details.EditDetailsContent
import neiro.details.EditPage
import neiro.details.EditSession
import neiro.details.EditedSeries
import neiro.details.ManyField
import neiro.details.OneField
import neiro.details.Origin
import neiro.details.PictureFrom
import neiro.details.SeriesDraft
import neiro.details.SeriesEdits
import neiro.details.TypedField
import neiro.details.details
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.model.asMangaCover

// The editor of a series' details, and the pages behind it

private object Still : EditActions {
    override fun typed(change: (EditedSeries) -> SeriesEdits) = Unit
    override fun picked(change: (EditedSeries) -> SeriesEdits) = Unit
    override fun done(change: (EditedSeries) -> SeriesEdits) = Unit
    override fun left() = Unit
    override fun undo() = Unit
    override fun reset() = Unit
    override fun setCover(from: PictureFrom) = Unit
    override fun resetCover() = Unit
    override fun setBanner(from: PictureFrom) = Unit
    override fun next() = Unit
    override fun close() = Unit
    override fun nameOf(origin: Origin?): String? = "AniList".takeIf { origin != null }
}

private val full = Shelf.reading.copy(
    contentRating = ContentRating.Everyone,
    externalLinks = listOf(
        ExternalLink("Shelf", "https://neiro.invalid/1"),
        ExternalLink("Old shop", "https://neiro.invalid/2"),
    ),
    extraInfo = listOf(ExtraInfo("Year", "1870"), ExtraInfo("License", "Public domain")),
)

private fun session(manga: Manga, of: Int = 1): EditSession {
    val ids = List(of) { manga.id + it }
    return EditSession(
        ids,
    ).loaded(manga.id, SeriesDraft(EditedSeries(manga.details, SeriesEdits.NONE), manga.asMangaCover()))
}

private val anilist = Origin.tracker(2)

private val edited = session(full)
    .done { TypedField.TITLE.set(it, "20,000 Leagues Under the Sea") }
    .done { TypedField.AUTHOR.set(it, "J. Verne", anilist) }
    .done { OneField.Status.set(it, MangaStatus.Completed) }
    .done { ManyField.Tags.add(it, listOf("Submarine")) }
    .done { ManyField.Tags.toggle(it, ManyField.Tags.lines(it)[6]) }
    .done { OneField.Banner.set(it, "") }
    .done { ManyField.Titles.add(it, listOf("Captain Nemo")) }
    .done { ManyField.Links.write(it, full.externalLinks[1], listOf("New shop", "neiro.invalid/3")) }
    .done { ManyField.Info.toggle(it, ManyField.Info.lines(it)[1]) }
    .done { OneField.OriginalLanguage.set(it, "ja") }
    .done { TypedField.VIEWS.set(it, "2000000") }

@Composable
private fun Edited(session: EditSession, page: EditPage) =
    EditDetailsContent(session, tags = listOf("Drama", "Sea"), page, onPage = {}, Still)

@Composable
internal fun Editor(page: String, isEdited: Boolean = false) =
    Edited(if (isEdited) edited else session(full), EditPage.valueOf(page))

@Composable
internal fun EditorInARow(page: String) =
    Edited(session(full, of = 20).done { TypedField.ARTIST.set(it, "") }, EditPage.valueOf(page))

@Composable
internal fun EditorLong() = Edited(session(Shelf.long), EditPage.MAIN)

@Composable
internal fun EditorBlank(page: String) = Edited(session(Shelf.found), EditPage.valueOf(page))

/** 60 tags. */
@Composable
internal fun EditorManyTags() = Edited(
    session(
        full.copy(
            genre = List(12) { at ->
                full.genre!!.take(5).map {
                    if (at ==
                        0
                    ) {
                        it
                    } else {
                        "$it $at"
                    }
                }
            }.flatten(),
        ),
    ),
    EditPage.TAGS,
)
