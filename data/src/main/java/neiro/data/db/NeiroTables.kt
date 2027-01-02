package neiro.data.db

/** Every Neiro table in Mihon's database. */
object NeiroTables {

    /** The highest source migrator version each entry went through, per extension package. */
    val SourceMigrator = NeiroTable(
        name = "neiro_source_migrator",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_source_migrator(
                manga_id INTEGER NOT NULL,
                extension TEXT NOT NULL,
                version INTEGER NOT NULL,
                PRIMARY KEY(manga_id, extension)
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
        // Holds what the migrators did, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /** A series' own Neiro settings, one row per setting, by Mihon's key for the series. */
    val SeriesSetting = NeiroTable(
        name = "neiro_series_setting",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_series_setting(
                source_id INTEGER NOT NULL,
                url TEXT NOT NULL,
                name TEXT NOT NULL,
                value TEXT NOT NULL,
                PRIMARY KEY(source_id, url, name)
            ) WITHOUT ROWID
        """.trimIndent(),
        refs = listOf(Ref.MangaKey("source_id", "url")),
        // The user's choices, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /** What the user changed of a series' details, all fields in one JSON object (`neiro.details.SeriesEdits`). */
    val SeriesEdit = NeiroTable(
        name = "neiro_series_edit",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_series_edit(
                manga_id INTEGER NOT NULL PRIMARY KEY,
                edits TEXT NOT NULL
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
        // The user's own words, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /**
     * A series' related titles section: the source's own list (keyword '', since a key column can't be NULL) or the
     * first page of a keyword search, with how many titles it had. `fetched_at` is not read;
     * it goes when the table changes for another reason, since that empties it. A cache: a new version starts
     * empty and each series fetches again. The parent of [RelatedTitle], so it is upserted, never replaced.
     */
    val RelatedSection = NeiroTable(
        name = "neiro_related_section",
        version = 2,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_related_section(
                manga_id INTEGER NOT NULL,
                keyword TEXT NOT NULL,
                fetched_at INTEGER NOT NULL,
                title_count INTEGER NOT NULL,
                PRIMARY KEY(manga_id, keyword)
            ) WITHOUT ROWID
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * A section's titles by position, each the entry it linked with that entry's source and url: a link goes with its
     * section and with its entry, and a read matches all three, so an entry moved in place counts as gone too.
     */
    val RelatedTitle = NeiroTable(
        name = "neiro_related_title",
        version = 2,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_related_title(
                manga_id INTEGER NOT NULL,
                keyword TEXT NOT NULL,
                position INTEGER NOT NULL,
                related_id INTEGER NOT NULL,
                related_source INTEGER NOT NULL,
                related_url TEXT NOT NULL,
                PRIMARY KEY(manga_id, keyword, position)
            ) WITHOUT ROWID
        """.trimIndent(),
        indexes = listOf("CREATE INDEX IF NOT EXISTS neiro_related_title_related ON neiro_related_title(related_id)"),
        refs = listOf(Ref.Parent(RelatedSection, listOf("manga_id", "keyword")), Ref.Manga("related_id")),
    )

    /**
     * A downloaded chapter kept in its series' chapter list though its source doesn't list it, by Mihon's key for the
     * series and the chapter's URL (the chapter's row goes while the record is [hidden]): [origin], the source a
     * migration brought it from; [pending], its download still has a name other chapters may share; [hidden], the
     * chapter as it was when it left the list (JSON), null while it is in the list; [file], the name its download has
     * when none of its own (a match whose chapter left the list before the row went).
     */
    val KeptChapter = NeiroTable(
        name = "neiro_kept_chapter",
        version = 2,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_kept_chapter(
                source_id INTEGER NOT NULL,
                url TEXT NOT NULL,
                chapter_url TEXT NOT NULL,
                origin TEXT,
                pending INTEGER NOT NULL,
                hidden TEXT,
                file TEXT,
                PRIMARY KEY(source_id, url, chapter_url)
            ) WITHOUT ROWID
        """.trimIndent(),
        refs = listOf(Ref.MangaKey("source_id", "url")),
        // Records of downloads that nothing can fetch again
        onNewVersion = NewVersion.Migrate { from ->
            if (from < 2) execute("ALTER TABLE neiro_kept_chapter ADD COLUMN file TEXT")
        },
    )

    /**
     * The download moves whose journal may still be in a download folder, by journal [id]: [entry], the folders and
     * the progress of the rows (JSON). Written before the journal file, so a recovery knows its journals.
     */
    val OpenJournal = NeiroTable(
        name = "neiro_open_journal",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_open_journal(
                id TEXT NOT NULL PRIMARY KEY,
                entry TEXT NOT NULL
            ) WITHOUT ROWID
        """.trimIndent(),
        // Moves still to finish, which nothing else records
        onNewVersion = NewVersion.Migrate { },
    )

    /**
     * A category nested under another: one row per child, `parent_id` its parent. A row goes when either category
     * does, so a deleted parent's children are top-level again.
     */
    val CategoryParent = NeiroTable(
        name = "neiro_category_parent",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_category_parent(
                category_id INTEGER NOT NULL PRIMARY KEY,
                parent_id INTEGER NOT NULL
            )
        """.trimIndent(),
        indexes = listOf(
            "CREATE INDEX IF NOT EXISTS neiro_category_parent_parent ON neiro_category_parent(parent_id)",
        ),
        refs = listOf(Ref.Category("category_id"), Ref.Category("parent_id")),
        // The user's choices, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /**
     * A library view's lock: [hidden] 0, locked (its tile shows a padlock until unlocked), or 1, hidden (no tile until
     * revealed). A row goes with its category.
     */
    val CategoryLock = NeiroTable(
        name = "neiro_category_lock",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_category_lock(
                category_id INTEGER NOT NULL PRIMARY KEY,
                hidden INTEGER NOT NULL
            )
        """.trimIndent(),
        refs = listOf(Ref.Category("category_id")),
        // The user's choices, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /**
     * A library update, `neiro.updates.UpdateStore`: what started it (`cause`), its WorkManager id (`work`), its
     * `state`, why the system stopped it (`reason`), and the time it ran for up to `resumed_at` (`active_ms`). The
     * parent of [UpdateResult]. State of this device, so a new version starts empty.
     */
    val UpdateRun = NeiroTable(
        name = "neiro_update_run",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_update_run(
                run_id INTEGER NOT NULL PRIMARY KEY,
                cause INTEGER NOT NULL,
                work TEXT NOT NULL,
                state INTEGER NOT NULL,
                reason INTEGER,
                started_at INTEGER NOT NULL,
                resumed_at INTEGER NOT NULL,
                active_ms INTEGER NOT NULL
            )
        """.trimIndent(),
    )

    /**
     * What a library update did with a series: still to check, updated, failed or skipped (`status`), the error or skip
     * reason (`detail`) and its new chapters. Every queued series has a row from the start of the update.
     */
    val UpdateResult = NeiroTable(
        name = "neiro_update_result",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_update_result(
                run_id INTEGER NOT NULL,
                manga_id INTEGER NOT NULL,
                status INTEGER NOT NULL,
                detail TEXT,
                new_chapters INTEGER NOT NULL,
                PRIMARY KEY(run_id, manga_id)
            ) WITHOUT ROWID
        """.trimIndent(),
        indexes = listOf("CREATE INDEX IF NOT EXISTS neiro_update_result_manga ON neiro_update_result(manga_id)"),
        refs = listOf(Ref.Parent(UpdateRun, listOf("run_id")), Ref.Manga("manga_id")),
    )

    /** A series' latest result over all library updates, its failed updates in a row and when it was. */
    val UpdateLast = NeiroTable(
        name = "neiro_update_last",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_update_last(
                manga_id INTEGER NOT NULL PRIMARY KEY,
                status INTEGER NOT NULL,
                detail TEXT,
                failures INTEGER NOT NULL,
                at INTEGER NOT NULL
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /** The series whose source names tracker ids and has none for them, `neiro.track.SourceAsked`. */
    val SourceAsked = NeiroTable(
        name = "neiro_source_asked",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_source_asked(
                manga_id INTEGER NOT NULL PRIMARY KEY
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * The entry of MangaBaka the ids of a series lead to (`neiro.track.Identity`): what it was asked `about`, the `ids`
     * that entry has on the trackers (JSON, none when it knows none) and when. It can be asked again.
     */
    val SeriesWork = NeiroTable(
        name = "neiro_series_work",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_series_work(
                manga_id INTEGER NOT NULL PRIMARY KEY,
                about INTEGER NOT NULL,
                ids TEXT NOT NULL,
                at INTEGER NOT NULL
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * What MangaBaka has under the names of a series (`neiro.track.Identity`): the `name` it was asked about, its
     * `matches` (JSON) and when.
     */
    val TitleMatch = NeiroTable(
        name = "neiro_title_match",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_title_match(
                manga_id INTEGER NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                matches TEXT NOT NULL,
                at INTEGER NOT NULL
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * The series of the last scan of the library (`neiro.track.ScanStore`), in their order (`turn`): the `step` one is
     * at, or, once that is null, its `result` with the `reason`, the tracker that is about and that one's `words`.
     * `source_failed_at`: when its source last gave no answer. `door`: what the user asked for it by, a
     * `neiro.track.TrackDoor`.
     */
    val ScanSeries = NeiroTable(
        name = "neiro_scan_series",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_scan_series(
                manga_id INTEGER NOT NULL PRIMARY KEY,
                turn INTEGER NOT NULL,
                step INTEGER,
                result TEXT,
                reason TEXT,
                tracker_id INTEGER,
                words TEXT,
                source_failed_at INTEGER,
                door INTEGER
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * How a series tracked by itself, or that can be, stands with each tracker (`neiro.track.ScanStore`). For one it was
     * linked to: the entry (`remote_id`), whose id that was (`basis`), the `account` it was, and how it was `added` (JSON)
     * if it is new on the user's list.
     */
    val ScanTracker = NeiroTable(
        name = "neiro_scan_tracker",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_scan_tracker(
                manga_id INTEGER NOT NULL,
                tracker_id INTEGER NOT NULL,
                state TEXT NOT NULL,
                basis TEXT,
                remote_id INTEGER,
                account INTEGER,
                added TEXT,
                at INTEGER NOT NULL,
                PRIMARY KEY(manga_id, tracker_id)
            ) WITHOUT ROWID
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * The page a series was left on, for Home (`neiro.home.SavedPages`): the picture (`file`, empty for a long strip) in
     * the cache and its size (`bytes`), the chapter, how much of it was read (`share`, 0 to 1), the part of the picture
     * that is page (`crop`) and where the reader was: Mihon's last page (`page`) and, in a long strip, the topmost page
     * on screen (`top_page`) and how much of it had scrolled off (`top_offset`). A cache: a new version starts empty.
     */
    val HomePage = NeiroTable(
        name = "neiro_home_page",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_home_page(
                manga_id INTEGER NOT NULL PRIMARY KEY,
                chapter_id INTEGER NOT NULL,
                share REAL NOT NULL,
                page INTEGER NOT NULL,
                top_page INTEGER,
                top_offset REAL,
                crop TEXT NOT NULL,
                file TEXT NOT NULL,
                bytes INTEGER NOT NULL,
                saved_at INTEGER NOT NULL
            )
        """.trimIndent(),
        refs = listOf(Ref.Manga("manga_id")),
    )

    /**
     * A series that was read, for its [ReadSitting]s (`neiro.readinglog.ReadingLog`): Mihon's key for it and its details
     * as last known (`genres` a JSON list). No ref: it keeps its past when Mihon's row goes.
     */
    val ReadSeries = NeiroTable(
        name = "neiro_read_series",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_read_series(
                id INTEGER NOT NULL PRIMARY KEY,
                source_id INTEGER NOT NULL,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                author TEXT,
                artist TEXT,
                genres TEXT,
                cover TEXT,
                UNIQUE(source_id, url)
            )
        """.trimIndent(),
        // The user's past, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /**
     * A sitting with a chapter of the [ReadSeries] `series_id`: its start (epoch ms, the key: nobody starts two at once,
     * and a period is a range of it), the UTC offset then (minutes), the time read (ms), how many different pages were
     * shown and whether the last was reached. `number`, `language` and `scanlators` (a JSON list) are as the source gave
     * them.
     */
    val ReadSitting = NeiroTable(
        name = "neiro_read_sitting",
        version = 1,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_read_sitting(
                started_at INTEGER NOT NULL PRIMARY KEY,
                series_id INTEGER NOT NULL,
                chapter_url TEXT NOT NULL,
                number TEXT,
                language TEXT,
                scanlators TEXT,
                utc_offset INTEGER NOT NULL,
                duration INTEGER NOT NULL,
                pages INTEGER NOT NULL,
                finished INTEGER NOT NULL
            )
        """.trimIndent(),
        // The user's past, which nothing can fetch again
        onNewVersion = NewVersion.Migrate { },
    )

    /**
     * Which chapter a downloaded file is, `neiro.downloads.DownloadIndex`: `folder` is "source/series" in lower case,
     * `name` without `.cbz` and `key` that in lower case, `known` how it is known. The three address columns are null
     * for a name that fits several chapters or none; with several, `may_be` has the series they are of (JSON, "source url"
     * each), null when an older version wrote it. No refs: files outlive the rows of their chapters, and an address brings
     * them back.
     */
    val Download = NeiroTable(
        name = "neiro_download",
        version = 2,
        create = """
            CREATE TABLE IF NOT EXISTS neiro_download(
                folder TEXT NOT NULL,
                key TEXT NOT NULL,
                name TEXT NOT NULL,
                known INTEGER NOT NULL,
                source_id INTEGER,
                url TEXT,
                chapter_url TEXT,
                may_be TEXT,
                PRIMARY KEY(folder, key)
            ) WITHOUT ROWID
        """.trimIndent(),
        // What the names of files don't tell
        onNewVersion = NewVersion.Migrate { from ->
            if (from < 2) execute("ALTER TABLE neiro_download ADD COLUMN may_be TEXT")
        },
    )

    /** In setup order: a table comes after the tables it has a [Ref.Parent] on. */
    val all: List<NeiroTable> = listOf(
        SourceMigrator,
        SeriesSetting,
        SeriesEdit,
        RelatedSection,
        RelatedTitle,
        KeptChapter,
        OpenJournal,
        CategoryParent,
        CategoryLock,
        UpdateRun,
        UpdateResult,
        UpdateLast,
        SourceAsked,
        SeriesWork,
        TitleMatch,
        ScanSeries,
        ScanTracker,
        HomePage,
        ReadSeries,
        ReadSitting,
        Download,
    )

    /** Tables of older builds, dropped at setup. */
    val legacy: List<String> = listOf(
        // Related titles as one JSON list per series and query (until the section and title tables)
        "neiro_related_titles",
        // The pictures of categories (until 0.21.3.42)
        "neiro_category_image",
    )
}
