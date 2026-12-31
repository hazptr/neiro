package neiro.explorer

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The downloads explorer's series list; [mangaId]: only that library series' folder. */
@Serializable
data class DownloadsExplorerRoute(val mangaId: Long? = null) : NavKey

/** The downloaded chapters of the series folder [series] in the source folder [source], of library series [mangaId]. */
@Serializable
data class ExplorerSeriesRoute(val source: String, val series: String, val mangaId: Long? = null) : NavKey
