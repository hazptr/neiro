package neiro.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import neiro.look.LookLabelText
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.lookLabelledGap
import neiro.preview.BannerPicture
import neiro.preview.NO_SOURCE
import neiro.preview.appLocale
import neiro.preview.contentRatingLabel
import neiro.preview.isWebUrl
import neiro.preview.languageName
import neiro.preview.rememberBanner
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The details few series need changed. */
@Composable
internal fun EditMorePage(form: EditForm) = Column(
    Modifier.verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp),
    verticalArrangement = Arrangement.spacedBy(lookLabelledGap()),
) {
    BannerField(form)
    ListField(form, ManyField.Titles, EditPage.TITLES)
    if (hasTwoColumns()) {
        Row(
            Modifier.padding(horizontal = appLook.margin).height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val each = Modifier.weight(1f).fillMaxHeight()
            LanguageField(form, OneField.OriginalLanguage, EditPage.ORIGINAL_LANGUAGE, each)
            LanguageField(form, OneField.Language, EditPage.LANGUAGE, each)
        }
    } else {
        val each = Modifier.padding(horizontal = appLook.margin)
        LanguageField(form, OneField.OriginalLanguage, EditPage.ORIGINAL_LANGUAGE, each)
        LanguageField(form, OneField.Language, EditPage.LANGUAGE, each)
    }
    MenuField(
        form,
        OneField.ContentRating,
        name = MR.strings.preview_content_rating,
        values = listOf(null) + ContentRating.entries,
        modifier = Modifier.padding(horizontal = appLook.margin),
        text = { rating -> stringResource(rating?.let(::contentRatingLabel) ?: MR.strings.none) },
    )
    ListField(form, ManyField.Links, EditPage.LINKS)
    ListField(form, ManyField.Info, EditPage.INFO)
    Beside(
        form,
        listOf(TypedField.RATING to MR.strings.preview_rating, TypedField.VOTES to MR.strings.neiro_edit_votes),
    )
    Beside(
        form,
        listOf(
            TypedField.VIEWS to MR.strings.preview_views,
            TypedField.LIKES to MR.strings.preview_likes,
            TypedField.FOLLOWERS to MR.strings.preview_followers,
        ),
    )
}

@Composable
private fun BannerField(form: EditForm) = Column(Modifier.padding(horizontal = appLook.margin)) {
    val edit = OneField.Banner.edit(form.series.edits)
    val address = OneField.Banner.shown(form.series)
    val mark = form.markOf(edit)
    LookLabelText(
        stringResource(MR.strings.neiro_edit_banner),
        Modifier.padding(bottom = 4.dp),
        mark?.text,
        mark?.spoken,
    )
    val banner = rememberBanner(
        source = if (edit == null) form.draft.source.sourceId else NO_SOURCE,
        url = address.takeIf { isWebUrl(it) || (edit != null && it.startsWith("file:")) },
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(lookCoverShape(RoundedCornerShape(10.dp)))
            .background(lookColors.ink.copy(alpha = 0.09f)),
    ) {
        if (banner != null) BannerPicture(banner, Modifier.fillMaxSize())
    }
    val choices = form.choices(PictureKind.BANNER)
    val picker = rememberPicturePicker(MR.strings.neiro_edit_banner_link, form.actions::setBanner)
    val onNone = { form.actions.done { OneField.Banner.set(it, "") } }.takeIf { address.isNotEmpty() }
    val onReset = { form.actions.done { OneField.Banner.set(it, OneField.Banner.given(it.given)) } }
        .takeIf { edit != null }
    if (choices == null) {
        PictureWords(picker, onNone, onReset)
    } else {
        PictureWords(choices, { form.open(EditPage.BANNER) }, onNone, onReset)
    }
}

@Composable
private fun LanguageField(form: EditForm, field: OneField<String>, page: EditPage, modifier: Modifier) {
    val tag = field.shown(form.series)
    val locale = appLocale()
    PickField(
        name = stringResource(page.title),
        value = remember(tag, locale) { if (tag.isEmpty()) "" else languageName(tag, locale) },
        mark = form.markOf(field.edit(form.series.edits)),
        icon = MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
        onClick = { form.open(page) },
        modifier = modifier,
    )
}
