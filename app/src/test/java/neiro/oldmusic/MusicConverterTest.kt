package neiro.oldmusic

import android.net.Uri
import android.text.TextUtils
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import neiro.bgm.ChapterAudioSupport
import neiro.downloads.Crash
import neiro.downloads.FolderRef
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.io.File

class MusicConverterTest {

    @TempDir
    lateinit var dir: File

    private val fixture = OldMusicFixture()
    private val storage = fixture.storage

    @BeforeEach
    fun setUp() {
        OldMusicFixture.mockAndroid()
        mockkStatic(Uri::class, TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        every { Uri.fromFile(any()) } answers {
            val name = firstArg<File>().name
            mockk { every { this@mockk.toString() } returns name }
        }
    }

    @AfterEach
    fun tearDown() {
        OldMusicFixture.unmockAndroid()
        unmockkStatic(Uri::class, TextUtils::class)
    }

    private fun OldMusicFixture.put(name: String, files: Map<String, ByteArray> = oldChapter) =
        if (name.endsWith(".cbz")) putCbz(name, files) else putFolder(name, files)

    private fun OldMusicFixture.convert(name: String): Outcome = runBlocking {
        val chapter = converter.find(seriesRef)!!.find { it.name == name } ?: return@runBlocking Outcome.Done
        converter.convert(chapter)
    }

    private fun Map<String, ByteArray>.text() = mapValues { it.value.decodeToString() }

    /** What each page of [files] plays, read as the app reads a download. */
    private fun played(files: Map<String, ByteArray>): Map<String, String?> {
        dir.listFiles()!!.forEach { it.delete() }
        files.forEach { (name, data) -> File(dir, name).writeBytes(data) }
        val support = ChapterAudioSupport(
            mockk(),
            mockk(),
            ReaderPreferences(InMemoryPreferenceStore()),
            mockk(),
            appXml,
        )
        val pages = files.keys.filter { it.endsWith(".jpg") }.sorted()
            .mapIndexed { i, name -> ReaderPage(i).also { it.name = name } }
        return support.attachOffline(pages, UniFile.fromFile(dir))
            .associate { page -> page.name!! to page.musicFile?.let { File(dir, it).readText() } }
    }

    /** ComicInfo.xml without its music. */
    private fun withoutMusic(
        info: String,
    ) = info.replace(Regex("<mh:Music.*</mh:Music>", RegexOption.DOT_MATCHES_ALL), "")

    private fun shouldBeConverted(files: Map<String, ByteArray>) {
        val text = files.text()
        text.keys shouldBe setOf(
            "001.jpg", "002__001.jpg", "002__002.jpg", "003.jpg", "004.jpg", "005.jpg",
            "music_01.audio", "music_02.audio", "ComicInfo.xml",
        )
        oldChapter.text().filterKeys { it.endsWith(".jpg") }.forEach { (name, page) -> text[name] shouldBe page }
        text["music_01.audio"] shouldBe "track b"
        text["music_02.audio"] shouldBe "track a"
        withoutMusic(text.getValue("ComicInfo.xml")).trim() shouldBe COMIC_INFO.trim()
        played(files) shouldBe oldTracks
    }

    @ParameterizedTest
    @ValueSource(strings = ["Ch 1", "Ch 1.cbz"])
    fun `pages and tracks stay as they are, and each page plays what it played`(name: String) {
        fixture.put(name)
        fixture.put("New", mapOf("001.jpg" to "x".toByteArray(), "music_01.mp3" to "y".toByteArray()))

        runBlocking { fixture.converter.find(seriesRef)!!.map { it.name } } shouldBe listOf(name)
        fixture.convert(name) shouldBe Outcome.Done

        shouldBeConverted(fixture.content(name))
        storage.names(SERIES).toSet() shouldBe setOf(name, "New")
        runBlocking { fixture.converter.find(seriesRef) } shouldBe emptyList()
    }

    @ParameterizedTest
    @ValueSource(strings = ["Ch 1", "Ch 1.cbz"])
    fun `a chapter without a ComicInfo gets one`(name: String) {
        fixture.put(name, oldChapter - "ComicInfo.xml")

        fixture.convert(name) shouldBe Outcome.Done

        val files = fixture.content(name)
        files shouldContainKey "ComicInfo.xml"
        played(files) shouldBe oldTracks
    }

    @Test
    fun `a CBZ with its files in a folder keeps them there`() {
        fixture.putCbz("Ch 1.cbz", oldChapter.mapKeys { "wrapped/${it.key}" })

        fixture.convert("Ch 1.cbz") shouldBe Outcome.Done

        val files = fixture.content("Ch 1.cbz")
        files.keys.all { it.startsWith("wrapped/") } shouldBe true
        shouldBeConverted(files.mapKeys { it.key.removePrefix("wrapped/") })
    }

    @ParameterizedTest
    @ValueSource(strings = ["Ch 1", "Ch 1.cbz"])
    fun `killed at any step, nothing is lost and the next run ends the same`(name: String) {
        var steps = 0
        while (true) {
            val run = OldMusicFixture().apply { put(name) }
            run.storage.crashAt = steps
            val isWhole = try {
                val _ = run.convert(name)
                true
            } catch (_: Crash) {
                false
            }
            run.storage.crashAt = Int.MAX_VALUE
            run.storage.powerCut()

            if (!isWhole) {
                val kept = if (name.endsWith(".cbz")) {
                    run.storage.names(SERIES).filter { it == name || it == name + OLD }
                        .flatMap { unzip(run.data(SERIES, it)).text().values }
                } else {
                    run.content(name).text().values
                }
                kept shouldContainAll oldChapter.text().filterKeys { it != "bgm.json" && it != "ComicInfo.xml" }.values
                run.convert(name) shouldBe Outcome.Done
            }
            shouldBeConverted(run.content(name))
            run.storage.names(SERIES) shouldBe listOf(name)
            if (isWhole) break
            steps++
        }
        (steps >= 5) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(strings = ["Ch 1", "Ch 1.cbz"])
    fun `a step the storage refuses leaves the chapter for another try`(name: String) {
        val refuse = if (name.endsWith(".cbz")) listOf(name) else listOf("bgm_1f", "ComicInfo.xml")
        refuse.forEach { file ->
            val run = OldMusicFixture().apply { put(name) }
            run.storage.deleteFails = { it == file + OLD || it == "bgm.json" }

            run.convert(name) shouldBe Outcome.Failed(Reason.WRITE)

            run.storage.deleteFails = { false }
            run.convert(name) shouldBe Outcome.Done
            shouldBeConverted(run.content(name))
            run.storage.names(SERIES) shouldBe listOf(name)
        }
    }

    @Test
    fun `a CBZ that can't take its place goes back`() {
        fixture.putCbz("Ch 1.cbz")
        storage.landAsVariant += "Ch 1.cbz"

        fixture.convert("Ch 1.cbz") shouldBe Outcome.Failed(Reason.WRITE)

        storage.names(SERIES) shouldBe listOf("Ch 1.cbz")
        fixture.content("Ch 1.cbz").text() shouldBe oldChapter.text()
    }

    @Test
    fun `a damaged CBZ stays as it is`() {
        val data = zip(oldChapter)
        data[data.toString(Charsets.ISO_8859_1).indexOf("page 3")] = 'q'.code.toByte()
        storage.putFile(SERIES, "Ch 1.cbz", data)

        runBlocking { fixture.converter.convert(OldChapter(seriesRef, "Ch 1.cbz", data.size.toLong())) } shouldBe
            Outcome.Failed(Reason.DAMAGED)

        fixture.data(SERIES, "Ch 1.cbz") shouldBe data
        storage.names(SERIES) shouldBe listOf("Ch 1.cbz")
    }

    @Test
    fun `a CBZ whose new track name is taken stays as it is`() {
        val files = oldChapter + ("music_01.audio" to "another".toByteArray())
        fixture.putCbz("Ch 1.cbz", files)

        fixture.convert("Ch 1.cbz") shouldBe Outcome.Failed(Reason.DAMAGED)

        fixture.content("Ch 1.cbz").text() shouldBe files.text()
    }

    @Test
    fun `a list that can't be read is damaged, and the chapter stays`() {
        val files = oldChapter + ("bgm.json" to "{\"files".toByteArray())
        fixture.putFolder("Ch 1", files)

        fixture.convert("Ch 1") shouldBe Outcome.Failed(Reason.DAMAGED)

        fixture.content("Ch 1").text() shouldBe files.text()
    }

    @Test
    fun `what reads back differently never takes the old one's place`() {
        fixture.putCbz("Ch 1.cbz")
        fixture.files.written = { zip(unzip(it) - "003.jpg") }

        fixture.convert("Ch 1.cbz") shouldBe Outcome.Failed(Reason.WRITE)

        storage.names(SERIES) shouldBe listOf("Ch 1.cbz")
        fixture.content("Ch 1.cbz").text() shouldBe oldChapter.text()
    }

    @Test
    fun `without the space for it a CBZ isn't begun, or not finished`() {
        fixture.putCbz("Ch 1.cbz")
        val needed = zip(oldChapter).size + SPARE_BYTES
        fixture.files.free = needed - 1

        fixture.convert("Ch 1.cbz") shouldBe Outcome.Failed(Reason.SPACE, needed)
        storage.ops shouldBe 0

        fixture.files.free = null
        fixture.files.writeFails = "write failed: ENOSPC (No space left on device)"
        fixture.convert("Ch 1.cbz") shouldBe Outcome.Failed(Reason.SPACE, needed)
        storage.names(SERIES) shouldBe listOf("Ch 1.cbz")
        fixture.content("Ch 1.cbz").text() shouldBe oldChapter.text()
    }

    @Test
    fun `a chapter deleted or downloaded again meanwhile isn't touched`() {
        fixture.putCbz("Ch 1.cbz")
        fixture.files.onWrite = { storage.dir(SERIES)!!.children.remove("Ch 1.cbz") }
        fixture.convert("Ch 1.cbz") shouldBe Outcome.Gone
        storage.names(SERIES) shouldBe emptyList()

        val new = zip(mapOf("001.jpg" to "new page".toByteArray()))
        fixture.putCbz("Ch 1.cbz")
        fixture.files.onWrite = { storage.putFile(SERIES, "Ch 1.cbz", new) }
        fixture.convert("Ch 1.cbz") shouldBe Outcome.Gone
        fixture.data(SERIES, "Ch 1.cbz") shouldBe new
        storage.names(SERIES) shouldBe listOf("Ch 1.cbz")

        runBlocking { fixture.converter.convert(OldChapter(seriesRef, "Gone")) } shouldBe Outcome.Gone
        runBlocking { fixture.converter.convert(OldChapter(FolderRef("Src", "Gone"), "Ch 1")) } shouldBe Outcome.Gone
    }

    @Test
    fun `stopped within a CBZ, only the old one is left`() = runBlocking<Unit> {
        fixture.putCbz("Ch 1.cbz")
        val chapter = fixture.converter.find(seriesRef)!!.single()
        val job = launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            val _ = fixture.converter.convert(chapter)
        }
        fixture.files.onWrite = { job.cancel() }
        job.join()

        job.isCancelled shouldBe true
        storage.names(SERIES) shouldBe listOf("Ch 1.cbz")
        fixture.content("Ch 1.cbz").text() shouldBe oldChapter.text()
    }

    @Test
    fun `a self-closing ComicInfo, and one that already lists its music`() {
        fixture.putFolder("Ch 1", oldChapter + ("ComicInfo.xml" to "<ComicInfo />".toByteArray()))
        fixture.convert("Ch 1") shouldBe Outcome.Done
        played(fixture.content("Ch 1")) shouldBe oldTracks

        val converted = fixture.content("Ch 1").getValue("ComicInfo.xml").decodeToString()
        fixture.putCbz("Ch 2.cbz", fixture.content("Ch 1") + ("bgm.json" to oldChapter.getValue("bgm.json")))
        fixture.convert("Ch 2.cbz") shouldBe Outcome.Done
        fixture.content("Ch 2.cbz").text()["ComicInfo.xml"] shouldBe converted
        fixture.content("Ch 2.cbz").keys shouldBe fixture.content("Ch 1").keys
    }
}
