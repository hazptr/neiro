package neiro.oldmusic

import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.serialization.json.Json
import neiro.downloads.CheckedMoveFs
import neiro.downloads.FakeStorage
import neiro.downloads.FolderRef
import nl.adaptivity.xmlutil.ExperimentalXmlUtilApi
import nl.adaptivity.xmlutil.XmlDeclMode
import nl.adaptivity.xmlutil.core.KtXmlReader
import nl.adaptivity.xmlutil.core.XmlVersion
import nl.adaptivity.xmlutil.serialization.XML
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.metadata.comicinfo.ComicInfo
import tachiyomi.core.metadata.comicinfo.parseComicInfo
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val COMIC_INFO_CLASS = "tachiyomi.core.metadata.comicinfo.ComicInfoKt"

internal const val SERIES = "/Src/Series"
internal val seriesRef = FolderRef("Src", "Series")

/** As the app makes it. */
@OptIn(ExperimentalXmlUtilApi::class)
internal val appXml = XML.v1 {
    policy {
        ignoreUnknownChildren()
        autoPolymorphic = true
    }
    xmlDeclMode = XmlDeclMode.Charset
    xmlVersion = XmlVersion.XML10
    setIndent(2)
}

internal const val COMIC_INFO = """<?xml version="1.0" encoding="UTF-8"?>
<ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <Title>Épisode 1 – 第1話</Title>
  <Unknown a="1">kept</Unknown>
  <ty:PublishingStatusTachiyomi xmlns:ty="http://www.w3.org/2001/XMLSchema">Ongoing</ty:PublishingStatusTachiyomi>
</ComicInfo>
"""

/** A chapter as Neiro 0.21.3.45 left it: a page split in two, a track on two stretches, one that wasn't saved. */
internal val oldChapter: Map<String, ByteArray> = mapOf(
    "001.jpg" to "page 1",
    "002__001.jpg" to "page 2, top",
    "002__002.jpg" to "page 2, foot",
    "003.jpg" to "page 3",
    "004.jpg" to "page 4",
    "005.jpg" to "page 5",
    "bgm_1f" to "track a",
    "bgm_2e" to "track b",
    "ComicInfo.xml" to COMIC_INFO,
    "bgm.json" to """{"version":1,"files":{"https://a.b/1?x=1&y=2":"bgm_1f","b":"bgm_2e","c":"bgm_gone"},"cues":{
        "002__001.jpg":"b","002__002.jpg":"b","003.jpg":"https://a.b/1?x=1&y=2","004.jpg":"c","005.jpg":"b"}}""",
).mapValues { it.value.toByteArray() }

/** What each page plays, by the old list: the track's content. */
internal val oldTracks = mapOf(
    "001.jpg" to null,
    "002__001.jpg" to "track b",
    "002__002.jpg" to "track b",
    "003.jpg" to "track a",
    "004.jpg" to null,
    "005.jpg" to "track b",
)

internal fun zip(files: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        files.forEach { (name, data) ->
            zip.putNextEntry(
                ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = data.size.toLong()
                    compressedSize = size
                    crc = CRC32().apply { update(data) }.value
                },
            )
            zip.write(data)
        }
    }
    return out.toByteArray()
}

internal fun unzip(data: ByteArray): Map<String, ByteArray> = ZipInputStream(data.inputStream()).use { zip ->
    generateSequence { zip.nextEntry }.associateTo(LinkedHashMap()) { it.name to zip.readBytes() }
}

/** [OldMusicFiles] over [storage]. */
internal class FakeMusicFiles(private val storage: FakeStorage) : OldMusicFiles {
    var free: Long? = null

    /** How a write fails. */
    var writeFails: String? = null

    /** Called before an archive is written. */
    var onWrite: () -> Unit = {}

    /** Called with what was written, to change it. */
    var written: (ByteArray) -> ByteArray = { it }

    override fun open(folder: String, name: String): InputStream =
        storage.open(folder, name) ?: throw IOException("No $name")

    override fun archive(folder: String, name: String) = object : OldArchive {
        private val files = unzip(open(folder, name).readBytes()).also {
            if (it.isEmpty()) throw IOException("Not a zip")
        }
        override val entries = files.keys.filterNot { it.endsWith('/') }
        override fun open(entry: String) = files.getValue(entry).inputStream()
        override fun close() = Unit
    }

    override fun write(folder: String, name: String, block: (OutputStream) -> Unit) {
        onWrite()
        check(storage.createFile(folder, name) == name)
        writeFails?.let { throw IOException(it) }
        storage.writeSynced(folder, name, written(ByteArrayOutputStream().also(block).toByteArray()).inputStream())
    }

    override fun freeSpace(folder: String, name: String) = free
}

internal class OldMusicFixture {
    val storage = FakeStorage()
    val fs = CheckedMoveFs(storage)
    val files = FakeMusicFiles(storage)

    /** Called with each lock taken, before what it is for. */
    var onLock: () -> Unit = {}

    val converter = MusicConverter(
        fs,
        files,
        appXml,
        Json { ignoreUnknownKeys = true },
        isMusic = { it.startsWith("music_") || it.startsWith("bgm_") || it == "bgm.json" },
        locked = { _, block ->
            onLock()
            block()
        },
    )

    fun putFolder(name: String, files: Map<String, ByteArray> = oldChapter) = storage.putFolder(SERIES, name, files)

    fun putCbz(name: String, files: Map<String, ByteArray> = oldChapter) = storage.putFile(SERIES, name, zip(files))

    fun data(path: String, name: String): ByteArray =
        (storage.dir(path)!!.children.getValue(name) as FakeStorage.Entry.File).data

    /** What the chapter [name] holds, a folder or a CBZ. */
    fun content(name: String): Map<String, ByteArray> {
        if (name.endsWith(".cbz")) return unzip(data(SERIES, name))
        return storage.names("$SERIES/$name").associateWith { data("$SERIES/$name", it) }
    }

    companion object {
        /** The app's reader and image decoder are Android's, which unit tests don't have. */
        fun mockAndroid() {
            mockkStatic(COMIC_INFO_CLASS)
            every { any<XML>().parseComicInfo(any()) } answers {
                val text = secondArg<InputStream>().readBytes().decodeToString()
                appXml.decodeFromReader(ComicInfo.serializer(), KtXmlReader(text.reader()))
            }
            mockkObject(ImageUtil)
            every { ImageUtil.isImage(any(), any()) } answers { firstArg<String>().endsWith(".jpg") }
        }

        fun unmockAndroid() {
            unmockkStatic(COMIC_INFO_CLASS)
            unmockkObject(ImageUtil)
        }
    }
}
