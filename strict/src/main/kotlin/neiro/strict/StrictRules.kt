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
import org.jetbrains.kotlin.psi.KtFile

class StrictRules : RuleSetProvider {
    override val ruleSetId = RuleSetId("neiro")

    override fun instance() = RuleSet(ruleSetId, listOf(::KotlinWarning))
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
