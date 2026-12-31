package neiro.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import neiro.look.WorkingRing
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.preview.Banner
import neiro.preview.BannerPicture
import neiro.preview.NO_SOURCE
import neiro.story.Quiet
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Every picture of a [kind] there is for a series; a tap takes one. Those still loading keep their place. */
@Composable
internal fun EditPicturesPage(form: EditForm, kind: PictureKind) =
    Column(Modifier.verticalScroll(rememberScrollState())) {
        val isCover = kind == PictureKind.COVER
        val behind = if (isCover) EditPage.MAIN else EditPage.MORE
        val draft = form.draft
        val load = draft.load
        val choices = remember(draft, kind) { draft.choices(kind) }
        val from = choices.map { it.from }
        LaunchedEffect(form.session.id, from, load == null) {
            // The next one of a row may have nobody to ask
            if (load == null) form.open(behind) else form.actions.look(kind)
        }
        val picker = if (isCover) {
            rememberPicturePicker(MR.strings.action_edit_cover) {
                form.actions.setCover(it)
                form.open(behind)
            }
        } else {
            rememberPicturePicker(MR.strings.neiro_edit_banner_link) {
                form.actions.setBanner(it)
                form.open(behind)
            }
        }
        Box(Modifier.padding(horizontal = appLook.margin)) { PictureWords(picker, onNone = null, onReset = null) }

        val source = stringResource(MR.strings.neiro_chapters_source)
        val edited = stringResource(MR.strings.neiro_edit_edited)
        val tiles: List<@Composable () -> Unit> = choices.map { choice ->
            @Composable {
                val name = if (choice.isSource) source else form.actions.nameOf(choice.origin) ?: edited
                Tile(name, load?.pictures.orEmpty(), choice, isCover) {
                    form.actions.choose(kind, choice)
                    form.open(behind)
                }
            }
        } + load?.replies.orEmpty().filterValues { it == Reply.Waiting }.keys.map { who ->
            @Composable { Column { Blank(isCover, isLoading = true, form.actions.tracker(who)?.name.orEmpty()) } }
        }
        val across = when {
            !isCover -> 1
            hasTwoColumns() -> 3
            else -> 2
        }
        Column(
            Modifier.padding(horizontal = appLook.margin).padding(top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            tiles.chunked(across).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { tile -> Box(Modifier.weight(1f)) { tile() } }
                    repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }

@Composable
private fun Tile(
    name: String,
    pictures: Map<PictureFrom, Picture?>,
    choice: PictureChoice,
    isCover: Boolean,
    onClick: () -> Unit,
) {
    val picture = pictures[choice.from]
    Column(
        Modifier.selectable(choice.isShown, enabled = picture != null, role = Role.RadioButton, onClick = onClick),
    ) {
        if (picture == null) {
            val isLoading = choice.from !in pictures
            Blank(isCover, isLoading, name)
            if (!isLoading) Quiet(stringResource(MR.strings.neiro_live_failed))
            return@Column
        }
        val shape = lookCoverShape(RoundedCornerShape(10.dp))
        val rim = if (choice.isShown) Modifier.rim(shape, lookColors.accent) else Modifier
        if (isCover) {
            val cover = remember(picture) {
                MangaCover(mangaId = -1, NO_SOURCE, isMangaFavorite = false, picture.file.path, lastModified = null)
            }
            appLook.cover(cover, "", Modifier.fillMaxWidth().then(rim))
        } else {
            val banner = remember(picture) {
                Banner(ChapterThumbnailImage(NO_SOURCE, picture.file.toUri().toString()))
            }
            BannerPicture(banner, Modifier.fillMaxWidth().height(BANNER).then(rim).clip(shape))
        }
        Name(name, if (choice.isShown) lookColors.accent else lookColors.ink)
        if (picture.width != null && picture.height != null) {
            val spoken = stringResource(MR.strings.neiro_edit_size, picture.width, picture.height)
            Quiet("${picture.width} × ${picture.height}", Modifier.semantics { contentDescription = spoken })
        }
    }
}

@Composable
private fun Name(name: String, color: Color) = Text(
    text = name,
    modifier = Modifier.padding(top = 8.dp),
    color = color,
    style = MaterialTheme.typography.labelLarge,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** The place of a picture that isn't there. */
@Composable
private fun Blank(isCover: Boolean, isLoading: Boolean, name: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .then(if (isCover) Modifier.aspectRatio(2f / 3f) else Modifier.height(BANNER))
            .background(lookColors.ink.copy(alpha = 0.09f), lookCoverShape(RoundedCornerShape(10.dp))),
        contentAlignment = Alignment.Center,
    ) {
        if (isLoading) WorkingRing(Modifier.size(24.dp), strokeWidth = 2.dp)
    }
    Name(name, lookColors.mid)
}

/** A rim of [color] a little outside of a picture. */
private fun Modifier.rim(shape: Shape, color: Color) = drawWithContent {
    drawContent()
    val out = 4.5.dp.toPx()
    val outline = shape.createOutline(Size(size.width + 2 * out, size.height + 2 * out), layoutDirection, this)
    translate(-out, -out) { drawOutline(outline, color, style = Stroke(3.dp.toPx())) }
}

private val BANNER = 92.dp
