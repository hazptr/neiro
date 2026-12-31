package neiro.reader

import androidx.compose.runtime.Composable
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import neiro.bgm.readerBgmBarAnchor
import neiro.look.LookReaderBars
import neiro.look.appLook

/** The hook of Mihon's `ReaderAppBars`, with its parameters in its order. */
@Composable
fun lookReaderBars(
    visible: Boolean,
    mangaTitle: String?,
    chapterTitle: String?,
    navigateUp: () -> Unit,
    onClickTopAppBar: () -> Unit,
    bookmarked: Boolean,
    onToggleBookmarked: () -> Unit,
    onOpenInWebView: (() -> Unit)?,
    onOpenInBrowser: (() -> Unit)?,
    onShare: (() -> Unit)?,
    navigatorType: ChapterNavigatorType,
    verticalNavigatorHeight: Float,
    onNextChapter: () -> Unit,
    enabledNext: Boolean,
    onPreviousChapter: () -> Unit,
    enabledPrevious: Boolean,
    currentPage: Int,
    totalPages: Int,
    onPageIndexChange: (Int) -> Unit,
    onPageIndexChangeFinished: () -> Unit,
    showAutoScrollControls: Boolean,
    onAutoScrollFaster: () -> Unit,
    onStartAutoScroll: () -> Unit,
    onAutoScrollSlower: () -> Unit,
    readingMode: ReadingMode,
    onClickReadingMode: () -> Unit,
    orientation: ReaderOrientation,
    onClickOrientation: () -> Unit,
    cropEnabled: Boolean,
    onClickCropBorder: () -> Unit,
    onClickSettings: () -> Unit,
): Boolean = appLook.readerBars(
    LookReaderBars(
        visible,
        mangaTitle,
        chapterTitle,
        navigateUp,
        { titleTouch(onClickTopAppBar).readerBgmBarAnchor() },
        bookmarked,
        onToggleBookmarked,
        onOpenInWebView,
        onOpenInBrowser,
        onShare,
        navigatorType,
        verticalNavigatorHeight,
        onNextChapter,
        enabledNext,
        onPreviousChapter,
        enabledPrevious,
        currentPage,
        totalPages,
        onPageIndexChange,
        onPageIndexChangeFinished,
        showAutoScrollControls,
        onAutoScrollFaster,
        onStartAutoScroll,
        onAutoScrollSlower,
        readingMode,
        onClickReadingMode,
        orientation,
        onClickOrientation,
        cropEnabled,
        onClickCropBorder,
        onClickSettings,
    ),
)
