package neiro.readinglog

import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

/**
 * A series of the reading log with its sittings, `Backup.neiroReadingLog` (field 9500). On the backup and not in its
 * series, since the log also has series the database no longer has. [genres] is a JSON list, as in the table.
 */
@Serializable
class BackupReadSeries(
    @ProtoNumber(1) val source: Long = 0,
    @ProtoNumber(2) val url: String = "",
    @ProtoNumber(3) val title: String = "",
    @ProtoNumber(4) val author: String? = null,
    @ProtoNumber(5) val artist: String? = null,
    @ProtoNumber(6) val genres: String? = null,
    @ProtoNumber(7) val cover: String? = null,
    @ProtoNumber(8) val sittings: List<BackupSitting> = emptyList(),
)

/** A row of the sittings' table; [scanlators] is a JSON list. */
@Serializable
class BackupSitting(
    @ProtoNumber(1) val startedAt: Long = 0,
    @ProtoNumber(2) val utcOffset: Int = 0,
    @ProtoNumber(3) val duration: Long = 0,
    @ProtoNumber(4) val pages: Int = 0,
    @ProtoNumber(5) val finished: Boolean = false,
    @ProtoNumber(6) val chapterUrl: String = "",
    @ProtoNumber(7) val number: String? = null,
    @ProtoNumber(8) val language: String? = null,
    @ProtoNumber(9) val scanlators: String? = null,
)
