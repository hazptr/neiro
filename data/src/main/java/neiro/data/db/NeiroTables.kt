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

    /** In setup order: a table comes after the tables it has a [Ref.Parent] on. */
    val all: List<NeiroTable> = listOf(SourceMigrator)

    /** Tables of older builds, dropped at setup. */
    val legacy: List<String> = emptyList()
}
