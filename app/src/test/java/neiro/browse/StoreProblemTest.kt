package neiro.browse

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.shouldBe
import kotlinx.serialization.SerializationException
import org.junit.jupiter.api.Test
import tachiyomi.i18n.MR
import java.net.UnknownHostException

class StoreProblemTest {

    @Test
    fun `an address that answers with something else is no store, a silent one may be`() {
        val notOne =
            listOf(HttpException(404), SerializationException("Unexpected"), IllegalArgumentException("No host"))
        notOne.map { storeProblem(it, isOnline = true) }.distinct() shouldBe listOf(MR.strings.neiro_store_not_one)
        val silent =
            listOf(HttpException(503), HttpException(403), HttpException(429), UnknownHostException("store.invalid"))
        silent.map { storeProblem(it, isOnline = true) }.distinct() shouldBe listOf(MR.strings.neiro_store_unreachable)
        storeProblem(UnknownHostException("store.invalid"), isOnline = false) shouldBe MR.strings.exception_offline
    }

    @Test
    fun `an address is taken as it is pasted`() {
        storeAddress(" store.invalid/index.pb\n") shouldBe "https://store.invalid/index.pb"
        storeAddress("http://store.invalid") shouldBe "http://store.invalid"
    }
}
