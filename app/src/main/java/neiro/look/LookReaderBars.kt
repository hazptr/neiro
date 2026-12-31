package neiro.look

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode

/** Mihon's `ReaderAppBars` parameters. */
internal class LookReaderBars(
    val visible: Boolean,
    val mangaTitle: String?,
    val chapterTitle: String?,
    val navigateUp: () -> Unit,
    /** Goes on the bar at the top, whose title can be tapped. */
    val topBar: @Composable () -> Modifier,
    val bookmarked: Boolean,
    val onToggleBookmarked: () -> Unit,
    val onOpenInWebView: (() -> Unit)?,
    val onOpenInBrowser: (() -> Unit)?,
    val onShare: (() -> Unit)?,
    val navigatorType: ChapterNavigatorType,
    val verticalNavigatorHeight: Float,
    val onNextChapter: () -> Unit,
    val enabledNext: Boolean,
    val onPreviousChapter: () -> Unit,
    val enabledPrevious: Boolean,
    /** From 1. */
    val currentPage: Int,
    val totalPages: Int,
    /** Takes the page's index, from 0. */
    val onPageIndexChange: (Int) -> Unit,
    val onPageIndexChangeFinished: () -> Unit,
    val showAutoScrollControls: Boolean,
    val onAutoScrollFaster: () -> Unit,
    val onStartAutoScroll: () -> Unit,
    val onAutoScrollSlower: () -> Unit,
    val readingMode: ReadingMode,
    val onClickReadingMode: () -> Unit,
    val orientation: ReaderOrientation,
    val onClickOrientation: () -> Unit,
    val cropEnabled: Boolean,
    val onClickCropBorder: () -> Unit,
    val onClickSettings: () -> Unit,
)
