package neiro.covers

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import dev.icerock.moko.resources.StringResource
import neiro.look.AlertDialog
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Asks for the link of a cover, or what else [title] says. */
@Composable
fun CoverLinkDialog(
    onLink: (HttpUrl) -> Unit,
    title: StringResource = MR.strings.action_edit_cover,
    onDismissRequest: () -> Unit,
) {
    val state = rememberTextFieldState()
    val link = state.text.toString().trim().toHttpUrlOrNull()
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(title)) },
        text = {
            OutlinedTextField(
                state = state,
                modifier = Modifier.focusRequester(focus),
                label = { Text(stringResource(MR.strings.neiro_copy_link)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                lineLimits = TextFieldLineLimits.SingleLine,
            )
        },
        confirmButton = {
            TextButton(
                enabled = link != null,
                onClick = {
                    link?.let(onLink)
                    onDismissRequest()
                },
            ) {
                Text(stringResource(MR.strings.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
    LaunchedEffect(focus) { focus.requestFocus() }
}
