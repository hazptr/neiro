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

    /**
     * A series' related titles section: the source's own list (keyword '', since a key column can't be NULL) or the
     * first page of a keyword search, with its fetch time and how many titles it had. A cache: a new version starts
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

    /** In setup order: a table comes after the tables it has a [Ref.Parent] on. */
    val all: List<NeiroTable> = listOf(SourceMigrator, SeriesSetting, RelatedSection, RelatedTitle)

    /** Tables of older builds, dropped at setup. */
    val legacy: List<String> = listOf(
        // Related titles as one JSON list per series and query (until the section and title tables)
        "neiro_related_titles",
    )
}
