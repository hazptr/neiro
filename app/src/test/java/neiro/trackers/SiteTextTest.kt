package neiro.trackers

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SiteTextTest {

    @Test
    fun `markup goes, words and paragraphs stay`() {
        SiteText.plain("<p>One &amp; <i>two</i><br/>three</p><p>four</p>") shouldBe "One & two\nthree\nfour"
        SiteText.plain("**One** *two* __three__ 2 * 3 * 4 snake_case_word\n---\n\n\n\n# Four") shouldBe
            "One two three 2 * 3 * 4 snake_case_word\n\nFour"
        SiteText.plain("[b]One[/b] [url=https://a]two[/url] [sic]") shouldBe "One two [sic]"
        SiteText.plain("Road.\n\n*Notes:\n\\- First.\n\\- Second.*\n\n5 \\* 6 is *not* 7\\_8") shouldBe
            "Road.\n\nNotes:\n- First.\n- Second.\n\n5 * 6 is not 7_8"
        SiteText.plain("*One\n\ntwo*\n* a\n* b") shouldBe "*One\n\ntwo*\n* a\n* b"
        SiteText.plain("5 < 6 and 7 > 6") shouldBe "5 < 6 and 7 > 6"
        SiteText.plain("A &lt;i&gt;road&lt;/i&gt;.&lt;br&gt;Long &lt;3") shouldBe "A road.\nLong <3"
    }

    @Test
    fun `spoilers go in every spelling`() {
        listOf("~!end!~", "||end||", ">!end!<", "[spoiler]end[/spoiler]", "[SPOILER=x]a\nend[/SPOILER]")
            .forEach { SiteText.plain("Start. $it") shouldBe "Start." }
        SiteText.plain("Start.\n:::spoiler Title\nend\n:::") shouldBe "Start."
    }

    @Test
    fun `who wrote it goes, a sentence about a source stays`() {
        listOf("(Source: A Paper)", "[Written by MAL Rewrite]", "*Source: A Paper, Vol. 1*", "Source [A](https://a)")
            .forEach { SiteText.plain("Start.\n\n$it") shouldBe "Start." }
        SiteText.plain("From A Paper:  \nStart.") shouldBe "Start."
        SiteText.plain("The source of the river is lost. He looks for it.") shouldBe
            "The source of the river is lost. He looks for it."
    }

    @Test
    fun `lists of links go with what stands over them, a link in a sentence stays as its words`() {
        SiteText.plain("Start.\n\n**Read it at:**\nPrint: [A](https://a/(1)), [B](https://b)") shouldBe "Start."
        SiteText.plain("It is [Nemo](https://a).") shouldBe "It is Nemo."
    }

    @Test
    fun `nothing is null`() {
        listOf(null, "", " \n ", "<br>", "(Source: A)").forEach { SiteText.plain(it) shouldBe null }
    }
}
