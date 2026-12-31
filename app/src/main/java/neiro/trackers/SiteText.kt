package neiro.trackers

import org.jsoup.parser.Parser

/** The sites' descriptions as plain text. They write HTML, Markdown or BBCode, some all of them. */
internal object SiteText {

    /** [text] without markup, spoilers and who wrote it; null when nothing is left. */
    fun plain(text: String?): String? {
        if (text == null) return null
        val spoilerFree = SPOILERS.fold(text.replace("\r\n", "\n")) { left, spoiler -> left.replace(spoiler, "") }
        val untagged = Parser.unescapeEntities(
            spoilerFree.withoutHtml().replace(BB_CODE, ""),
            false,
        ).withoutHtml() // Some of it was escaped
        return withoutLinkLists(untagged.lines())
            .joinToString("\n") { it.replace(RULE, "").replace(LINK, "$1").replace(TITLE, "") }
            // These go on over the end of a line
            .replace(BOLD, "$2")
            .replace(ITALIC, "$2")
            .replace(ESCAPED, "$1")
            .replace(CREDIT, "")
            .lines()
            .map { line -> line.trim { it.isWhitespace() || it == '\u200B' } }
            .filterNot { it.isCredit() }
            .joinToString("\n")
            .replace(GAP, "\n\n")
            .trim()
            .ifEmpty { null }
    }

    /** Without the lines that only list where to read it, and what stands over those. */
    private fun withoutLinkLists(lines: List<String>): List<String> {
        val kept = lines.map { line ->
            // "His name is [Nemo](...)." has few letters too
            line.takeUnless {
                LINK in it && it.replace(LINK, "").count(Char::isLetter) < LEAST_LETTERS && it.trimEnd().last() !in ENDS
            }
        }
        return kept.filterIndexed { at, line ->
            line != null && !(HEADING.matches(line.trim()) && at + 1 < kept.size && kept[at + 1] == null)
        }.filterNotNull()
    }

    private fun String.withoutHtml(): String = replace(BREAK, "\n").replace(HTML, "")

    private fun String.isCredit(): Boolean = length <= LONGEST_CREDIT &&
        (startsWith("——") || SOURCE_LINE.matches(this) || PUBLISHER_LINE.matches(this))

    private val SPOILERS = listOf(
        Regex("""~!.*?!~""", RegexOption.DOT_MATCHES_ALL),
        Regex("""\[spoiler[^\]]*\].*?\[/spoiler\]""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)),
        Regex("""^:::\s*spoiler.*?^:::\s*$""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.MULTILINE)),
        Regex("""\|\|.+?\|\|"""),
        Regex(""">!.*?!<""", RegexOption.DOT_MATCHES_ALL),
    )
    private val BREAK = Regex("""<br\s*/?>\n?|</p>""", RegexOption.IGNORE_CASE)
    private val HTML = Regex("""</?[a-zA-Z][^>]*>""")
    private val BB_CODE = Regex(
        """\[/?(?:character|person|manga|ranobe|anime|url|img|quote|size|color|b|i|u|s)(?:=[^\]]*)?\]""",
        RegexOption.IGNORE_CASE,
    )
    private val LINK = Regex("""!?\[([^\]\n]*)\]\((?:[^()\s]|\([^()\s]*\))*\)""")
    private val HEADING = Regex("""\*\*[^*]+\*\*:?""")
    private val RULE = Regex("""^\s*(?:-{3,}|\*{3,}|_{3,})\s*$""")
    private val TITLE = Regex("""^#{1,6} """)

    /** As little as there is, up to its end. */
    private const val PARAGRAPH = """(?:(?!\n\s*\n)[\s\S])*?"""
    private val BOLD = Regex("""(?<!\\)(\*\*|__)(\S(?:$PARAGRAPH\S)?)\1""")
    private val ITALIC = Regex("""(?<![\w*\\])([*_])(\S(?:$PARAGRAPH\S)?)(?<!\\)\1(?![\w*])""")
    private val ESCAPED = Regex("""\\([-*_#\[\]().!>~+`|])""")
    private val CREDIT = Regex("""\(Sources?:[^)\n]*\)|\[Written by [^\]\n]*\]""", RegexOption.IGNORE_CASE)
    private val SOURCE_LINE = Regex("""Sources?:.*|(?:Source|Джерело|Источник):? [^.!?]*""", RegexOption.IGNORE_CASE)
    private val PUBLISHER_LINE = Regex("""From [^:]*:""")
    private val GAP = Regex("""\n{3,}""")

    /** Beside links: "Main Story: | Print:". */
    private const val LEAST_LETTERS = 20
    private const val ENDS = ".!?…。"
    private const val LONGEST_CREDIT = 80
}
