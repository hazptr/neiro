package neiro.bgm

import android.net.Uri
import android.text.TextUtils
import android.webkit.MimeTypeMap
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import nl.adaptivity.xmlutil.ExperimentalXmlUtilApi
import nl.adaptivity.xmlutil.core.KtXmlReader
import nl.adaptivity.xmlutil.serialization.XML
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.metadata.comicinfo.COMIC_INFO_FILE
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.core.metadata.comicinfo.getComicInfo
import tachiyomi.core.metadata.comicinfo.parseComicInfo
import tachiyomi.domain.download.service.DownloadPreferences
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val COMIC_INFO_CLASS = "tachiyomi.core.metadata.comicinfo.ComicInfoKt"

class ChapterAudioSupportTest {

    @TempDir
    lateinit var dir: File

    private val xml = XML.v1 {
        policy {
            ignoreUnknownChildren()
            autoPolymorphic = true
        }
    }
    private val cache = mockk<BgmCache>()
    private val support = ChapterAudioSupport(
        context = mockk(),
        bgmCache = cache,
        readerPreferences = ReaderPreferences(InMemoryPreferenceStore()),
        downloadPreferences = DownloadPreferences(InMemoryPreferenceStore()).apply { downloadBgm.set(true) },
        xml = xml,
    )

    @OptIn(ExperimentalXmlUtilApi::class)
    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class, MimeTypeMap::class, TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        every { Uri.fromFile(any()) } answers {
            val name = firstArg<File>().name
            mockk { every { this@mockk.toString() } returns "file:$name" }
        }
        every { MimeTypeMap.getSingleton() } returns mockk {
            every { getExtensionFromMimeType(any()) } returns null
            every { getExtensionFromMimeType("audio/mpeg") } returns "mp3"
        }
        // The app's reader is Android's, which unit tests don't have
        mockkStatic(COMIC_INFO_CLASS)
        every { any<XML>().parseComicInfo(any()) } answers {
            val text = secondArg<InputStream>().readBytes().decodeToString()
            xml.decodeFromReader(ComicInfo.serializer(), KtXmlReader(text.reader()))
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Uri::class, MimeTypeMap::class, TextUtils::class)
        unmockkStatic(COMIC_INFO_CLASS)
    }

    private fun serve(mimeTypes: Map<String, String?>) {
        coEvery { cache.copyTo(any(), any(), any()) } answers {
            val key = firstArg<BgmTrack>().page!!.musicKey!!
            if (key !in mimeTypes) throw IOException("dead track")
            thirdArg<OutputStream>().write(key.toByteArray())
            mimeTypes[key]
        }
    }

    private fun download(vararg keys: String?) = runBlocking {
        support.download(UniFile.fromFile(dir)!!, mockk(relaxed = true), keys.map { Page(musicKey = it) })
    }

    private fun write(name: String, text: String) = File(dir, name).writeText(text)

    /** The key and file each of [count] pages plays when the chapter in [dir] is opened. */
    private fun read(count: Int, vararg others: String): List<Pair<String?, String?>> {
        val names = List(count) { "00${it + 1}.jpg" } + others
        val pages = names.mapIndexed { i, name -> ReaderPage(i).also { it.name = name } }
        return support.attachOffline(pages, UniFile.fromFile(dir)).map { it.musicKey to it.musicFile }
    }

    @Test
    fun `a download lists its tracks, one that failed without a file, and reads them back`() {
        serve(mapOf("a" to "audio/mpeg", "c" to null))

        val music = download(null, "a", "b", "a", "c")

        music shouldBe ComicInfo.Music(
            listOf(
                ComicInfo.Track("a", "music_01.mp3", "1,3"),
                ComicInfo.Track("b", null, "2"),
                ComicInfo.Track("c", "music_03.audio", "4"),
            ),
        )
        dir.list()!!.sorted() shouldBe listOf("music_01.mp3", "music_03.audio")
        dir.list()!!.all(support::isAudioFile) shouldBe true

        val comicInfo = SManga.create().apply { title = "Series" }.getComicInfo().copy(music = music)
        write(COMIC_INFO_FILE, xml.encodeToString(ComicInfo.serializer(), comicInfo))
        read(5) shouldBe listOf(
            null to null,
            "a" to "file:music_01.mp3",
            "b" to null,
            "a" to "file:music_01.mp3",
            "c" to "file:music_03.audio",
        )
    }

    @Test
    fun `a retry keeps the tracks it has`() {
        write("music_01.mp3", "stored")
        write("music_02.tmp", "half")
        serve(mapOf("b" to "audio/mpeg"))

        download("a", "b")!!.tracks.map { it.file } shouldBe listOf("music_01.mp3", "music_02.mp3")

        File(dir, "music_01.mp3").readText() shouldBe "stored"
        File(dir, "music_02.mp3").readText() shouldBe "b"
    }

    @Test
    fun `pages without music list nothing`() {
        download(null, null) shouldBe null
        dir.list()!!.size shouldBe 0
        read(2) shouldBe listOf(null to null, null to null)
    }

    @Test
    fun `a broken list leaves the pages, and a track is never one of them`() {
        write(COMIC_INFO_FILE, "<ComicInfo><broken")

        read(1, "music_01.jpg", "bgm_1f") shouldBe listOf(null to null)
    }
}
