package neiro.strict

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider
import dev.detekt.api.config
import org.jetbrains.kotlin.analysis.api.KaExperimentalApi
import org.jetbrains.kotlin.analysis.api.components.KaDiagnosticCheckerFilter
import org.jetbrains.kotlin.analysis.api.components.collectDiagnostics
import org.jetbrains.kotlin.analysis.api.diagnostics.KaSeverity
import org.jetbrains.kotlin.analysis.api.session.analyze
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.psiUtil.parents

class StrictRules : RuleSetProvider {
    override val ruleSetId = RuleSetId("neiro")

    override fun instance() = RuleSet(ruleSetId, listOf(::KotlinWarning, ::RealWait))
}

/** The Kotlin compiler's own warnings. Its option to fail on them can't leave out Mihon's files. */
class KotlinWarning(config: Config) :
    Rule(config, "A warning of the Kotlin compiler"),
    RequiresAnalysisApi {

    private val ignored: List<String> by config(emptyList())

    @OptIn(KaExperimentalApi::class)
    override fun visitKtFile(file: KtFile) = analyze(file) {
        file.collectDiagnostics(KaDiagnosticCheckerFilter.EXTENDED_AND_COMMON_CHECKERS)
            .filter { it.severity == KaSeverity.WARNING && it.factoryName !in ignored }
            .forEach { report(Finding(Entity.from(it.psi), "${it.factoryName}: ${it.defaultMessage}")) }
    }
}

/** Waits by the real clock: slow, and too short once the machine is busy. In a function called from there it isn't seen. */
class RealWait(config: Config) : Rule(config, "A test that waits in real time") {

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        val runs = expression.parents.filterIsInstance<KtCallExpression>().map { it.called }
        if (expression.called in WAITS && runs.firstOrNull { it in RUNNERS } == "runBlocking") {
            report(Finding(Entity.from(expression), "Use runTest, or wait for what happens and not for a time."))
        }
    }

    private val KtCallExpression.called: String? get() = calleeExpression?.text

    private companion object {
        val WAITS = setOf("delay", "withTimeout", "withTimeoutOrNull")
        val RUNNERS = setOf("runBlocking", "runTest")
    }
}
