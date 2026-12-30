package neiro.uploads

import eu.kanade.tachiyomi.data.backup.models.BackupManga
import io.kotest.matchers.shouldBe
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test

class UploadPickBackupTest {

    @Test
    fun `picks travel in a series' backup, and a backup without them reads as before`() {
        val picks =
            listOf(UploadPick("/c/1", number = "1.5", volume = "2", language = "pt-br", groups = listOf("a", "b")))
        val backup = BackupManga(source = 1, url = "/m/1").apply { neiroUploadPicks = picks }
        fun roundTrip(of: BackupManga) =
            ProtoBuf.decodeFromByteArray<BackupManga>(ProtoBuf.encodeToByteArray(of)).neiroUploadPicks
        roundTrip(backup) shouldBe picks
        roundTrip(BackupManga(source = 1, url = "/m/1")) shouldBe emptyList()
    }
}
