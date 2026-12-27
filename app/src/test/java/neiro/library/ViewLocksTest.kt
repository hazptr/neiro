package neiro.library

import androidx.fragment.app.FragmentActivity
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.backup.create.creators.CategoriesBackupCreator
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.restore.restorers.CategoriesRestorer
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.isAuthenticationSupported
import eu.kanade.tachiyomi.util.system.toast
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.protobuf.ProtoBuf
import neiro.category.CategoryBackup
import neiro.category.CategoryParents
import neiro.category.setParent
import neiro.data.db.NeiroTables
import neiro.db.TestDatabase
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.data.category.CategoryRepositoryImpl
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category
import kotlin.time.Duration.Companion.seconds

class ViewLocksTest {

    private val opened = mutableListOf<TestDatabase>()

    private fun open() = TestDatabase().also { opened += it }

    @AfterEach
    fun tearDown() {
        opened.forEach { it.close() }
        unmockkAll()
    }

    // 2 and 3 nested under 1
    private val parents = mapOf(2L to 1L, 3L to 1L)

    @Test
    fun `a view is closed while its own lock or its parent's is`() {
        val state = LockState(locks = mapOf(1L to ViewLock.Locked, 3L to ViewLock.Hidden), parents = parents)
        state.closed shouldBe setOf(1L, 2L, 3L)
        state.isHidden(3) shouldBe true
        state.isHidden(2) shouldBe false
        state.isClosed(4) shouldBe false

        // Unlocking the parent opens its lock only: the child with its own stays closed and hidden
        val parentOpen = state.copy(unlocked = state.unlock(1))
        parentOpen.closed shouldBe setOf(3L)
        parentOpen.isHidden(3) shouldBe true
        parentOpen.openedLock(2) shouldBe ViewLock.Locked
        // Revealing opens the hidden locks, not the locked ones
        state.copy(unlocked = state.reveal()).closed shouldBe setOf(1L, 2L, 3L)
        state.copy(unlocked = state.reveal() + 1L).closed shouldBe emptySet()
        // A hidden parent hides its children too
        LockState(mapOf(1L to ViewLock.Hidden), parents).let { hidden ->
            hidden.isHidden(2) shouldBe true
            hidden.hasClosedHidden shouldBe true
        }
    }

    @Test
    fun `hidden views show once there are some and none is closed`() {
        val state = LockState(locks = mapOf(1L to ViewLock.Hidden, 3L to ViewLock.Hidden, 4L to ViewLock.Locked))
        LockState().showsHidden shouldBe false
        LockState(locks = mapOf(4L to ViewLock.Locked), unlocked = setOf(4L)).showsHidden shouldBe false
        state.showsHidden shouldBe false
        state.copy(unlocked = setOf(1L)).showsHidden shouldBe false
        val shown = state.copy(unlocked = setOf(4L)).let { it.copy(unlocked = it.reveal()) }
        shown.showsHidden shouldBe true
        // Hiding again leaves open what is only locked
        shown.hide() shouldBe setOf(4L)
    }

    @Test
    fun `closing a view closes the lock that opened it, and its children's`() {
        // 2 has a lock of its own, 3 only its parent's; 4 stands alone
        val state = LockState(
            locks = mapOf(1L to ViewLock.Hidden, 2L to ViewLock.Locked, 4L to ViewLock.Locked),
            parents = parents,
            unlocked = setOf(1L, 2L, 4L),
        )
        state.isAnyOpen shouldBe true
        state.close(1) shouldBe setOf(4L)
        state.close(2) shouldBe setOf(1L, 4L)
        state.close(3) shouldBe setOf(4L)
        state.close(4) shouldBe setOf(1L, 2L)
        state.copy(unlocked = emptySet()).isAnyOpen shouldBe false
        // A lock taken off since isn't open
        state.copy(unlocked = setOf(9L)).isAnyOpen shouldBe false
    }

    @Test
    fun `All wears the open padlock while any view is open`() {
        val state = LockState(locks = mapOf(1L to ViewLock.Hidden))
        fun opened(locks: LockState, id: Long) =
            ViewLookup(ViewLooks(), emptyMap(), locks)(Category(id, "", 0, 0)).opened
        opened(state, LibraryViews.ALL_ID) shouldBe null
        opened(state.copy(unlocked = setOf(1L)), LibraryViews.ALL_ID) shouldBe ViewLock.Locked
        opened(state.copy(unlocked = setOf(1L)), 1) shouldBe ViewLock.Hidden
    }

    @Test
    fun `hiding an unlocked view closes it, locking it leaves it open`(): Unit = runBlocking {
        val t = open()
        t.category(1, "A")
        val locks = ViewLocks(t.db, CategoryParents(t.db))
        val activity = mockk<FragmentActivity>(relaxed = true)
        mockkObject(AuthenticatorUtil)
        every { activity.isAuthenticationSupported() } returns true
        locks.set(1, ViewLock.Locked)
        locks.opened(1)
        locks.change(activity, 1, ViewLock.Locked, "A") shouldBe true
        locks.current.unlocked shouldBe setOf(1L)
        locks.change(activity, 1, ViewLock.Hidden, "A") shouldBe true
        locks.current.unlocked shouldBe emptySet()
        withTimeout(5.seconds) { locks.state.first { it.isHidden(1) } }
    }

    @Test
    fun `a series in any closed view is hidden, wherever else it is`() {
        val memberships = mapOf(10L to listOf(1L), 11L to listOf(1L, 4L), 12L to listOf(4L))
        LockState.series(memberships, setOf(1L)) shouldBe setOf(10L, 11L)
        LockState.series(memberships, emptySet()) shouldBe emptySet()
    }

    @Test
    fun `locked series are hidden until unlocked, and hidden again on relock`(): Unit = runBlocking {
        val t = open()
        t.category(1, "A")
        t.category(2, "B")
        t.manga(10, favorite = true)
        t.manga(11, favorite = true)
        t.manga(12, favorite = false)
        listOf(10L to 1L, 11L to 2L, 12L to 1L).forEach { (manga, category) ->
            t.exec("INSERT INTO manga_category(manga_id, category_id) VALUES (?, ?)", manga, category)
        }
        val locks = ViewLocks(t.db, CategoryParents(t.db))
        locks.publish()
        locks.set(1, ViewLock.Locked)
        // Not in the library: never counted
        awaitHidden(setOf(10L))

        locks.opened(1)
        awaitHidden(emptySet())
        HiddenSeries.notifiable(listOf(10L, 11L)) { it } shouldBe listOf(11L)

        locks.relock()
        awaitHidden(setOf(10L))

        // Deleting the category takes its lock
        CategoryRepositoryImpl(t.database).delete(1)
        awaitHidden(emptySet())
        locks.get() shouldBe emptyMap()
    }

    private suspend fun awaitHidden(expected: Set<Long>) {
        withTimeout(5.seconds) { HiddenSeries.hidden.first { it == expected } }
    }

    @Test
    fun `a backup carries each lock and restores it by name`(): Unit = runBlocking {
        val source = open()
        listOf("A", "B", "C").forEachIndexed { i, name -> source.category(i + 1L, name) }
        val sourceLocks = ViewLocks(source.db, CategoryParents(source.db))
        sourceLocks.set(1, ViewLock.Locked)
        sourceLocks.set(2, ViewLock.Hidden)
        val repository = CategoryRepositoryImpl(source.database)
        val creator = CategoriesBackupCreator(
            GetCategories(repository),
            CategoryBackup(CategoryParents(source.db), sourceLocks),
        )
        val serializer = BackupCategory.serializer()
        val backup = creator().map {
            ProtoBuf.decodeFromByteArray(serializer, ProtoBuf.encodeToByteArray(serializer, it))
        }
        backup.map { it.name to it.neiroLock } shouldBe listOf("A" to 1, "B" to 2, "C" to null)

        // The target has B hidden already, and A unlocked: a restore locks, it never opens a lock
        val target = open()
        target.category(5, "B")
        val targetLocks = ViewLocks(target.db, CategoryParents(target.db))
        targetLocks.set(5, ViewLock.Hidden)
        val targetRepository = CategoryRepositoryImpl(target.database)
        CategoriesRestorer(
            targetRepository,
            GetCategories(targetRepository),
            mockk(relaxed = true),
            CategoryBackup(CategoryParents(target.db), targetLocks),
        )(backup)

        val ids = targetRepository.getAll().associate { it.name to it.id }
        targetLocks.get() shouldBe mapOf(ids.getValue("A") to ViewLock.Locked, 5L to ViewLock.Hidden)
    }

    @Test
    fun `closed views leave the categories list until unlocked`(): Unit = runBlocking {
        val t = open()
        listOf("A", "B", "C").forEachIndexed { i, name -> t.category(i + 1L, name) }
        val parents = CategoryParents(t.db)
        parents.setParent(2, 1)
        val locks = ViewLocks(t.db, parents)
        val categories = locks.openCategories(GetCategories(CategoryRepositoryImpl(t.database)).subscribe())
        suspend fun awaitNames(expected: List<String>) =
            withTimeout(5.seconds) {
                categories.first { list -> list.filter { it.id > 0 }.map { it.name } == expected }
            }

        awaitNames(listOf("A", "B", "C"))
        // A locked parent takes its child out of the list too
        locks.set(1, ViewLock.Locked)
        awaitNames(listOf("C"))
        locks.opened(1)
        awaitNames(listOf("A", "B", "C"))
        locks.relock()
        awaitNames(listOf("C"))
        // The pickers' synchronous filter agrees
        locks.openNow(listOf(0L, 1L, 2L, 3L)) { it } shouldBe listOf(0L, 3L)
    }

    @Test
    fun `without a screen lock nothing unlocks, and only taking a lock off goes through`(): Unit = runBlocking {
        val t = open()
        t.category(1, "A")
        val locks = ViewLocks(t.db, CategoryParents(t.db))
        locks.set(1, ViewLock.Hidden)
        withTimeout(5.seconds) { locks.state.first { it.locks.isNotEmpty() } }
        val activity = mockk<FragmentActivity>(relaxed = true)
        mockkObject(AuthenticatorUtil)
        mockkStatic("neiro.library.DeviceLockPromptKt")
        mockkStatic("eu.kanade.tachiyomi.util.system.ToastExtensionsKt")
        every { activity.toast(any<StringResource>(), any(), any()) } returns mockk()
        every { activity.isAuthenticationSupported() } returns false
        // Without a lock to check, Android's prompt lets anyone through: it isn't asked
        coEvery { activity.askDeviceLock(any()) } returns true

        locks.unlock(activity, 1, "A") shouldBe false
        locks.reveal(activity, "All") shouldBe false
        locks.current.closed shouldBe setOf(1L)
        coVerify(exactly = 0) { activity.askDeviceLock(any()) }
        // Locking can't be done, unlocking for good can
        locks.change(activity, 1, ViewLock.Locked, "A") shouldBe true
        locks.change(activity, 1, ViewLock.Hidden, "A") shouldBe false
        locks.change(activity, 1, null, "A") shouldBe true
        locks.get() shouldBe emptyMap()

        // With one, taking a lock off asks for it first
        every { activity.isAuthenticationSupported() } returns true
        coEvery { activity.askDeviceLock(any()) } returns false
        locks.set(1, ViewLock.Locked)
        locks.change(activity, 1, null, "A") shouldBe false
        locks.get() shouldBe mapOf(1L to ViewLock.Locked)
        coVerify(exactly = 1) { activity.askDeviceLock(any()) }
    }

    @Test
    fun `what changing a lock takes`() {
        LockChange.of(supported = true, own = null, lock = ViewLock.Locked) shouldBe LockChange.Allowed
        LockChange.of(supported = true, own = ViewLock.Locked, lock = ViewLock.Hidden) shouldBe LockChange.Allowed
        LockChange.of(supported = true, own = ViewLock.Hidden, lock = ViewLock.Locked) shouldBe LockChange.Prompt
        LockChange.of(supported = true, own = ViewLock.Locked, lock = null) shouldBe LockChange.Prompt
        LockChange.of(supported = true, own = ViewLock.Hidden, lock = null) shouldBe LockChange.Prompt
        LockChange.of(supported = false, own = null, lock = ViewLock.Locked) shouldBe LockChange.Refused
        LockChange.of(supported = false, own = ViewLock.Locked, lock = ViewLock.Hidden) shouldBe LockChange.Refused
        LockChange.of(supported = false, own = ViewLock.Locked, lock = null) shouldBe LockChange.Allowed
    }

    @Test
    fun `an unreadable lock table keeps the last state and is read again`(): Unit = runBlocking {
        val t = open()
        t.category(1, "A")
        val locks = ViewLocks(t.db, CategoryParents(t.db))
        locks.set(1, ViewLock.Locked)
        withTimeout(5.seconds) { locks.state.first { it.locks == mapOf(1L to ViewLock.Locked) } }

        t.exec("DROP TABLE neiro_category_lock")
        t.db.changed(NeiroTables.CategoryLock)
        delay(300)
        // Not opened by the failure
        locks.current.closed shouldBe setOf(1L)

        t.exec(NeiroTables.CategoryLock.create)
        t.exec("INSERT INTO neiro_category_lock(category_id, hidden) VALUES (1, 1)")
        withTimeout(10.seconds) { locks.state.first { it.locks == mapOf(1L to ViewLock.Hidden) } }
    }

    @Test
    fun `deleting a locked parent leaves its lock on its children`(): Unit = runBlocking {
        val t = open()
        listOf("A", "B", "C").forEachIndexed { i, name -> t.category(i + 1L, name) }
        val parents = CategoryParents(t.db)
        parents.setParent(2, 1)
        parents.setParent(3, 1)
        val locks = ViewLocks(t.db, parents)
        locks.set(1, ViewLock.Hidden)
        locks.set(3, ViewLock.Locked)
        locks.carryLock(1)
        CategoryRepositoryImpl(t.database).delete(1)
        locks.get() shouldBe mapOf(2L to ViewLock.Hidden, 3L to ViewLock.Hidden)
    }
}
