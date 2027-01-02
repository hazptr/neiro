package neiro.track

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import neiro.library.SeriesKey
import neiro.series.FakeSeriesSettings
import neiro.track.LinkProofs.Companion.TRACKERS_MATCHED
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.model.Track

/** What a link was made by never gets better on its way through the settings, a backup or a migration. */
class LinkProofsTest {

    private val settings = FakeSeriesSettings()
    private val proofs = LinkProofs(settings)
    private val series = Manga.create().copy(id = 1, source = 7, url = "/1")
    private val other = Manga.create().copy(id = 2, source = 8, url = "/2")
    private val links = listOf(link(2, 500), link(3, 30))

    private fun link(tracker: Long, entry: Long) = mockk<Track> {
        every { trackerId } returns tracker
        every { remoteId } returns entry
    }

    private fun stored(value: String?, of: Manga = series) = settings.set(SeriesKey.of(of), TRACKERS_MATCHED, value)

    private fun of(manga: Manga = series) = proofs.of(manga, links).values.toList()

    @Test
    fun `one without a name here is his own or the source's, one of an earlier version only has a name`() {
        mapOf(
            null to listOf(Proof.HIS, Proof.HIS),
            """["2:500"]""" to listOf(Proof.NAME, Proof.HIS),
            """["2:500:NAME_AND_AUTHOR","3:30:SOURCE_ID"]""" to listOf(Proof.NAME_AND_AUTHOR, Proof.SOURCE_ID),
            // It leads elsewhere by now, or a later version knows more
            """["2:501:NAME","3:30:BETTER"]""" to listOf(Proof.HIS, Proof.NAME),
            // Joined from two places
            """["2:500:HIS","2:500"]""" to listOf(Proof.NAME, Proof.HIS),
            "[" to listOf(Proof.NAME, Proof.NAME),
        ).forEach { (value, known) ->
            stored(value)
            withClue(value) { of() shouldBe known }
        }
        stored(null)
        settings.isBroken = true
        of() shouldBe listOf(Proof.NAME, Proof.NAME)
    }

    @Test
    fun `a new proof raises no other link that nobody knows anything of`() {
        stored("[")
        proofs.remove(series, setOf(3))
        proofs.add(series, 2, 500, Proof.HIS)
        of() shouldBe listOf(Proof.HIS, Proof.NAME)
        LinkProofs.readStored("[") shouldBe """["?"]"""
    }

    @Test
    fun `taken along they stay as they were`() = runBlocking<Unit> {
        proofs.add(series, 2, 500, Proof.NAME)
        proofs.add(other, 3, 30, Proof.NAME_AND_AUTHOR)
        proofs.takeAlong(series, other, keepsOwn = true)
        of(other) shouldBe listOf(Proof.NAME, Proof.NAME_AND_AUTHOR)
        stored("[", series)
        proofs.takeAlong(series, other, keepsOwn = false)
        of(other) shouldBe listOf(Proof.NAME, Proof.NAME)
    }
}
