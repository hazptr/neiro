package neiro.look

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import neiro.look.cut.AppCutParts
import neiro.look.line.AppLineParts
import tachiyomi.domain.history.model.HistoryWithRelations
import java.time.format.DateTimeFormatter
import tachiyomi.domain.manga.model.MangaCover as MangaCoverData

/**
 * A look's [Parts], and what each look still lays out itself: that goes screen by screen, with the slice that lays the
 * screen out once. As in [LookParts], each of these draws its part and returns true, or draws nothing and returns
 * false, and the caller goes on with its own.
 */
internal abstract class AppLookParts : Parts() {

    // The series page, on phones

    /** A row that leads on from the header: the details, the related titles. */
    @Composable
    open fun seriesLink(label: String, onClick: () -> Unit, modifier: Modifier): Boolean = false

    // Looking inside a series from a source's list

    /** What stands under its pages: reading on, the library and the next series. */
    @Composable
    open fun liveBar(bar: LookLiveBar): Boolean = false

    // Other screens

    /** A filter or choice above a list or in a sheet; its [LookChip.modifier] has the state's semantics. */
    @Composable
    open fun chip(chip: LookChip): Boolean = false

    /** A row of choices of which one is shown, over a list or in a sheet. */
    @Composable
    open fun words(words: LookWords, modifier: Modifier): Boolean = false

    /** What a row of [chip]s over a list, each on or off by itself, stands on. */
    @Composable
    open fun chipRow(): Modifier = Modifier

    /** Everything the reader's menu shows over the page. */
    @Composable
    open fun readerBars(bars: LookReaderBars): Boolean = false
}

internal val Look.appParts: AppLookParts
    get() = when (this) {
        Look.MATERIAL -> MaterialParts
        Look.LINE -> AppLineParts
        Look.CUT -> AppCutParts
    }

internal val LocalAppLookParts = staticCompositionLocalOf<AppLookParts> { MaterialParts }

internal val appLook: AppLookParts
    @Composable get() = LocalAppLookParts.current

/** [chapterNumber] is below 0 when it has none. A null [onRead] or [onNext]: there is nothing to read, or no other. */
internal class LookLiveBar(
    val cover: MangaCoverData,
    /** He has read some of it. */
    val continuing: Boolean,
    val chapterNumber: Double,
    val favorite: Boolean,
    val onRead: (() -> Unit)?,
    val onLibrary: () -> Unit,
    val onNext: (() -> Unit)?,
)

internal class LookChip(
    val label: String,
    val selected: Boolean,
    val role: Role,
    val onClick: () -> Unit,
    val modifier: Modifier,
    val enabled: Boolean,
    /** Null while it doesn't show. */
    val icon: ImageVector?,
    /** It opens something. */
    val dropdown: Boolean,
    val struckThrough: Boolean,
    val onLongClick: (() -> Unit)?,
    val onLongClickLabel: String?,
    /** What accessibility services call it, null for its [label]. */
    val contentDescription: String? = null,
    val onClickLabel: String? = null,
    val count: Int? = null,
    /** Caps the label. */
    val maxWidth: Dp = Dp.Unspecified,
    /** Something needs a look. */
    val warning: Boolean = false,
    /** What isn't right about it, for a mark at its end. */
    val note: String? = null,
)

/**
 * [selected] is one of [words] or null. [lead] comes before them and [add] after them, scrolling along; [end] stays at
 * the end of the row.
 */
internal class LookWords(
    val words: List<LookChip>,
    val selected: Int?,
    val lead: LookChip? = null,
    val add: LookChip? = null,
    val end: LookChip? = null,
    val inSheet: Boolean = false,
)

internal class LookSettingsRow(
    val title: String?,
    val subcomponent: (@Composable ColumnScope.() -> Unit)?,
    val icon: (@Composable () -> Unit)?,
    val onClick: (() -> Unit)?,
    val widget: (@Composable () -> Unit)?,
    val enabled: Boolean,
)

internal class LookHistoryRow(
    val history: HistoryWithRelations,
    val timeFormatter: DateTimeFormatter,
    val onClickCover: () -> Unit,
    val onClickResume: () -> Unit,
    val onClickDelete: () -> Unit,
    val onClickFavorite: () -> Unit,
)
