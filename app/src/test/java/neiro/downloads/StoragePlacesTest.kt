package neiro.downloads

import android.content.Context
import android.net.Uri
import android.text.TextUtils
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.backup.create.creators.PreferenceBackupCreator
import eu.kanade.tachiyomi.util.storage.DiskUtil
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import neiro.series.FakeSharedPreferences
import neiro.storage.DownloadsMove
import neiro.storage.hasFolder
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.storage.FolderProvider
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import java.io.File

/** Where Mihon's storage puts things, from every state an update or a restore finds the app in. */
class StoragePlacesTest {

    @TempDir
    lateinit var dir: File

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val own get() = File(dir, "own")
    private val picked get() = File(dir, "picked")

    @BeforeEach
    fun setUp() {
        val _ = own.mkdirs()
        val _ = picked.mkdirs()
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { mockk { every { path } returns firstArg<String>() } }
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        mockkStatic(UniFile::class)
        every { UniFile.fromUri(any(), any()) } answers { UniFile.fromFile(File(secondArg<Uri>().path!!)) }
        mockkObject(DiskUtil)
        every { DiskUtil.createNoMediaFile(any(), any()) } returns Unit
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        unmockkObject(DiskUtil)
        unmockkStatic(UniFile::class)
        unmockkStatic(TextUtils::class)
        unmockkStatic(Uri::class)
    }

    /** The app started with the preferences [left]. */
    private inner class App(vararg left: Pair<String, Any>) {
        val shared = FakeSharedPreferences(mapOf(*left))
        val store = AndroidPreferenceStore(shared)
        val preferences = StoragePreferences(
            mockk<FolderProvider> { every { path() } returns own.path },
            store,
        )
        val storage = StorageManager(scope, mockk<Context>(), preferences)

        fun places() = listOf(
            storage.getDownloadsDirectory(),
            storage.getLocalSourceDirectory(),
        ).map { it?.filePath?.removePrefix("${dir.path}/") }
    }

    @Test
    fun `without a folder downloads are in the app, and Local source has none`() {
        // New, and as an app was left that never had one, asked for it or not
        listOf(App(), App("__APP_STATE_neiro_ask_folder" to true)).forEach { app ->
            app.preferences.hasFolder shouldBe false
            app.places() shouldBe listOf("own/downloads", null)
        }
        File(own, "local").exists() shouldBe false
    }

    @Test
    fun `an app with a folder goes on with it`() {
        val app = App(DIR to picked.path)
        app.preferences.hasFolder shouldBe true
        app.preferences.downloadsMove.get() shouldBe DownloadsMove.NONE
        app.places() shouldBe listOf("picked/downloads", "picked/local")
        app.storage.getAutomaticBackupsDirectory()?.filePath shouldBe File(picked, "autobackup").path
        own.list()!!.toList() shouldBe emptyList()
    }

    @Test
    fun `with the folder gone there is no place at all, and it is found again when it is back`() {
        val _ = picked.delete()
        val app = App(DIR to picked.path)
        app.places() shouldBe listOf(null, null)
        app.storage.getAutomaticBackupsDirectory() shouldBe null
        own.list()!!.toList() shouldBe emptyList()
        picked.exists() shouldBe false
        val _ = picked.mkdirs()
        app.places() shouldBe listOf("picked/downloads", "picked/local")
    }

    @Test
    fun `while downloads are on their way they are in the app, the rest in the folder`() {
        listOf("COPYING", "BACK").forEach { move ->
            App(DIR to picked.path, MOVE to move).places() shouldBe listOf("own/downloads", "picked/local")
        }
        App(DIR to picked.path, MOVE to "CLEARING").places() shouldBe listOf("picked/downloads", "picked/local")
        // The folder goes away meanwhile
        val _ = picked.deleteRecursively()
        App(DIR to picked.path, MOVE to "COPYING").places() shouldBe listOf("own/downloads", null)
    }

    @Test
    fun `a backup says nothing of the folder or a move, so a restore changes neither`() {
        val app = App(DIR to picked.path, MOVE to "COPYING", "pref_download_new" to true)
        val backup = PreferenceBackupCreator(mockk(), app.store).createApp(includePrivatePreferences = true)
        backup.map { it.key } shouldBe listOf("pref_download_new")
    }

    private companion object {
        const val DIR = "__APP_STATE_storage_dir"
        const val MOVE = "__APP_STATE_neiro_downloads_move"
    }
}
