package neiro.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowBack
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Search
import neiro.look.lookField
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/**
 * The full-width search field at the top of a tab or a sheet, with the screen's actions inside and [end] after them.
 * [onBack]: what its arrow leaves.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    menu: List<AppBar.AppBarAction>,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    end: @Composable () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    // Back with the keyboard up only closes the keyboard; the field lets go of focus then too, so no cursor stays
    var focused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    var wasImeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        // Not while it is still on its way up
        if (!imeVisible && wasImeVisible && focused) focusManager.clearFocus()
        wasImeVisible = imeVisible
    }
    val look = lookField(focused)
    val searchTextStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal)
    TextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = look?.margin ?: MaterialTheme.padding.medium, vertical = 8.dp)
            .heightIn(min = 56.dp)
            .then(look?.modifier ?: Modifier)
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused },
        textStyle = searchTextStyle,
        placeholder = {
            Text(text = placeholder, style = searchTextStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        leadingIcon = {
            if (query.isEmpty() && onBack == null) {
                Icon(imageVector = MaterialSymbols.Rounded.Search, contentDescription = null)
            } else {
                IconButton(
                    onClick = {
                        if (onBack == null) onQueryChange("") else onBack()
                        focusManager.clearFocus()
                    },
                ) {
                    Icon(
                        imageVector = MaterialSymbols.AutoMirroredRounded.ArrowBack,
                        contentDescription = stringResource(MR.strings.action_bar_up_description),
                    )
                }
            }
        },
        trailingIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            onQueryChange("")
                            focusRequester.requestFocus()
                        },
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.Rounded.Close,
                            contentDescription = stringResource(MR.strings.action_reset),
                        )
                    }
                }
                AppBarActions(menu)
                end()
            }
        },
        singleLine = true,
        shape = look?.shape ?: RoundedCornerShape(26.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                onSearch()
                focusManager.clearFocus()
            },
        ),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = look?.container ?: MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = look?.container ?: MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}
