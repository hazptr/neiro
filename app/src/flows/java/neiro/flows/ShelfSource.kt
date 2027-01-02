package neiro.flows

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Bundle
import dalvik.system.DelegateLastClassLoader
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Request
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import tachiyomi.core.common.preference.Preference.Companion.appStateKey
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Has an extension's classes come from the test: there is no APK, and no loader for the JVM's own to ask first. */
@Implements(DelegateLastClassLoader::class)
class ExtensionClasses {
    @RealObject
    private lateinit var loader: ClassLoader

    @Implementation
    fun loadClass(name: String, resolve: Boolean): Class<*> = loader.parent.loadClass(name)
}

/** The source of the test's series. The app loads it from an installed extension, as any other. */
class ShelfSource : HttpSource() {
    override val id = ID
    override val name = "Shelf"
    override val lang = "en"
    override val baseUrl = "https://${Sites.SHELF}"
    override val supportsLatest = false

    override suspend fun getPopularManga(page: Int) = MangasPage(emptyList(), hasNextPage = false)
    override suspend fun getLatestUpdates(page: Int) = getPopularManga(page)
    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage {
        asked += query
        val first = found.filter { page == 1 && query in it.title }
        if (first.isNotEmpty()) return MangasPage(first, hasNextPage = true)
        if (searchesOnSite) client.newCall(Request.Builder().url("$baseUrl/search").build()).await().close()
        return getPopularManga(page)
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        if (listsPagesOnSite) client.newCall(Request.Builder().url("$baseUrl${chapter.url}").build()).await().close()
        return (0..1).map { Page(it, imageUrl = "$baseUrl${chapter.url}/$it.png") }
    }

    /** What the app has already, and what is [new]. */
    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        asked += manga.url
        val came = new[manga.url].orEmpty().filter { number -> chapters.none { it.url == "${manga.url}/$number" } }
        val chaptersNow = came.sortedDescending().map { number ->
            SChapter.create().apply {
                url = "${manga.url}/$number"
                name = "Chapter $number"
                chapter_number = number.toFloat()
            }
        }
        return SMangaUpdate(manga, chaptersNow + chapters)
    }

    companion object {
        const val ID = 4_711L
        private const val PACKAGE = "neiro.flows.shelf"
        private const val SIGNATURE = "5e1f"

        /** Chapters it has by now that weren't in the library at first, by the series' address. */
        val new = ConcurrentHashMap<String, List<Int>>()

        /** The series whose details or chapters were asked for, each time, and the words searched for. */
        val asked = CopyOnWriteArrayList<String>()

        /** The first page of a search for them, which has another one. */
        val found = CopyOnWriteArrayList<SManga>()

        /** A search asks [Sites.SHELF] for its last page. */
        @Volatile
        var searchesOnSite = false

        /** The pages of a chapter are only known once [Sites.SHELF] was asked. */
        @Volatile
        var listsPagesOnSite = false

        /** The setting by which the user trusts it. */
        val trusted: Pair<String, Set<String>>
            get() {
                val hash = MessageDigest.getInstance("SHA-256").digest(Signature(SIGNATURE).toByteArray()).toHexString()
                return appStateKey("trusted_extensions") to setOf("$PACKAGE:1:$hash")
            }

        fun install(app: Application) {
            val signed = Shadow.newInstanceOf(SigningInfo::class.java)
            shadowOf(signed).setSignatures(arrayOf(Signature(SIGNATURE)))
            val info = PackageInfo().apply {
                packageName = PACKAGE
                versionName = "1.6.1"
                longVersionCode = 1
                reqFeatures = arrayOf(FeatureInfo().apply { name = "tachiyomi.extension" })
                signingInfo = signed
                applicationInfo = ApplicationInfo().apply {
                    packageName = PACKAGE
                    sourceDir = "/none.apk"
                    metaData = Bundle().apply {
                        putString("tachiyomix.name", "Shelf")
                        putFloat("tachiyomix.extensionLib", 1.6f)
                        putString("tachiyomi.extension.class", ShelfSource::class.java.name)
                    }
                }
            }
            shadowOf(app.packageManager).installPackage(info)
        }
    }
}
