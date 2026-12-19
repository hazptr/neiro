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

    /** In setup order: a table comes after the tables it has a [Ref.Parent] on. */
    val all: List<NeiroTable> = listOf(SourceMigrator, SeriesSetting)

    /** Tables of older builds, dropped at setup. */
    val legacy: List<String> = emptyList()
}
