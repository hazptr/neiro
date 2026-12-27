package neiro.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.util.lerp
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import neiro.look.BarScroll

/** The bars of the home screen's pages: each one's header, and the tabs that all of them have at the foot. */
@Stable
internal class HomeBars(private var saved: Pair<String, List<Float>>? = null) {
    private val pages = mutableMapOf<String, BarScroll>()
    private var shown: String? = saved?.first

    /** How far the tabs have to go to be out of sight, in pixels. */
    var way: () -> Int by mutableStateOf({ 0 })

    fun of(page: TopLevelRoute): BarScroll = pages.getOrPut(page.toString()) {
        val (gone, foot, scrolled) = saved?.takeIf { it.first == page.toString() }?.second ?: listOf(0f, 0f, 0f)
        BarScroll(gone, foot, scrolled) { way() }
    }

    /** [page] is the one shown: on every other all bars are there when it comes. */
    fun show(page: TopLevelRoute) {
        shown = page.toString()
        if (saved?.first != shown) saved = null
        pages.forEach { (name, bars) -> if (name != shown) bars.reset() }
    }

    /** What [part] of its bars says [at] a place between two of [pages]. */
    fun between(pages: List<TopLevelRoute>, at: Float, part: BarScroll.() -> Float): Float {
        val page = at.coerceIn(0f, pages.lastIndex.toFloat())
        val first = of(pages[page.toInt()])
        val share = page - page.toInt()
        return if (share == 0f) first.part() else lerp(first.part(), of(pages[page.toInt() + 1]).part(), share)
    }

    companion object {
        val Saver: Saver<HomeBars, Any> = listSaver(
            save = { bars -> bars.pages[bars.shown]?.let { listOf(bars.shown) + it.save() }.orEmpty() },
            restore = { saved -> HomeBars(saved.first() as String to saved.drop(1).map { it as Float }) },
        )
    }
}
