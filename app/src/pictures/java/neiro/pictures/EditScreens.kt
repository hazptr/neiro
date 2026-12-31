package neiro.pictures

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalFocusManager
import eu.kanade.tachiyomi.data.track.Tracker
import mihon.app.di.appGraph
import neiro.details.DetailsLoad
import neiro.details.Edit
import neiro.details.EditActions
import neiro.details.EditDetailsContent
import neiro.details.EditForm
import neiro.details.EditPage
import neiro.details.EditSession
import neiro.details.EditedSeries
import neiro.details.ManyField
import neiro.details.Offers
import neiro.details.OneField
import neiro.details.Origin
import neiro.details.Picture
import neiro.details.PictureChoice
import neiro.details.PictureFrom
import neiro.details.PictureKind
import neiro.details.Reply
import neiro.details.SeriesDetails
import neiro.details.SeriesDraft
import neiro.details.SeriesEdits
import neiro.details.TypedField
import neiro.details.Whose
import neiro.details.choices
import neiro.details.details
import neiro.track.Match
import neiro.track.MatchList
import org.robolectric.RuntimeEnvironment
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.model.asMangaCover
import java.io.File

// The editor of a series' details, and the pages behind it

private object Still : EditActions {
    override fun typed(field: Any, drawn: Int, change: (EditedSeries) -> SeriesEdits) = Unit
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
    override fun choose(kind: PictureKind, choice: PictureChoice) = Unit
    override fun load() = Unit
    override fun load(entry: Long) = Unit
    override fun retry() = Unit
    override fun retry(who: Long) = Unit
    override fun look(kind: PictureKind) = Unit
    override fun search(words: String) = Unit
    override fun takeAll(who: Long) = Unit
    override fun nameOf(origin: Origin?): String? =
        origin?.key?.removePrefix("tracker:")?.toLongOrNull()?.let { tracker(it)?.name }

    override fun tracker(id: Long): Tracker? = RuntimeEnvironment.getApplication().appGraph.trackerManager.get(id)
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

/** A name that needs all the width a field of half a [Shot.Size.UNEVEN] has in Material. */
@Composable
internal fun EditorNames() {
    val name = "Charlotte Whitlock"
    Edited(session(Shelf.reading.copy(author = name, artist = name)), EditPage.MAIN)
}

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

// Load details

private const val ANILIST = 2L
private const val KITSU = 3L
private const val MANGABAKA = 11L

/** Made up, for a series the source says little of. */
private val anilistSays = Reply.Told(
    ANILIST,
    SeriesDetails(
        title = "The Third Lighthouse",
        author = "Emmy Vale",
        artist = "Emmy Vale",
        description = "The lamp went out in 1911, and nobody has been able to say who lights it since. A keeper's " +
            "daughter rows over to find out, and stays for longer than she meant to.",
        status = MangaStatus.Completed,
        genre = listOf("Drama", "Sea", "Mystery", "Slow"),
        altTitles = listOf("Le troisième phare", "第三の灯台"),
        extraInfo = listOf(ExtraInfo("Year", "2019")),
        originalLanguage = "fr",
        contentRating = ContentRating.Everyone,
        rating = MangaRating(81, null),
        banner = "https://neiro.invalid/banner/7",
    ),
    cover(11),
)
private val kitsuSays = Reply.Told(
    KITSU,
    SeriesDetails(
        title = "The Third Lighthouse",
        author = "Emmy Vale",
        artist = "Jonas Reed",
        status = MangaStatus.Completed,
        genre = listOf("Drama", "Islands", "Historical"),
        altTitles = listOf("Third Lighthouse"),
        originalLanguage = "fr",
        contentRating = ContentRating.Everyone,
        banner = "https://neiro.invalid/banner/8",
    ),
    cover(12),
)
private val mangaBakaSays = Reply.Told(
    MANGABAKA,
    SeriesDetails(
        title = "Lighthouse No. 3",
        author = "E. Vale",
        artist = "Jonas Reed",
        genre = listOf("Family", "Drama"),
        externalLinks = listOf(ExternalLink("Harbour Press", "https://neiro.invalid/4")),
    ),
    cover(13),
)

private fun cover(at: Int) = PictureFrom.Kept(File("https://neiro.invalid/cover/$at"))

private fun load(vararg replies: Pair<Long, Reply>, isFilled: Boolean = true) = DetailsLoad(mapOf(*replies), isFilled)

private val all = load(ANILIST to anilistSays, KITSU to kitsuSays, MANGABAKA to mangaBakaSays)

private fun EditSession.loading(load: DetailsLoad?): EditSession =
    about(id) { it.copy(asks = listOf(ANILIST, KITSU, MANGABAKA), load = load) }

private fun EditSession.filled(load: DetailsLoad = all) = loading(load).filled(id, load.told)

@Composable
internal fun EditorLoading() = Edited(
    session(Shelf.found).loading(
        load(ANILIST to anilistSays, KITSU to Reply.Waiting, MANGABAKA to Reply.Waiting, isFilled = false),
    ),
    EditPage.MAIN,
)

@Composable
internal fun EditorFilled(page: String) = Edited(session(Shelf.found).filled(), EditPage.valueOf(page))

/** Much is there already, so the trackers' stands beside it. */
@Composable
internal fun EditorOffered(page: String) = Edited(session(full).loading(all), EditPage.valueOf(page))

@Composable
internal fun EditorUnlinked() = Edited(session(Shelf.found), EditPage.MAIN)

@Composable
internal fun EditorFailed(isOffline: Boolean) =
    Edited(session(Shelf.found).loading(load(ANILIST to Reply.Failed(isOffline), isFilled = false)), EditPage.MAIN)

@Composable
internal fun EditorNotFound() =
    Edited(session(Shelf.found).loading(load(ANILIST to Reply.NotFound, isFilled = false)), EditPage.MAIN)

/** The second of twenty, loading by itself. */
@Composable
internal fun EditorNextLoading() {
    val load = load(ANILIST to Reply.Waiting, KITSU to Reply.Waiting, MANGABAKA to Reply.Waiting, isFilled = false)
    Edited(session(full, of = 20).loading(load), EditPage.MAIN)
}

@Composable
internal fun EditorSearch(isFound: Boolean) {
    val found = listOf("Third Lighthouse" to 2019, "Lighthouse Keeper's Third Daughter" to null).map { (title, year) ->
        Match(title, "manga", year, "https://neiro.invalid/cover/${title.length}", emptyMap())
    }
    val results = if (isFound) MatchList.Results.Found(found) else MatchList.Results.NoMatch
    val search = MatchList.State("Third Lighthouse", trackerId = null, firstTracker = 0, results)
    Edited(session(Shelf.found).about(Shelf.found.id) { it.copy(search = search) }, EditPage.SEARCH)
}

/** [isLoading]: two of the pictures aren't there, one of them for good. */
@Composable
internal fun EditorPictures(kind: PictureKind, isLoading: Boolean = false) {
    val session = session(full).loading(
        if (isLoading) load(ANILIST to anilistSays, KITSU to kitsuSays, MANGABAKA to Reply.Waiting) else all,
    )
    val pictures = session.draft!!.choices(kind).map { it.from }.mapIndexed { at, from ->
        val address = when (from) {
            is PictureFrom.Source -> from.address
            is PictureFrom.Web -> from.link.toString()
            is PictureFrom.Kept -> from.file.path
            is PictureFrom.Phone -> error("Not one of these")
        }
        from to Picture(File(address), 460 + 270 * at, if (kind == PictureKind.COVER) 690 + 405 * at else 200)
    }
    val seen = if (isLoading) listOf(pictures[0], pictures[1].first to null) else pictures
    val page = if (kind == PictureKind.COVER) EditPage.COVER else EditPage.BANNER
    Edited(session.about(session.id) { it.copy(load = it.load?.copy(pictures = seen.toMap())) }, page)
}

/** What unfolds under a field that is typed in, and the menu of Take all, whose window isn't drawn. */
@Composable
internal fun EditorOffers() = Column {
    val session = session(full).loading(all)
    listOf(TypedField.TITLE, TypedField.AUTHOR, TypedField.RATING).forEach { field ->
        Offers(EditForm(session, session.draft!!, Still, field, { _, _ -> }, {}, LocalFocusManager.current), field)
    }
    val replies = mapOf(
        ANILIST to anilistSays,
        KITSU to Reply.Failed(isOffline = false),
        MANGABAKA to Reply.NotFound,
        1L to Reply.Waiting,
    )
    replies.forEach { (who, reply) -> Whose(Still.tracker(who)!!, reply, hasMore = reply is Reply.Told) {} }
}
