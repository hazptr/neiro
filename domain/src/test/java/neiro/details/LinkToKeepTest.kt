package neiro.details

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LinkToKeepTest {

    @Test
    fun `an address on the web is kept, one with a login, key or signature in it isn't`() {
        val kept = listOf(
            "https://pictures.example/covers/large/bx101-Xz3aQ.png",
            "http://192.168.1.4:25600/api/v1/series/0D3F/thumbnail",
            "https://pictures.example/poster.jpg?1597699961",
            "https://pictures.example/a.jpg?w=600&v=3f2504e04f8941d39a0c0305e82c3301",
            "https://pictures.example/image?url=https%3A%2F%2Fother.example%2Fa.jpg&w=640",
            "HTTPS://pictures.example/a@2x.jpg",
            "https://pictures.example/image?url=https%3A%2F%2Fother.example%2Fa%402x.jpg",
        )
        val refused = listOf(
            "",
            "file:///data/cover.jpg",
            "content://media/1",
            "data:image/png;base64,iVBORw0KGgo=",
            "/covers/1.jpg",
            "https://",
            "https://pictures.example/a b.jpg",
            "https://me:pass@server.example/cover.jpg",
            "https://server.example/api/image/series-cover?seriesId=4&apiKey=1234",
            "https://server.example/cover?X-Amz-Expires=300&X-Amz-Signature=abc",
            "https://pictures.example/a.jpg?ex=65&is=64&hm=af",
            "https://pictures.example/a.jpg?t%6Fken=1",
            "https://pictures.example/image?url=https%3A%2F%2Fother.example%2Fa.jpg%3Ftoken%3D1",
            "https://pictures.example/a.jpg#access_token=1",
            "https://pictures.example/image?url=https%3A%2F%2Fme%3Apass%40server.example%2Fa.jpg",
            "https://pictures.example/image/https%3A%2F%2Fme%3Apass%40server.example%2Fa.jpg",
            "https://pictures.example/image/https://me:pass@server.example/a.jpg",
            "https://pictures.example/a.jpg?q=" + "a1".repeat(20),
            "https://pictures.example/a.jpg?w=%zz",
            "https://pictures.example/" + "a".repeat(2_000),
        )
        kept.forEach { withClue(it) { isLinkToKeep(it) shouldBe true } }
        refused.forEach { withClue(it.take(99)) { isLinkToKeep(it) shouldBe false } }
    }
}
