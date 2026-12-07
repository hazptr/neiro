package neiro.preview

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.markdownAnnotatorConfig
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import eu.kanade.presentation.manga.components.DISALLOWED_MARKDOWN_TYPES
import eu.kanade.presentation.manga.components.MARKDOWN_INLINE_IMAGE_TAG
import eu.kanade.presentation.manga.components.MangaNotesSection
import eu.kanade.presentation.manga.components.MarkdownRender
import eu.kanade.presentation.manga.components.getMarkdownLinkStyle
import mihon.app.di.appGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.findChildOfType
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.clickableNoIndication
import tachiyomi.presentation.core.util.secondaryItemAlpha
import kotlin.math.roundToInt

/**
 * The description with the user's notes, three lines (six with notes) until expanded in place, as Mihon renders it
 * (markdown, selectable text, its image setting); the chevron under it toggles, and so does a tap on the text.
 * [textModifier] goes on the text as shown, under the fade of its last collapsed line.
 */
@Composable
internal fun SeriesDescription(
    mangaId: Long,
    description: String?,
    notes: String,
    defaultExpanded: Boolean,
    onEditNotes: () -> Unit,
    textModifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(mangaId) { mutableStateOf(defaultExpanded) }
    val progress by animateFloatAsState(if (expanded) 1f else 0f, label = "description")
    val context = LocalContext.current
    val loadImages = remember { context.appGraph.uiPreferences.imagesInDescription.get() }
    val annotator = descriptionAnnotator(loadImages, getMarkdownLinkStyle().toSpanStyle())
    val lineHeight = MaterialTheme.typography.bodyMedium.lineHeight
    val lines = if (notes.isBlank()) 3 else 6
    // Written while the text is measured and read right after in the same pass, so the chevron comes with the text
    val overflow = remember { BooleanArray(1) }
    val background = MaterialTheme.colorScheme.background
    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp),
        content = {
            Box(
                modifier = Modifier
                    .clipToBounds()
                    .drawWithContent {
                        drawContent()
                        // Fades the last collapsed line, so the cut reads as "more below"
                        if (overflow[0] && progress < 1f) {
                            val fade = lineHeight.toPx()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    listOf(Color.Transparent, background.copy(alpha = 1f - progress)),
                                    startY = size.height - fade,
                                    endY = size.height,
                                ),
                            )
                        }
                    }
                    .then(textModifier)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
                        val shrunk = (lineHeight.toPx() * lines).roundToInt().coerceAtMost(placeable.height)
                        overflow[0] = placeable.height > shrunk
                        val height = shrunk + ((placeable.height - shrunk) * progress).roundToInt()
                        layout(placeable.width, height) { placeable.place(0, 0) }
                    }
                    .clickableNoIndication { if (overflow[0]) expanded = !expanded },
            ) {
                Column {
                    MangaNotesSection(content = notes, expanded = expanded, onEditNotes = onEditNotes)
                    description?.takeIf { it.isNotBlank() }?.let {
                        SelectionContainer {
                            MarkdownRender(
                                content = it,
                                modifier = Modifier.secondaryItemAlpha(),
                                annotator = annotator,
                                loadImages = loadImages,
                            )
                        }
                    }
                }
            }
            IconButton(onClick = { expanded = !expanded }, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(
                        if (expanded) MR.strings.manga_info_collapse else MR.strings.manga_info_expand,
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.rotate(180f * progress),
                )
            }
        },
    ) { measurables, constraints ->
        val text = measurables[0].measure(constraints.copy(minHeight = 0))
        // Only text that doesn't fit gets the chevron, expanded or not
        val chevron = if (overflow[0]) measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0)) else null
        layout(constraints.maxWidth, text.height + (chevron?.height ?: 0)) {
            text.placeRelative(0, 0)
            chevron?.placeRelative((constraints.maxWidth - chevron.width) / 2, text.height)
        }
    }
}

/** Mihon's description annotator (private there): newlines kept, images as links when they aren't loaded. */
@Composable
private fun descriptionAnnotator(loadImages: Boolean, linkStyle: SpanStyle) = remember(loadImages, linkStyle) {
    markdownAnnotator(
        annotate = { content, child ->
            if (!loadImages && child.type == MarkdownElementTypes.IMAGE) {
                val inlineLink = child.findChildOfType(MarkdownElementTypes.INLINE_LINK)
                val url = inlineLink?.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)
                    ?.getUnescapedTextInNode(content)
                    ?: inlineLink?.findChildOfType(MarkdownElementTypes.AUTOLINK)
                        ?.findChildOfType(MarkdownTokenTypes.AUTOLINK)
                        ?.getUnescapedTextInNode(content)
                    ?: return@markdownAnnotator false
                val textNode = inlineLink?.findChildOfType(MarkdownElementTypes.LINK_TITLE)
                    ?: inlineLink?.findChildOfType(MarkdownElementTypes.LINK_TEXT)
                val altText = textNode?.findChildOfType(MarkdownTokenTypes.TEXT)
                    ?.getUnescapedTextInNode(content).orEmpty()
                withLink(LinkAnnotation.Url(url = url)) {
                    pushStyle(linkStyle)
                    appendInlineContent(MARKDOWN_INLINE_IMAGE_TAG)
                    append(altText)
                    pop()
                }
                return@markdownAnnotator true
            }
            if (child.type in DISALLOWED_MARKDOWN_TYPES) {
                append(content.substring(child.startOffset, child.endOffset))
                return@markdownAnnotator true
            }
            false
        },
        config = markdownAnnotatorConfig(eolAsNewLine = true),
    )
}
