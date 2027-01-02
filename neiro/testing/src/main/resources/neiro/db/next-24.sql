-- A library as 0.21.3.50 and Next 24 leave it: Mihon's schema at version 25 with Neiro's tables, and rows in each
CREATE TABLE category(
    id INTEGER NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    `order` INTEGER NOT NULL UNIQUE,
    flags INTEGER NOT NULL
);
CREATE TABLE chapter(
    id INTEGER NOT NULL PRIMARY KEY,
    manga_id INTEGER NOT NULL,
    remote_url TEXT NOT NULL,
    remote_name TEXT NOT NULL,
    remote_scanlators TEXT NOT NULL,
    remote_volume TEXT,
    remote_number TEXT,
    remote_date_upload INTEGER,
    remote_order INTEGER NOT NULL,
    remote_memo BLOB NOT NULL,
    remote_language TEXT,
    remote_content_access INTEGER NOT NULL,
    remote_unlock_at INTEGER,
    remote_note TEXT,
    remote_thumbnail TEXT,
    remote_stats TEXT NOT NULL,
    remote_has_music INTEGER NOT NULL,
    user_read INTEGER NOT NULL,
    user_bookmark INTEGER NOT NULL,
    user_last_page_read INTEGER NOT NULL,
    state_date_fetch INTEGER NOT NULL,
    UNIQUE(manga_id, remote_url),
    FOREIGN KEY(manga_id) REFERENCES manga (id)
    ON DELETE CASCADE
);
CREATE TABLE excluded_scanlator(
    manga_id INTEGER NOT NULL,
    scanlator TEXT NOT NULL,
    UNIQUE(manga_id, scanlator),
    FOREIGN KEY(manga_id) REFERENCES manga (id)
    ON DELETE CASCADE
);
CREATE TABLE extension_store(
    index_url TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    badge_label TEXT NOT NULL,
    signing_key TEXT NOT NULL,
    contact_website TEXT NOT NULL,
    contact_discord TEXT,
    is_legacy INTEGER NOT NULL,
    extension_list_url TEXT,
    icon_url TEXT
);
CREATE TABLE history(
    id INTEGER NOT NULL PRIMARY KEY,
    manga_id INTEGER NOT NULL,
    chapter_id INTEGER NOT NULL UNIQUE,
    read_at INTEGER,
    read_duration INTEGER NOT NULL,
    FOREIGN KEY(manga_id) REFERENCES manga (id)
    ON DELETE CASCADE,
    FOREIGN KEY(chapter_id) REFERENCES chapter (id)
    ON DELETE CASCADE
);
CREATE TABLE manga(
    id INTEGER NOT NULL PRIMARY KEY,
    source_id INTEGER NOT NULL,
    remote_url TEXT NOT NULL,
    remote_title TEXT NOT NULL,
    remote_author TEXT,
    remote_artist TEXT,
    remote_description TEXT,
    remote_genre TEXT,
    remote_status INTEGER NOT NULL,
    remote_cover TEXT,
    remote_update_strategy INTEGER NOT NULL,
    remote_memo BLOB NOT NULL,
    remote_alt_titles TEXT NOT NULL,
    remote_banner TEXT,
    remote_language TEXT,
    remote_original_language TEXT,
    remote_content_rating INTEGER,
    remote_rating TEXT,
    remote_reading_mode INTEGER,
    remote_external_links TEXT NOT NULL,
    remote_extra_info TEXT NOT NULL,
    remote_trackers TEXT NOT NULL,
    remote_stats TEXT NOT NULL,
    user_favorite_at INTEGER,
    user_notes TEXT NOT NULL,
    user_reader_flags INTEGER NOT NULL,
    user_chapter_flags INTEGER NOT NULL,
    state_chapter_last_update INTEGER,
    state_chapter_next_update INTEGER,
    state_chapter_fetch_interval INTEGER NOT NULL,
    state_cover_last_modified INTEGER,
    state_initialized INTEGER NOT NULL,
    UNIQUE(source_id, remote_url)
);
CREATE TABLE manga_category(
    manga_id INTEGER NOT NULL,
    category_id INTEGER NOT NULL,
    UNIQUE(manga_id, category_id),
    FOREIGN KEY(category_id) REFERENCES category (id)
    ON DELETE CASCADE,
    FOREIGN KEY(manga_id) REFERENCES manga (id)
    ON DELETE CASCADE
);
CREATE TABLE manga_track(
    id INTEGER NOT NULL PRIMARY KEY,
    manga_id INTEGER NOT NULL,
    tracker_id INTEGER NOT NULL,
    remote_id INTEGER NOT NULL,
    remote_url TEXT NOT NULL,
    library_id INTEGER,
    title TEXT NOT NULL,
    last_chapter_read REAL NOT NULL,
    total_chapters INTEGER NOT NULL,
    status INTEGER NOT NULL,
    score REAL NOT NULL,
    start_date TEXT,
    finish_date TEXT,
    private INTEGER NOT NULL DEFAULT 0,
    UNIQUE (manga_id, tracker_id),
    FOREIGN KEY(manga_id) REFERENCES manga (id)
    ON DELETE CASCADE
);
CREATE TABLE source(
    id INTEGER NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    language TEXT NOT NULL
);
CREATE VIEW historyView AS
SELECT
    history.id AS id,
    manga.id AS mangaId,
    chapter.id AS chapterId,
    manga.remote_title AS title,
    manga.remote_cover AS thumbnailUrl,
    manga.source_id AS sourceId,
    manga.user_favorite_at IS NOT NULL AS favorite,
    manga.state_cover_last_modified AS coverLastModified,
    chapter.remote_number AS chapterNumber,
    history.read_at AS readAt,
    history.read_duration AS readDuration,
    max_read.read_at AS maxReadAt,
    max_read.chapter_id AS maxReadAtChapterId
FROM manga
JOIN chapter
ON manga.id = chapter.manga_id
JOIN history
ON chapter.id = history.chapter_id
JOIN (
    SELECT manga_id, chapter_id, MAX(read_at) AS read_at
    FROM history
    GROUP BY manga_id
) AS max_read
ON chapter.manga_id = max_read.manga_id;
CREATE VIEW libraryView AS
SELECT
    M.*,
    coalesce(C.total, 0) AS totalCount,
    coalesce(C.readCount, 0) AS readCount,
    C.latestUpload AS latestUpload,
    C.fetchedAt AS chapterFetchedAt,
    -- Joining history to every chapter is the slowest part of the query, and only entries with excluded
    -- scanlators need the chapters to leave theirs out
    CASE WHEN EXISTS (SELECT 0 FROM excluded_scanlator WHERE excluded_scanlator.manga_id = M.id)
    THEN (
        SELECT max(history.read_at)
        FROM history
        JOIN chapter
        ON chapter.id = history.chapter_id
        WHERE history.manga_id = M.id
        AND EXISTS (
            SELECT 1
            FROM chapter EC
            JOIN json_each(iif(json_array_length(EC.remote_scanlators) = 0, '[""]', EC.remote_scanlators)) S
            WHERE EC.id = chapter.id
            AND S.value NOT IN (SELECT scanlator FROM excluded_scanlator ES WHERE ES.manga_id = EC.manga_id)
        )
    )
    ELSE (SELECT max(history.read_at) FROM history WHERE history.manga_id = M.id)
    END AS lastRead,
    coalesce(C.bookmarkCount, 0) AS bookmarkCount,
    coalesce(MC.categories, '0') AS categories
FROM manga M
LEFT JOIN (
    SELECT
        chapter.manga_id,
        count(*) AS total,
        sum(user_read) AS readCount,
        max(chapter.remote_date_upload) AS latestUpload,
        max(chapter.state_date_fetch) AS fetchedAt,
        sum(chapter.user_bookmark) AS bookmarkCount
    FROM chapter
    WHERE EXISTS (
        SELECT 1
        FROM chapter EC
        JOIN json_each(iif(json_array_length(EC.remote_scanlators) = 0, '[""]', EC.remote_scanlators)) S
        WHERE EC.id = chapter.id
        AND S.value NOT IN (SELECT scanlator FROM excluded_scanlator ES WHERE ES.manga_id = EC.manga_id)
    )
    AND chapter.manga_id IN (SELECT id FROM manga WHERE user_favorite_at IS NOT NULL)
    GROUP BY chapter.manga_id
) AS C
ON M.id = C.manga_id
LEFT JOIN (
    SELECT manga_id, group_concat(category_id) AS categories
    FROM manga_category
    WHERE manga_id IN (SELECT id FROM manga WHERE user_favorite_at IS NOT NULL)
    GROUP BY manga_id
) AS MC
ON MC.manga_id = M.id
WHERE M.user_favorite_at IS NOT NULL;
CREATE VIEW updatesView AS
SELECT
    manga.id AS mangaId,
    manga.remote_title AS mangaTitle,
    chapter.id AS chapterId,
    chapter.remote_name AS chapterName,
    chapter.remote_scanlators AS scanlators,
    chapter.remote_url AS chapterUrl,
    chapter.user_read AS read,
    chapter.user_bookmark AS bookmark,
    chapter.user_last_page_read AS lastPageRead,
    manga.source_id AS sourceId,
    manga.user_favorite_at IS NOT NULL AS favorite,
    manga.remote_cover AS thumbnailUrl,
    manga.state_cover_last_modified AS coverLastModified,
    chapter.remote_date_upload AS dateUpload,
    chapter.state_date_fetch AS dateFetch,
    -- Set when every scanlator the chapter names is excluded
    (
        SELECT min(ES.scanlator)
        FROM chapter EC
        JOIN json_each(iif(json_array_length(EC.remote_scanlators) = 0, '[""]', EC.remote_scanlators)) S
        JOIN excluded_scanlator ES ON ES.manga_id = EC.manga_id AND ES.scanlator = S.value
        WHERE EC.id = chapter.id
        HAVING count(*) = max(1, json_array_length(EC.remote_scanlators))
    ) AS excludedScanlator
FROM manga JOIN chapter
ON manga.id = chapter.manga_id
WHERE user_favorite_at IS NOT NULL
AND state_date_fetch > user_favorite_at
ORDER BY state_date_fetch DESC;
CREATE TRIGGER system_category_delete_trigger BEFORE DELETE
ON category
BEGIN SELECT CASE
    WHEN old.id <= 0 THEN
        RAISE(ABORT, "System category can't be deleted")
    END;
END;
CREATE INDEX chapter_state_date_fetch_index ON chapter(state_date_fetch);
CREATE INDEX chapter_unread_state_date_fetch_index ON chapter(state_date_fetch) WHERE user_read = 0;
CREATE INDEX history_manga_id_index ON history(manga_id);
CREATE INDEX history_read_at_index ON history(read_at);
CREATE INDEX manga_user_favorite_at_index ON manga(user_favorite_at) WHERE user_favorite_at IS NOT NULL;
CREATE INDEX manga_category_category_id_index ON manga_category(category_id);
CREATE INDEX manga_track_tracker_id_remote_id_index ON manga_track(tracker_id, remote_id);
CREATE TABLE neiro_schema(name TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL);
CREATE TABLE neiro_source_migrator(
    manga_id INTEGER NOT NULL,
    extension TEXT NOT NULL,
    version INTEGER NOT NULL,
    PRIMARY KEY(manga_id, extension)
);
CREATE TABLE neiro_series_setting(
    source_id INTEGER NOT NULL,
    url TEXT NOT NULL,
    name TEXT NOT NULL,
    value TEXT NOT NULL,
    PRIMARY KEY(source_id, url, name)
) WITHOUT ROWID;
CREATE TABLE neiro_series_edit(
    manga_id INTEGER NOT NULL PRIMARY KEY,
    edits TEXT NOT NULL
);
CREATE TABLE neiro_related_section(
    manga_id INTEGER NOT NULL,
    keyword TEXT NOT NULL,
    fetched_at INTEGER NOT NULL,
    title_count INTEGER NOT NULL,
    PRIMARY KEY(manga_id, keyword)
) WITHOUT ROWID;
CREATE TABLE neiro_related_title(
    manga_id INTEGER NOT NULL,
    keyword TEXT NOT NULL,
    position INTEGER NOT NULL,
    related_id INTEGER NOT NULL,
    related_source INTEGER NOT NULL,
    related_url TEXT NOT NULL,
    PRIMARY KEY(manga_id, keyword, position)
) WITHOUT ROWID;
CREATE INDEX neiro_related_title_related ON neiro_related_title(related_id);
CREATE TABLE neiro_kept_chapter(
    source_id INTEGER NOT NULL,
    url TEXT NOT NULL,
    chapter_url TEXT NOT NULL,
    origin TEXT,
    pending INTEGER NOT NULL,
    hidden TEXT,
    file TEXT,
    PRIMARY KEY(source_id, url, chapter_url)
) WITHOUT ROWID;
CREATE TABLE neiro_open_journal(
    id TEXT NOT NULL PRIMARY KEY,
    entry TEXT NOT NULL
) WITHOUT ROWID;
CREATE TABLE neiro_category_parent(
    category_id INTEGER NOT NULL PRIMARY KEY,
    parent_id INTEGER NOT NULL
);
CREATE INDEX neiro_category_parent_parent ON neiro_category_parent(parent_id);
CREATE TABLE neiro_category_lock(
    category_id INTEGER NOT NULL PRIMARY KEY,
    hidden INTEGER NOT NULL
);
CREATE TABLE neiro_update_run(
    run_id INTEGER NOT NULL PRIMARY KEY,
    cause INTEGER NOT NULL,
    work TEXT NOT NULL,
    state INTEGER NOT NULL,
    reason INTEGER,
    started_at INTEGER NOT NULL,
    resumed_at INTEGER NOT NULL,
    active_ms INTEGER NOT NULL
);
CREATE TABLE neiro_update_result(
    run_id INTEGER NOT NULL,
    manga_id INTEGER NOT NULL,
    status INTEGER NOT NULL,
    detail TEXT,
    new_chapters INTEGER NOT NULL,
    PRIMARY KEY(run_id, manga_id)
) WITHOUT ROWID;
CREATE INDEX neiro_update_result_manga ON neiro_update_result(manga_id);
CREATE TABLE neiro_update_last(
    manga_id INTEGER NOT NULL PRIMARY KEY,
    status INTEGER NOT NULL,
    detail TEXT,
    failures INTEGER NOT NULL,
    at INTEGER NOT NULL
);
CREATE TABLE neiro_source_asked(
    manga_id INTEGER NOT NULL PRIMARY KEY
);
CREATE TABLE neiro_title_match(
    manga_id INTEGER NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    matches TEXT NOT NULL,
    at INTEGER NOT NULL
);
CREATE TABLE neiro_scan_series(
    manga_id INTEGER NOT NULL PRIMARY KEY,
    turn INTEGER NOT NULL,
    step INTEGER,
    result TEXT,
    reason TEXT,
    tracker_id INTEGER,
    words TEXT,
    source_failed_at INTEGER,
    door INTEGER
);
CREATE TABLE neiro_scan_tracker(
    manga_id INTEGER NOT NULL,
    tracker_id INTEGER NOT NULL,
    state TEXT NOT NULL,
    basis TEXT,
    remote_id INTEGER,
    account INTEGER,
    added TEXT,
    at INTEGER NOT NULL,
    PRIMARY KEY(manga_id, tracker_id)
) WITHOUT ROWID;
CREATE TABLE neiro_home_page(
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
);
CREATE TABLE neiro_read_series(
    id INTEGER NOT NULL PRIMARY KEY,
    source_id INTEGER NOT NULL,
    url TEXT NOT NULL,
    title TEXT NOT NULL,
    author TEXT,
    artist TEXT,
    genres TEXT,
    cover TEXT,
    UNIQUE(source_id, url)
);
CREATE TABLE neiro_read_sitting(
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
);
CREATE TABLE neiro_download(
    folder TEXT NOT NULL,
    key TEXT NOT NULL,
    name TEXT NOT NULL,
    known INTEGER NOT NULL,
    source_id INTEGER,
    url TEXT,
    chapter_url TEXT,
    may_be TEXT,
    PRIMARY KEY(folder, key)
) WITHOUT ROWID;
INSERT INTO category VALUES (0, '', -1, 0);
INSERT INTO category VALUES (1, 'Comics', 1, 64);
INSERT INTO category VALUES (2, 'Dailies', 2, 0);
INSERT INTO chapter VALUES (1, 1, '/one/1', 'Chapter 1', '["Group A"]', '1', '1', 1750000000000, 3, X'7B7D', 'en', 0, NULL, NULL, NULL, '{}', 0, 1, 0, 0, 1750000000000);
INSERT INTO chapter VALUES (2, 1, '/one/10.5', 'Chapter 10.5: Extra', '["Group A","Group B"]', '2', '10.5', 1751000000000, 2, X'7B7D', 'en', 1, 1767000000000, 'a note', NULL, '{}', 1, 0, 1, 4, 1751000000000);
INSERT INTO chapter VALUES (3, 1, '/one/12a', 'Chapter 12a', '[]', NULL, '12a', NULL, 1, X'7B7D', NULL, 0, NULL, NULL, NULL, '{}', 0, 0, 0, 0, 1752000000000);
INSERT INTO chapter VALUES (4, 2, '/two/x', 'Oneshot', '[]', NULL, NULL, NULL, 0, X'7B7D', NULL, 0, NULL, NULL, NULL, '{}', 0, 0, 0, 0, 1752000000000);
INSERT INTO excluded_scanlator VALUES (1, 'Group B');
INSERT INTO extension_store VALUES ('https://example.org/index.json', 'A store', 'A', 'abc', 'https://example.org', NULL, 0, NULL, NULL);
INSERT INTO history VALUES (1, 1, 1, 1766100000000, 61000);
INSERT INTO history VALUES (2, 1, 2, 1766200000000, 1000);
INSERT INTO manga VALUES (1, 7, '/one', 'Little Nemo', 'McCay', NULL, 'Dreams', '["Fantasy","Humor"]', 1, 'https://example.org/1.jpg', 0, X'7B7D', '["Nemo"]', NULL, 'en', NULL, NULL, '{"score":85,"votes":1000}', NULL, '[]', '[]', '{}', '{}', 1750000000000, 'his notes', 4, 1026, 1766000000000, 20450, 7, 3, 1);
INSERT INTO manga VALUES (2, 7, '/two', 'Krazy Kat', NULL, NULL, NULL, NULL, 2, NULL, 1, X'7B7D', '[]', NULL, NULL, NULL, NULL, NULL, NULL, '[]', '[]', '{}', '{}', 1751000000000, '', 0, 0, NULL, NULL, -3, NULL, 1);
INSERT INTO manga VALUES (3, 8, '/three', 'Only looked at', NULL, NULL, NULL, NULL, 0, NULL, 0, X'7B7D', '[]', NULL, NULL, NULL, NULL, NULL, NULL, '[]', '[]', '{}', '{}', NULL, '', 0, 0, NULL, NULL, 0, NULL, 0);
INSERT INTO manga_category VALUES (1, 1);
INSERT INTO manga_category VALUES (1, 2);
INSERT INTO manga_track VALUES (1, 1, 2, 30013, 'https://anilist.co/manga/30013', 99, 'Little Nemo', 10.5, 120, 1, 85.0, '2026-11-01', NULL, 1);
INSERT INTO manga_track VALUES (2, 1, 3, 38, 'https://kitsu.app/manga/38', 100, 'Little Nemo', 120.0, 120, 2, 0.0, '2026-11-01T08:00:00Z', '2026-12-20T20:43:07Z', 0);
INSERT INTO manga_track VALUES (3, 2, 6, 0, 'https://example.org/series/2', NULL, 'Krazy Kat', 0.0, 0, 1, 0.0, NULL, NULL, 0);
INSERT INTO source VALUES (7, 'A source', 'en');
INSERT INTO neiro_schema VALUES ('neiro_source_migrator', 1);
INSERT INTO neiro_schema VALUES ('neiro_series_setting', 1);
INSERT INTO neiro_schema VALUES ('neiro_series_edit', 1);
INSERT INTO neiro_schema VALUES ('neiro_related_section', 2);
INSERT INTO neiro_schema VALUES ('neiro_related_title', 2);
INSERT INTO neiro_schema VALUES ('neiro_kept_chapter', 2);
INSERT INTO neiro_schema VALUES ('neiro_open_journal', 1);
INSERT INTO neiro_schema VALUES ('neiro_category_parent', 1);
INSERT INTO neiro_schema VALUES ('neiro_category_lock', 1);
INSERT INTO neiro_schema VALUES ('neiro_update_run', 1);
INSERT INTO neiro_schema VALUES ('neiro_update_result', 1);
INSERT INTO neiro_schema VALUES ('neiro_update_last', 1);
INSERT INTO neiro_schema VALUES ('neiro_source_asked', 1);
INSERT INTO neiro_schema VALUES ('neiro_title_match', 1);
INSERT INTO neiro_schema VALUES ('neiro_scan_series', 1);
INSERT INTO neiro_schema VALUES ('neiro_scan_tracker', 1);
INSERT INTO neiro_schema VALUES ('neiro_home_page', 1);
INSERT INTO neiro_schema VALUES ('neiro_read_series', 1);
INSERT INTO neiro_schema VALUES ('neiro_read_sitting', 1);
INSERT INTO neiro_schema VALUES ('neiro_download', 2);
INSERT INTO neiro_schema VALUES ('neiro_schema', 25);
INSERT INTO neiro_source_migrator VALUES (1, 'org.example', 4);
INSERT INTO neiro_series_setting VALUES (7, '/one', 'uploads_mode', 'ALL_UPLOADS');
INSERT INTO neiro_series_edit VALUES (1, '{"title":{"value":"Nemo in Slumberland"}}');
INSERT INTO neiro_related_section VALUES (1, 'Author', 1766000000000, 1);
INSERT INTO neiro_related_title VALUES (1, 'Author', 0, 3, 8, '/three');
INSERT INTO neiro_kept_chapter VALUES (7, '/one', '/one/12a', '/old/12a', 1, NULL, 'Chapter 12a.cbz');
INSERT INTO neiro_open_journal VALUES ('a', 'of a migration under way');
INSERT INTO neiro_category_parent VALUES (2, 1);
INSERT INTO neiro_category_lock VALUES (1, 1);
INSERT INTO neiro_update_run VALUES (1, 0, 'work', 2, NULL, 1766000000000, 1766000000000, 5000);
INSERT INTO neiro_update_result VALUES (1, 1, 1, NULL, 2);
INSERT INTO neiro_update_last VALUES (1, 1, 'HTTP 404', 2, 1766000000000);
INSERT INTO neiro_source_asked VALUES (1);
INSERT INTO neiro_title_match VALUES (1, 'Little Nemo', '[]', 1766000000000);
INSERT INTO neiro_scan_series VALUES (1, 1, NULL, 'TRACKED', NULL, NULL, NULL, NULL, NULL);
INSERT INTO neiro_scan_series VALUES (2, 2, NULL, 'NOT_TRACKED', 'REFUSED', 2, 'Not on this list', 1766000000000, 1);
INSERT INTO neiro_scan_tracker VALUES (1, 2, 'TRACKED', 'SOURCE', 30013, 5, '{"place":10.0,"status":1,"chapter":10,"score":0.0,"isPrivate":false,"started":0,"finished":0}', 1766000000000);
INSERT INTO neiro_home_page VALUES (1, 2, 0.25, 4, 3, 0.5, '0.0,0.0,1.0,1.0', '2.webp', 1000, 1766000000000);
INSERT INTO neiro_read_series VALUES (1, 7, '/one', 'Little Nemo', 'McCay', NULL, NULL, NULL);
INSERT INTO neiro_read_sitting VALUES (1766100000000, 1, '/one/1', '1', 'en', NULL, 3600, 61000, 20, 1);
INSERT INTO neiro_download VALUES ('a', 'k', 'Chapter 1', 1, 7, '/one', '/one/1', NULL);
