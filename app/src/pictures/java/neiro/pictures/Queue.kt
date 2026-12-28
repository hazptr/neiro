package neiro.pictures

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import eu.kanade.presentation.more.MoreScreen
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.download.DownloadQueueScreen
import eu.kanade.tachiyomi.ui.download.DownloadQueueViewModel
import eu.kanade.tachiyomi.ui.more.DownloadQueueState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import neiro.downloads.QueueLine
import neiro.downloads.QueueStatus
import neiro.downloads.QueueWait
import neiro.downloads.queuePage
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

private fun source(sourceId: Long, sourceName: String) = mockk<HttpSource>(relaxed = true) {
    every { id } returns sourceId
    every { name } returns sourceName
    every { getHomeUrl() } returns "https://neiro.invalid"
}

private val sources = listOf(source(1, "Copperleaf"), source(2, "Tidewater"))

private fun download(id: Long, source: Int, title: String, chapter: String) = Download(
    sources[source],
    Manga.create().copy(id = id / 10, title = title),
    Chapter.create().copy(id = id, name = chapter),
)

private val queued = listOf(
    download(10, 0, "Blue Roof Observatory", "Chapter 31").apply {
        pages = List(38) { Page(it).apply { if (it < 14) progress = 100 } }
    },
    download(11, 0, "Blue Roof Observatory", "Chapter 32"),
    download(20, 0, "Ninth Island Post", "Chapter 58 · The Long Way Round"),
    download(30, 1, "The Skyroot Orchard", "Chapter 12"),
    download(40, 1, "Three Coats for Winter", "Chapter 7"),
)

private val failed = listOf(
    download(50, 0, "Kiln Lane Phoenix", "Chapter 41"),
    download(51, 0, "Kiln Lane Phoenix", "Chapter 42"),
    download(60, 1, "Goose Harbour Regulars and the Lighthouse Keeper Who Never Slept", "Capítulo 118"),
    download(70, 1, "Low Cloud Dragons", "Chapter 24"),
)

private val reasons = mapOf(
    50L to "This chapter is locked. Log in on the website and unlock it to read.",
    51L to "This chapter is locked. Log in on the website and unlock it to read.",
    60L to
        "Este capítulo no está disponible en tu región. Si crees que se trata de un error, vuelve a intentarlo más " +
        "tarde o ponte en contacto con el equipo de soporte indicando el código que aparece en la página del capítulo.",
    70L to null,
)

@Composable
internal fun Queue(status: QueueStatus, hasQueued: Boolean = true, hasFailed: Boolean = true) {
    val viewModel = remember {
        val downloads = (if (hasQueued) queued else emptyList()) + if (hasFailed) failed else emptyList()
        mockk<DownloadQueueViewModel>(relaxed = true) {
            every { state } returns MutableStateFlow(queuePage(downloads, reasons, status))
        }
    }
    DownloadQueueScreen(viewModel)
}

@Composable
internal fun QueueLines() = Column {
    val waits = QueueWait.entries.map(QueueStatus::Waiting)
    (listOf(QueueStatus.Paused, QueueStatus.MobileData) + waits).forEach { QueueLine(it) }
}

@Composable
internal fun More() = MoreScreen({ DownloadQueueState.Stopped }, false, {}, false, {}, {}, {}, {}, {}, {}, {})
