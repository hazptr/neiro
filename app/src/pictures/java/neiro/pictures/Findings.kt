package neiro.pictures

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.abs

/**
 * What a program can tell of what [view] shows: words of the app that are cut off, text that leaves the screen at its
 * sides or lies over other text of the same row, buttons without a name, and what is smaller than a finger. Names from [Shelf] may be cut.
 * [isPage]: also how far it scrolls, which it isn't to.
 */
internal fun findings(view: View, isPage: Boolean): List<String> {
    val roots = view.all().filterIsInstance<RootForTest>()
    val dp = view.resources.displayMetrics.density
    return roots.toList().flatMap { root ->
        val owner = root.semanticsOwner
        val scrolls = if (isPage) scrolls(owner.rootSemanticsNode, dp) else emptyList()
        texts(owner.unmergedRootSemanticsNode, dp) + targets(owner.rootSemanticsNode, dp) + scrolls
    }.distinct()
}

private fun View.all(): Sequence<View> = sequence {
    yield(this@all)
    if (this@all is ViewGroup) for (at in 0..<childCount) yieldAll(getChildAt(at).all())
}

private fun SemanticsNode.all(): Sequence<SemanticsNode> = sequence {
    yield(this@all)
    children.forEach { yieldAll(it.all()) }
}

private class Text(val node: SemanticsNode, val text: String, val layout: TextLayoutResult) {
    val row = generateSequence(node.parent) { it.parent }.firstOrNull { it.config.isMergingSemanticsOfDescendants }

    /** Where it is, also where that is off the screen. */
    val place = node.positionInRoot.let { Rect(it.x, it.y, it.x + node.size.width, it.y + node.size.height) }
}

private fun texts(root: SemanticsNode, dp: Float): List<String> {
    val width = root.size.width
    val texts = root.all().mapNotNull { node ->
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") ?: return@mapNotNull null
        val layouts = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.firstOrNull()?.let { Text(node, text, it) }
    }.filter { !it.node.boundsInRoot.isEmpty }.toList()
    val cut = texts.filter { it.layout.isCut && !Shelf.isName(it.text) }
        .map { "cut\t${it.text}" }
    val outside = texts.filter { text ->
        val isScrolled = generateSequence(text.node) { it.parent }
            .any { SemanticsProperties.HorizontalScrollAxisRange in it.config }
        !isScrolled && !Shelf.isName(text.text) && (text.place.left < -dp || text.place.right > width + dp)
    }.map { "outside\t${it.text}" }
    val over = texts.filter { it.row != null }.groupBy { it.row!!.id }.values.flatMap { row ->
        row.flatMapIndexed { at, one ->
            // The same words shorter: a row that tries how much of them fits
            row.drop(at + 1).filter { !it.text.startsWith(one.text) && !one.text.startsWith(it.text) }
                .filter { it.place.deflate(dp).overlaps(one.place.deflate(dp)) }
                .map { "over\t${one.text} | ${it.text}" }
        }
    }
    return cut + outside + over + fields(root, dp)
}

/** Fields that are lower than what is typed in them, which then scrolls: the room round it is more than this. */
private fun fields(root: SemanticsNode, dp: Float): List<String> = root.all().mapNotNull { node ->
    val text = node.config.getOrNull(SemanticsProperties.EditableText)?.text ?: return@mapNotNull null
    val layouts = mutableListOf<TextLayoutResult>()
    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    val high = layouts.firstOrNull()?.size?.height ?: return@mapNotNull null
    if (node.size.height - high < 20 * dp) "cut\t$text" else null
}.toList()

/**
 * Not `hasVisualOverflow`, which is also true of a text in more room than it needs. A line may be a bit taller than its
 * place, as Arabic is: that much is empty.
 */
private val TextLayoutResult.isCut: Boolean
    get() = multiParagraph.didExceedMaxLines || multiParagraph.height - size.height > getLineBottom(0) * 0.15f ||
        (0..<lineCount).any { isLineEllipsized(it) || widthOf(it) > size.width + 1 }

/** 0 where it isn't known: right to left in a row that scrolls, a line is so far off that no number can tell. */
private fun TextLayoutResult.widthOf(line: Int): Float =
    if (abs(getLineRight(line)) > 1e6f) 0f else getLineRight(line) - getLineLeft(line)

private fun scrolls(root: SemanticsNode, dp: Float): List<String> = root.all()
    .mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() }
    .filter { it > 0 }
    .map { "scrolls\t${it / dp}" }
    .toList()

private fun targets(root: SemanticsNode, dp: Float): List<String> = root.all()
    .filter { SemanticsActions.OnClick in it.config && SemanticsProperties.Disabled !in it.config }
    // Partly scrolled away
    .filter { it.boundsInRoot.width >= it.size.width - 1 && it.boundsInRoot.height >= it.size.height - 1 }
    .mapNotNull { node ->
        val name = (
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                node.config.getOrNull(SemanticsProperties.Text).orEmpty()
            ).joinToString(" ")
        if (name.isEmpty() && node.config.getOrNull(SemanticsProperties.Role) == Role.Button) {
            return@mapNotNull "nameless\t${node.boundsInRoot}"
        }
        val (width, height) = with(node.touchBoundsInRoot) { width / dp to height / dp }
        if (width >= 47.5f && height >= 47.5f) return@mapNotNull null
        "small\t${name.ifEmpty { "(no name)" }} ${width.toInt()}x${height.toInt()}"
    }
    .toList()
