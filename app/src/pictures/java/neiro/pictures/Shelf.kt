package neiro.pictures

import android.app.Application
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.ui.library.LibraryItem
import eu.kanade.tachiyomi.ui.manga.ChapterList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import mihon.app.di.appGraph
import mihon.core.common.MangaOrdinal
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import neiro.browse.BrowseHomeState
import neiro.browse.entriesBySource
import neiro.browse.groupSources
import neiro.chapters.chapterNumber
import neiro.db.TestDatabase
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterStats
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.model.StubSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * The series in the pictures: books old enough to be anyone's, one with a made up name far too long, some in other
 * scripts. Chapter names, groups and texts are made up.
 */
internal object Shelf {

    /** Today at half past nine: some of the app asks for the day where the pictures' own clock doesn't reach. */
    val now: Instant = Clock.System.todayIn(TimeZone.UTC).atTime(9, 30).toInstant(TimeZone.UTC)

    val source = StubSource(id = 1, language = "en", name = "Shelf")

    private val withoutCover = setOf(1, 10)

    private val titles = listOf(
        "Twenty Thousand Leagues Under the Seas",
        "Moby-Dick; or, The Whale",
        "Carmilla",
        "I Was the Third Lighthouse Keeper's Apprentice, but the Sea Monster Keeps Asking Me for Cooking Lessons",
        "吾輩は猫である",
        "The Count of Monte Cristo",
        "Frankenstein; or, The Modern Prometheus",
        "Emma",
        "西遊記",
        "The Strange Case of Dr Jekyll and Mr Hyde",
        "ألف ليلة وليلة",
        "Alice's Adventures in Wonderland",
        "홍길동전",
        "Rip Van Winkle",
        "Around the World in Eighty Days",
        "The Time Machine",
        "The Wonderful Wizard of Oz",
        "Dracula",
        "A Princess of Mars",
        "Война и мир",
        "Treasure Island",
        "Donaudampfschifffahrtsgesellschaft",
        "The Invisible Man",
        "Little Women",
    )

    private val names = listOf(
        "The Shifting Reef",
        "",
        "An Unknown Species of Whale",
        "At Random",
        "Which Has the Longest Name of All of Them, as Its Author Was Paid by the Word",
        "Ned Land",
        "",
        "Full Steam",
    )

    /** The one whose page is shown: in the middle of it, with everything a source can give. */
    val reading = series(0).copy(
        author = "Jules Verne",
        artist = "Alphonse de Neuville",
        description = "In the year 1866 the whole maritime population was troubled by a thing at sea: long, spindle " +
            "shaped, sometimes phosphorescent, and much larger and faster than a whale. A professor, his servant and " +
            "a harpooner set out to find it, and are found by it.\n\nWhat follows is a journey through every ocean, " +
            "with a host who has sworn off the land and will not say why.",
        genre = listOf("Adventure", "Science fiction", "Sea", "Classic", "Mystery", "Seinen", "Full color"),
        altTitles = listOf("Vingt mille lieues sous les mers", "海底二万里"),
        status = MangaStatus.Ongoing,
        banner = "https://neiro.invalid/banner/0",
        rating = MangaRating(87, 1_904),
        stats = MangaStats(views = 1_250_000, likes = 48_200, followers = 9_310),
        nextUpdate = (now + 3.days).toLocalDateTime(TimeZone.UTC).date,
        language = "en",
        originalLanguage = "fr",
    )

    /** The same without a banner. */
    val plain = reading.copy(banner = null)

    /** With a name far too long on a banner. */
    val long = series(3).copy(
        // Its own is that of [found], which isn't in the library
        id = series(5).id,
        author = reading.author,
        altTitles = listOf("Third Lighthouse"),
        status = MangaStatus.Ongoing,
        banner = "https://neiro.invalid/banner/3",
        genre = reading.genre,
        description = reading.description,
    )

    /** Not in the library, and hardly anything known of it. */
    val found = series(3).copy(favoriteAt = null, description = null, thumbnailUrl = null)

    /** [reading] from a source that isn't here. */
    val sourceless = reading.copy(id = 99, url = "/99", source = 2)

    val categories = listOf("Reading", "Someday, when there is more time", "Finished")
        .mapIndexed { at, name -> Category(id = at + 1L, name = name, order = at.toLong(), flags = 0) }

    val library: List<LibraryItem> = titles.indices.map { at ->
        val total = 12L + at * 17 % 230
        val read = if (at % 5 == 4) 0 else total * (at * 3 % 11) / 10
        val unread = (total - read).coerceAtLeast(0)
        val downloads = if (at % 3 == 0) at * 4 else 0
        LibraryItem(
            libraryManga = LibraryManga(
                manga = series(at),
                categories = listOf(1L + at % 3),
                totalChapters = total,
                readCount = total - unread,
                bookmarkCount = 0,
                latestUpload = now - at.days,
                chapterFetchedAt = now - (at * 2).days,
                lastRead = (now - (at * 3 % 7).days).takeIf { read > 0 },
            ),
            downloadCount = downloads,
            unreadCount = unread,
            isLocal = at == 7,
            sourceName = source.name,
            language = "en",
            badges = LibraryItem.Badges(downloads, unread, at == 7, if (at % 4 == 0) "en" else ""),
        )
    }

    fun series(at: Int): Manga = Manga.create().copy(
        id = at + 1L,
        source = source.id,
        url = "/series/$at",
        title = titles[at],
        favoriteAt = now - (400 - at).days,
        thumbnailUrl = "https://neiro.invalid/cover/$at".takeIf { at !in withoutCover },
        initialized = true,
    )

    /** The chapters of [series], the newest first, [read] of them read; the one after them is begun. */
    fun chapters(series: Manga, count: Int, read: Int, downloaded: IntRange = read..read + 3): List<ChapterList.Item> =
        (count downTo 1).map { number ->
            val name = names[number % names.size]
            val shown = if (number == count - 2) "$number.5" else "$number"
            ChapterList.Item(
                chapter = Chapter.create().copy(
                    id = series.id * 1_000 + number,
                    mangaId = series.id,
                    url = "${series.url}/$number",
                    name = if (name.isEmpty()) "Chapter $shown" else "Chapter $shown: $name",
                    number = MangaOrdinal.parse(shown),
                    volume = MangaOrdinal(if (number < 9) "1" else "2"),
                    sourceOrder = (count - number).toLong(),
                    read = number <= read,
                    bookmark = number % 6 == 0,
                    lastPageRead = if (read > 0 && number == read + 1) 11 else 0,
                    dateUpload = now - ((count - number) * 7).days,
                    dateFetch = now - ((count - number) * 7).days,
                    scanlators = listOf(if (number % 5 == 0) "Night Harbour Scans" else "Tidewater"),
                    stats = ChapterStats(views = number * 1_204L, likes = number * 31L),
                    hasMusic = number == read + 2,
                ),
                downloadState = if (number in downloaded) Download.State.DOWNLOADED else Download.State.NOT_DOWNLOADED,
            )
        }

    private val store = ExtensionStore(
        indexUrl = "https://neiro.invalid/store",
        name = "Bookshop",
        badgeLabel = "Bookshop",
        signingKey = "",
        contact = ExtensionStore.Contact("https://neiro.invalid", null),
        isLegacy = false,
        extensionListUrl = null,
        iconUrl = null,
    )

    private val otherStore = store.copy(indexUrl = "https://neiro.invalid/other", name = "Corner Shop of Rare Finds")

    private fun offer(id: Long, name: String, language: String, store: ExtensionStore) = Extension.Available(
        name = name,
        pkgName = "offer.$id",
        versionName = "1.7.1",
        versionCode = 1,
        libVersion = 1.7,
        lang = language,
        contentWarning = ContentWarning.SAFE,
        sources = listOf(Extension.Available.Source(id * 100, language, name, "")),
        apkUrl = "",
        iconUrl = "https://neiro.invalid/icon/$id",
        store = store,
    )

    /** Of "book" there are some here and elsewhere, of "harbour" none but in the store left out. */
    private val offers = listOf(
        offer(20, "Bookworm", "en", store),
        offer(21, "Old Books", "fr", store),
        offer(22, "Bücher und Books", "de", store),
        offer(23, "Book Barge", "en", otherStore),
        offer(24, "Bookend", "en", otherStore),
        offer(25, "Night Harbour", "en", otherStore),
    )

    private fun extension(id: Long, name: String, vararg languages: String, hasUpdate: Boolean = false) =
        Extension.Loaded(
            name = name,
            pkgName = "shelf.$id",
            versionName = "1.7.1",
            versionCode = 1,
            libVersion = 1.7,
            lang = languages.singleOrNull() ?: "all",
            contentWarning = if (id == 5L) ContentWarning.MIXED else ContentWarning.SAFE,
            isShared = true,
            signatures = emptyList(),
            pkgFactory = null,
            sources = languages.mapIndexed { at, language -> StubSource(id * 100 + at, language, name) },
            hasUpdate = hasUpdate,
            store = store,
        )

    /** Two of the four updates are of extensions the list doesn't have: one in another language, one that can't load. */
    val browse: BrowseHomeState = run {
        val loaded = listOf(
            extension(1, "The Lending Library", "en", hasUpdate = true),
            extension(2, "Quayside Books", "en"),
            extension(3, "Reading Room for Travellers on the Night Train", "en", "fr", "ja", "de", hasUpdate = true),
            extension(4, "貸本屋", "ja", hasUpdate = true),
            extension(5, "Cabinet de lecture", "fr"),
            extension(6, "Atlas", "en"),
        )
        val broken = Extension.NotLoaded(
            name = "Old Annex",
            pkgName = "shelf.7",
            versionName = "1.2.3",
            versionCode = 1,
            isShared = true,
            contentWarning = ContentWarning.SAFE,
            signatures = emptyList(),
            hasUpdate = true,
            store = store,
            reason = Extension.NotLoaded.Reason.UnsupportedLibVersion,
        )
        val sources = loaded.flatMap { extension ->
            extension.sources.map { Source(it.id, it.language, it.name, supportsLatest = true, isStub = false) }
        }
        val extensionOf = loaded.flatMap { extension ->
            extension.sources.map { it.id to (extension.pkgName to extension.name) }
        }.toMap()
        val languages = setOf("en", "fr")
        BrowseHomeState(
            isLoading = false,
            sources = sources,
            extensionOf = extensionOf,
            languageOrder = listOf("en", "fr"),
            entryOf = entriesBySource(
                groupSources(sources, extensionOf, languages + "ja" + "de", emptySet(), null, listOf("en", "fr")),
            ),
            loaded = loaded.associateBy { it.pkgName },
            installed = loaded + broken,
            hasSources = true,
            allOffers = offers,
            offers = offers.filter { it.store == store },
            stores = listOf(store, otherStore),
            hiddenStores = setOf(otherStore.indexUrl),
            enabledLanguages = languages,
            pinned = sources.filter { it.id == 100L || it.id == 500L },
        )
    }

    /** [state] with All languages on, English and French being those from before. */
    private fun all(state: BrowseHomeState) = state.copy(
        languageOrder = listOf("en", "fr", "de", "ja", "all"),
        enabledLanguages = setOf("en", "fr", "de", "ja", "all"),
        languagesBefore = setOf("en", "fr"),
    )

    val browseAll get() = all(browse)
    val browseStoresAll get() = all(browseStores)

    /** Many more languages than there is room for. */
    val browseLanguages = browse.copy(
        available = "de es es-419 pt-BR ja ko zh-Hans ar vi id it pl th all".split(' ')
            .flatMapIndexed { at, language ->
                List(100 - at * 7) { offer(1_000L * at + it + 900, "", language, store) }
            },
    )

    /** Nothing installed, and all but one of many stores shown. */
    val browseStores = browse.copy(
        hasSources = false,
        installed = emptyList(),
        sources = emptyList(),
        offers = offers,
        browsableOffers = offers,
        stores =
        browse.stores + listOf("The Harbour Lending Library", "Night Train Reading Room").mapIndexed { at, name ->
            store.copy(indexUrl = "https://neiro.invalid/store/$at", name = name)
        },
        hiddenStores = setOf("https://neiro.invalid/store/1"),
    )

    val browseUpdating = browse.copy(
        steps = mapOf(
            "shelf.1" to InstallStep.Pending,
            "shelf.3" to InstallStep.Pending,
            "shelf.4" to InstallStep.Pending,
            "shelf.7" to InstallStep.Installing,
        ),
    )

    /** Whether [text] is, or has, one of the names here: those may be longer than their place. */
    fun isName(text: String): Boolean = (
        titles + names.filter { it.isNotEmpty() }.map { it.take(40) } + categories.map { it.name } +
            browse.installed.map { it.name } + browse.allOffers.map { it.name } + browse.stores.map { it.name } +
            reading.genre!!.first() +
            reading.description!!.take(40) + reading.altTitles!!.first()
        ).any { it in text }

    /** Puts the library into the [app]'s database, for what the app looks up itself. */
    fun fill(app: Application) = runBlocking {
        TestDatabase(app.getDatabasePath("tachiyomi.db").apply { parentFile!!.mkdirs() }).use { db ->
            categories.forEach { db.category(it.id, it.name) }
            // Not in the library, or every screen would say that its source is missing
            db.manga(sourceless.id, sourceless.url, source = sourceless.source, favorite = false)
            db.exec("UPDATE manga SET remote_memo = CAST('{}' AS BLOB) WHERE id = ?", sourceless.id)
            library.forEach { item ->
                val series = item.libraryManga.manga
                // The app's own local source: any other would be missing
                db.manga(series.id, series.url, source = 0, favorite = series.id != found.id)
                db.exec(
                    """
                    UPDATE manga SET remote_title = ?, remote_cover = ?, remote_trackers = ?, remote_memo = CAST('{}' AS BLOB)
                    WHERE id = ?
                    """,
                    series.title,
                    series.thumbnailUrl,
                    """{"myanimelist":"1","anilist":"2","mangaupdates":"7"}""",
                    series.id,
                )
                db.exec("INSERT INTO manga_category VALUES (?, ?)", series.id, item.libraryManga.categories.single())
            }
            listOf(
                chapters(reading, READING, READ),
                chapters(sourceless, READING, READ),
                chapters(found, FOUND, 0),
                chapters(long, FOUND, 0),
            ).flatten().forEach { (chapter) ->
                db.exec(
                    """
                    INSERT INTO chapter(id, manga_id, remote_url, remote_name, remote_number, remote_scanlators,
                        remote_order, remote_memo, remote_content_access, remote_stats, remote_has_music, user_read,
                        user_bookmark, user_last_page_read, state_date_fetch)
                    VALUES (?, ?, ?, ?, ?, '[]', ?, CAST('{}' AS BLOB), 0, '{}', 0, ?, 0, ?, 0)
                    """,
                    chapter.id,
                    chapter.mangaId,
                    chapter.url,
                    chapter.name,
                    chapter.number.toString(),
                    chapter.sourceOrder,
                    if (chapter.read) 1 else 0,
                    chapter.lastPageRead,
                )
                if (chapter.mangaId != reading.id || chapter.chapterNumber > READ + 1) return@forEach
                val at = now - 2.hours - (READ + 1 - chapter.chapterNumber.toInt()).days
                db.exec(
                    "INSERT INTO history(manga_id, chapter_id, read_at, read_duration) VALUES (?, ?, ?, 60000)",
                    chapter.mangaId,
                    chapter.id,
                    at.toEpochMilliseconds(),
                )
            }
        }
        // As if its extension were installed
        val sources = app.appGraph.sourceManager
        val _ = sources.getAll()
        val all = sources.javaClass.getDeclaredField("sourcesMapFlow").apply { isAccessible = true }.get(sources)
        @Suppress("UNCHECKED_CAST")
        (all as MutableStateFlow<Map<Long, Any>?>).update { it!! + (source.id to source) }
    }

    const val READING = 24
    const val READ = 14
    const val FOUND = 5
}
