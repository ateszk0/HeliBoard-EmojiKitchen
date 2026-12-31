// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.smart.Snippet
import helium314.keyboard.latin.smart.Snippets
import helium314.keyboard.settings.SearchScreen
import helium314.keyboard.settings.dialogs.ThreeButtonAlertDialog

/** Manages the abbreviations and the texts offered for them. */
@Composable
fun SnippetsScreen(onClickBack: () -> Unit) {
    val ctx = LocalContext.current
    var snippets by remember { mutableStateOf(Snippets.load(ctx)) }
    var edited: Snippet? by remember { mutableStateOf(null) } // empty for a new one
    fun store(newSnippets: List<Snippet>) {
        snippets = newSnippets.sortedBy { it.trigger.lowercase() }
        Snippets.save(ctx, snippets)
    }
    SearchScreen(
        onClickBack = onClickBack,
        title = { Text(stringResource(R.string.smart_snippets)) },
        filteredItems = { term ->
            // null is the explanation above the list
            if (term.isBlank()) listOf(null) + snippets
            else snippets.filter { it.trigger.contains(term, true) || it.text.contains(term, true) }
        },
        itemContent = { snippet ->
            if (snippet == null)
                Text(
                    stringResource(R.string.smart_snippets_help),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            else
                Column(Modifier.fillMaxWidth().clickable { edited = snippet }.padding(vertical = 8.dp, horizontal = 16.dp)) {
                    Text(snippet.trigger, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        snippet.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
        }
    )
    edited?.let { snippet ->
        EditSnippetDialog(
            snippet,
            others = snippets - snippet,
            onSave = { store(snippets - snippet + it) },
            onDelete = { store(snippets - snippet) },
            onDismissRequest = { edited = null }
        )
    }
    ExtendedFloatingActionButton(
        onClick = { edited = Snippet("", "") },
        text = { Text(stringResource(R.string.smart_snippet_add)) },
        icon = { Icon(painterResource(R.drawable.ic_edit), null) },
        modifier = Modifier.wrapContentSize(Alignment.BottomEnd).padding(all = 12.dp)
            .then(Modifier.safeDrawingPadding())
    )
}

@Composable
private fun EditSnippetDialog(
    snippet: Snippet,
    others: List<Snippet>,
    onSave: (Snippet) -> Unit,
    onDelete: () -> Unit,
    onDismissRequest: () -> Unit
) {
    var trigger by remember { mutableStateOf(snippet.trigger) }
    var text by remember { mutableStateOf(snippet.text) }
    val used = others.any { it.trigger.equals(trigger, ignoreCase = true) }
    ThreeButtonAlertDialog(
        onDismissRequest = onDismissRequest,
        onConfirmed = { onSave(Snippet(trigger, text)) },
        checkOk = { Snippets.isValidTrigger(trigger) && text.isNotBlank() && !used },
        confirmButtonText = stringResource(R.string.save),
        neutralButtonText = if (snippet.trigger.isEmpty()) null else stringResource(R.string.delete),
        onNeutral = { onDelete(); onDismissRequest() },
        title = { Text(stringResource(R.string.smart_snippet_edit)) },
        scrollContent = true,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(
                    value = trigger,
                    onValueChange = { trigger = it },
                    singleLine = true,
                    isError = used,
                    label = { Text(stringResource(R.string.smart_snippet_trigger)) },
                    supportingText = {
                        Text(stringResource(if (used) R.string.smart_snippet_trigger_used else R.string.smart_snippet_trigger_hint))
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    minLines = 3,
                    label = { Text(stringResource(R.string.smart_snippet_text)) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    )
}
