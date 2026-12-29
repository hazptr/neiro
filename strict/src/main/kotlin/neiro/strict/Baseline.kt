package neiro.strict

import dev.detekt.api.Issue
import dev.detekt.api.ReportingExtension
import dev.detekt.api.SetupContext
import dev.detekt.api.suppressed
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Leaves out what `baseline.txt` lists, one line for each hit, and takes the lines out whose hit is gone. No run adds
 * one, so it only gets shorter; without the file, a run writes it. `neiro.trackers` has no baseline.
 */
class Baseline : ReportingExtension {
    override val id = "NeiroBaseline"

    private lateinit var root: String

    override fun init(context: SetupContext) {
        root = context.basePath.invariantSeparatorsPathString + "/"
    }

    override fun transformIssues(issues: List<Issue>): List<Issue> {
        val file = File(System.getProperty("neiro.baseline"))
        val hits = issues.filterNot { it.suppressed }
        val known = if (file.exists()) file.readLines() else hits.map(::line)
        val left = known.toMutableList()
        val (old, new) = hits.partition { "/neiro/trackers/" !in line(it) && left.remove(line(it)) }
        val kept = old.map(::line).sorted()
        if (kept != known) file.writeText(kept.joinToString("") { "$it\n" })
        return new
    }

    private fun line(issue: Issue): String {
        val path = issue.location.path.invariantSeparatorsPathString.removePrefix(root)
        return "$path ${issue.ruleInstance.id} ${issue.entity.signature.take(SIGNATURE)}".trim()
    }

    private companion object {
        const val SIGNATURE = 160
    }
}
