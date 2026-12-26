package neiro.gestures

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import tachiyomi.i18n.MR

/** What a [tab] in the bar does, open already and tapped [again], and what holding it does ([hold], null for nothing). */
enum class TabGesture(val tab: TopLevelRoute, val again: StringResource, val hold: StringResource? = null) {
    HOME(HomeRoute, MR.strings.neiro_gesture_top, MR.strings.neiro_home_continue),
    LIBRARY(TopLevelRoute.Library, MR.strings.neiro_gesture_sort, MR.strings.categories),
    UPDATES(TopLevelRoute.Updates, MR.strings.label_download_queue),
    HISTORY(TopLevelRoute.History, MR.strings.neiro_home_continue),
    BROWSE(TopLevelRoute.Browse, MR.strings.action_search, MR.strings.action_search),
    MORE(TopLevelRoute.More, MR.strings.label_settings, MR.strings.neiro_gesture_look),
}

/** What a gesture on a cover can do. */
enum class CoverAction(val title: StringResource) {
    SELECT(MR.strings.neiro_match_select),
    PAGE(MR.strings.neiro_live_series_page),
    CONTINUE(MR.strings.neiro_home_continue),
    NOTHING(MR.strings.neiro_gesture_nothing),
    ;

    /** The one of these that does it, null for nothing. */
    fun <T> pick(select: T?, page: T, read: T): T? = when (this) {
        SELECT -> select
        PAGE -> page
        CONTINUE -> read
        NOTHING -> null
    }

    companion object {
        val DOUBLE_TAP = listOf(PAGE, CONTINUE, NOTHING)
        val HOLD = listOf(SELECT, CONTINUE, PAGE, NOTHING)

        /** What holding a cover does: selecting always has its place, here where no name [beside] it has it. */
        fun held(picked: CoverAction, selecting: Boolean, beside: Boolean): CoverAction =
            if (selecting || !beside) SELECT else picked
    }
}

/** The gestures that always do the same, and the [places] they are in. */
enum class Gesture(val title: StringResource, val does: StringResource, vararg val places: StringResource) {
    SERIES(MR.strings.neiro_gesture_hold_series, MR.strings.action_menu, MR.strings.neiro_home),
    CONTINUE(
        MR.strings.neiro_gesture_hold_continue,
        MR.strings.neiro_gesture_nearby,
        MR.strings.neiro_home,
        MR.strings.neiro_live_series_page,
    ),
    LIBRARY_NAME(MR.strings.neiro_gesture_hold_name, MR.strings.neiro_match_select, MR.strings.label_library),
    CATEGORY(MR.strings.neiro_gesture_hold_category, MR.strings.action_menu, MR.strings.label_library),
    PAGE_LIBRARY(
        MR.strings.neiro_gesture_hold_in_library,
        MR.strings.categories,
        MR.strings.neiro_live_series_page,
    ),
    PAGE_TITLE(
        MR.strings.neiro_gesture_hold_title,
        MR.strings.action_copy_to_clipboard,
        MR.strings.neiro_live_series_page,
    ),
    PAGE_DESCRIPTION(MR.strings.neiro_gesture_hold_description, MR.strings.copy, MR.strings.neiro_live_series_page),
    CHAPTER(MR.strings.neiro_gesture_hold_chapter, MR.strings.neiro_match_select, MR.strings.neiro_live_series_page),
    READER_TITLE_TAP(
        MR.strings.neiro_gesture_tap_title,
        MR.strings.neiro_live_series_page,
        MR.strings.pref_category_reader,
    ),
    READER_TITLE(MR.strings.neiro_gesture_hold_title, MR.strings.chapters, MR.strings.pref_category_reader),
    TAB_BAR(MR.strings.neiro_gesture_slide_tabs, MR.strings.neiro_gesture_open_tab, MR.strings.neiro_tabs),
    SCROLLER(
        MR.strings.neiro_gesture_slide_scroller,
        MR.strings.neiro_gesture_scroll_finer,
        MR.strings.label_library,
        MR.strings.neiro_live_series_page,
    ),
    SOURCE(MR.strings.neiro_gesture_hold_source, MR.strings.action_menu, MR.strings.browse),
}
