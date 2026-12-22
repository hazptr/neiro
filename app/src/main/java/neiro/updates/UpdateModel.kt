package neiro.updates

import androidx.compose.runtime.Immutable
import dev.icerock.moko.resources.StringResource
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR

/** What started a library update; [code] is stored. */
enum class RunCause(val code: Long) {
    Automatic(0),
    Manual(1),
    Category(2),

    /** Chosen series only, whatever the update restrictions say; not kept in the history. */
    Retry(3),
    ;

    companion object {
        fun of(code: Long): RunCause = entries.firstOrNull { it.code == code } ?: Manual
    }
}

/** How a library update stands; [code] is stored. */
enum class RunState(val code: Long) {
    Running(0),
    Done(1),

    /** Stopped by the user. */
    Cancelled(2),

    /** Stopped by Android, which starts the same work again later. */
    Paused(3),

    /** Ended by an error of its own. */
    Broken(4),
    ;

    companion object {
        fun of(code: Long): RunState = entries.firstOrNull { it.code == code } ?: Broken
    }
}

/** What an update did with a series; [code] is stored. */
enum class SeriesStatus(val code: Long) {
    Pending(0),
    Updated(1),
    Failed(2),
    Skipped(3),
    ;

    companion object {
        fun of(code: Long): SeriesStatus = entries.firstOrNull { it.code == code } ?: Pending
    }
}

/** Why Mihon's update skips a series: stored by [name], shown as [label]; [mihon] is the text the update job gives. */
enum class SkipReason(val mihon: StringResource, val label: StringResource) {
    Completed(MR.strings.skipped_reason_completed, MR.strings.completed),
    NotCaughtUp(MR.strings.skipped_reason_not_caught_up, MR.strings.neiro_updates_skip_unread),
    NotStarted(MR.strings.skipped_reason_not_started, MR.strings.neiro_updates_skip_not_started),
    FetchOnce(MR.strings.skipped_reason_not_always_update, MR.strings.neiro_updates_skip_once),
    NotDue(MR.strings.skipped_reason_not_in_release_period, MR.strings.neiro_updates_skip_not_due),
    ;

    companion object {
        /** What to store for Mihon's [text]: the reason's name, or [text] itself for one Neiro doesn't know. */
        fun stored(text: String?, resolve: (StringResource) -> String): String? =
            entries.firstOrNull { resolve(it.mihon) == text }?.name ?: text

        fun of(stored: String?): SkipReason? = entries.firstOrNull { it.name == stored }
    }
}

/** A series with what an update did with it. [failures]: failed updates in a row, 0 in a past update's results. */
@Immutable
data class SeriesResult(
    val mangaId: Long,
    val title: String,
    val cover: MangaCover,
    val status: SeriesStatus,
    val detail: String?,
    val newChapters: Int = 0,
    val failures: Int = 0,
) {
    val sourceId: Long get() = cover.sourceId
}

/** A library update in the history, with its series counts. */
@Immutable
data class RunSummary(
    val id: Long,
    val cause: RunCause,
    val state: RunState,
    /** WorkManager's stop reason, when Android stopped it and says why (Android 12 and later). */
    val reason: Int?,
    val startedAt: Long,
    val activeMillis: Long,
    val pending: Int = 0,
    val updated: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val newChapters: Int = 0,
) {
    val checked: Int get() = updated + failed

    /** The series it queued, the skipped ones left out. */
    val total: Int get() = checked + pending

    /** Whether it stopped with series left to check. */
    val unfinished: Boolean get() = state != RunState.Done && pending > 0
}

/** Series that failed with the same [error]. */
@Immutable
data class ErrorGroup(val error: String?, val series: List<SeriesResult>)

/** A source's failed series, by error. */
@Immutable
data class SourceFailures(val sourceId: Long, val errors: List<ErrorGroup>) {
    val series: List<SeriesResult> get() = errors.flatMap { it.series }
    val count: Int get() = errors.sumOf { it.series.size }

    /** Whether every series failed the same way, which is usually the site and not the series. */
    val siteWide: Boolean get() = errors.size == 1 && count >= SITE_WIDE

    private companion object {
        const val SITE_WIDE = 3
    }
}

/** Series skipped for the same reason, as stored. */
@Immutable
data class SkipGroup(val reason: String?, val series: List<SeriesResult>)

object UpdateModel {

    /** This many failed updates in a row suggest moving the series to another source. */
    const val KEEPS_FAILING = 3

    /** The failed series by source and error, the most failures first. */
    fun failures(results: List<SeriesResult>): List<SourceFailures> = results
        .filter { it.status == SeriesStatus.Failed }
        .groupBy { it.sourceId }
        .map { (source, series) ->
            SourceFailures(
                source,
                series.groupBy { it.detail }
                    .map { (error, list) -> ErrorGroup(error, list.sortedBy { it.title.lowercase() }) }
                    .sortedByDescending { it.series.size },
            )
        }
        .sortedByDescending { it.count }

    /** The skipped series by reason, the most first. */
    fun skips(results: List<SeriesResult>): List<SkipGroup> = results
        .filter { it.status == SeriesStatus.Skipped }
        .groupBy { it.detail }
        .map { (reason, series) -> SkipGroup(reason, series.sortedBy { it.title.lowercase() }) }
        .sortedByDescending { it.series.size }

    /** The failed series that have failed [KEEPS_FAILING] updates in a row or more. */
    fun keepFailing(results: List<SeriesResult>): List<SeriesResult> =
        results.filter { it.status == SeriesStatus.Failed && it.failures >= KEEPS_FAILING }

    /**
     * The failures as text for a bug report, in the layout of Mihon's error file: `! error`, `# source`, `- series`.
     */
    fun report(failures: List<SourceFailures>, sourceName: (Long) -> String, noError: String): String = buildString {
        failures
            .flatMap { source -> source.errors.map { Triple(it.error, source.sourceId, it.series) } }
            .groupBy { it.first }
            .forEach { (error, groups) ->
                if (isNotEmpty()) append('\n')
                append("! ${error ?: noError}\n")
                groups.forEach { (_, sourceId, series) ->
                    append("  # ${sourceName(sourceId)}\n")
                    series.forEach { append("    - ${it.title}\n") }
                }
            }
    }
}
