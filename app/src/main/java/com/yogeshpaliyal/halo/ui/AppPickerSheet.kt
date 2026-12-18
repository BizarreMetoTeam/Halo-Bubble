package com.yogeshpaliyal.halo.ui

import com.yogeshpaliyal.halo.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yogeshpaliyal.halo.data.AppEntry
import com.yogeshpaliyal.halo.data.Prefs
import com.yogeshpaliyal.halo.data.Shortcuts

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(
    apps: List<AppEntry>,
    selected: List<String>,
    onToggle: (AppEntry) -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
    /** Max items that can be ticked; null = no limit. */
    limit: Int? = Prefs.MAX_FAVORITES,
    /** Show each ticked item's position (favourites are ordered; other lists aren't). */
    showOrder: Boolean = true,
    countLabel: ((Int) -> String)? = null,
    /** Extra content under the title, e.g. a folder's name field. */
    header: (@Composable () -> Unit)? = null,
    /** First row of the list, above the apps (e.g. "New folder"). Hidden while searching. */
    leadingRow: (@Composable () -> Unit)? = null,
    /** Shows an edit button on folder, link and app-shortcut rows. */
    onEditFolder: ((AppEntry) -> Unit)? = null,
    /** True while the app list is still being read; shows a spinner under what's ready. */
    loading: Boolean = false,
) {
    val res = LocalContext.current.resources
    val titleText = title ?: stringResource(R.string.picker_title)
    val count: (Int) -> String = countLabel ?: { res.getString(R.string.picker_count, it, limit ?: Prefs.MAX_FAVORITES) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    val full = limit != null && selected.size >= limit

    // Keep the order stable while the sheet is open so rows don't jump as you tick them.
    val initialOrder = remember { selected.toList() }
    val filtered = remember(apps, query) {
        apps.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }
            .sortedBy { app -> initialOrder.indexOf(app.key).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(titleText, style = MaterialTheme.typography.titleLarge)
                    Text(
                        if (full) stringResource(R.string.picker_full, limit ?: 0)
                        else count(selected.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = onDismiss) { Text(stringResource(R.string.done)) }
            }
            if (header != null) {
                Spacer(Modifier.height(12.dp))
                header()
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_apps)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.clear_search))
                        }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(16.dp))
        val showLeading = leadingRow != null && query.isBlank()
        // The rows sit in one grouped surface: each is its own tile, with the
        // group's outer corners rounded more than the joins between tiles.
        val groupSize = filtered.size + if (showLeading) 1 else 0
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            if (showLeading) {
                item(key = "leading") {
                    Box(Modifier.groupedRow(0, groupSize)) { leadingRow?.invoke() }
                }
            }
            itemsIndexed(filtered, key = { _, app -> app.key }) { i, app ->
                val isSelected = app.key in selected
                val enabled = isSelected || !full
                Row(
                    Modifier
                        .groupedRow(i + if (showLeading) 1 else 0, groupSize)
                        .clickable(enabled = enabled) { onToggle(app) }
                        .alpha(if (enabled) 1f else 0.4f)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(app, 40.dp)
                    Spacer(Modifier.width(16.dp))
                    Text(app.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                    if (app.isWork) {
                        Spacer(Modifier.width(8.dp))
                        WorkTag(paused = !app.available)
                    }
                    if (app.action != null) {
                        Spacer(Modifier.width(8.dp))
                        ActionTag()
                    }
                    if (app.isFolder) {
                        Spacer(Modifier.width(8.dp))
                        FolderTag(app.children.size)
                    }
                    if (app.isShortcut) {
                        Spacer(Modifier.width(8.dp))
                        ShortcutTag(app.key)
                    }
                    Spacer(Modifier.weight(1f))
                    if ((app.isFolder || app.isShortcut) && onEditFolder != null) {
                        IconButton(onClick = { onEditFolder(app) }) {
                            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.edit_item, app.label))
                        }
                    }
                    // Fixed-width slots at the end of every row, so the order
                    // numbers and ticks line up in straight columns.
                    if (showOrder) {
                        Box(Modifier.width(OrderSlot), contentAlignment = Alignment.Center) {
                            if (isSelected) {
                                Text(
                                    "${selected.indexOf(app.key) + 1}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    Box(Modifier.size(CheckSlot), contentAlignment = Alignment.Center) {
                        if (isSelected) {
                            Icon(Icons.Rounded.Check, contentDescription = stringResource(R.string.selected), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            if (loading) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    }
                }
            }
        }
    }
}

private val OrderSlot = 24.dp
private val CheckSlot = 24.dp
private val GroupOuterCorner = 20.dp
private val GroupInnerCorner = 4.dp

/** One tile of the picker's grouped surface; [index] of [count] decides which corners are rounded. */
@Composable
private fun Modifier.groupedRow(index: Int, count: Int): Modifier {
    val shape = groupShape(index, count, GroupOuterCorner, GroupInnerCorner)
    return this
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 2.dp)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
}

private fun groupShape(index: Int, count: Int, outer: Dp, inner: Dp): Shape {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** Folder tag for picker rows: "Folder · 3". */
@Composable
fun FolderTag(count: Int) {
    Text(
        stringResource(R.string.folder_tag, count),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** "Link" or "Shortcut" tag for a user-made item. */
@Composable
fun ShortcutTag(key: String) {
    val context = LocalContext.current
    val isLink = remember(key) { Shortcuts.get(context, key)?.isLink == true }
    Text(
        stringResource(if (isLink) R.string.tag_link else R.string.tag_shortcut),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** First row of the favourites picker: start a new folder. */
@Composable
fun NewFolderRow(enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.4f)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.folder_new), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(if (enabled) R.string.folder_new_desc else R.string.folder_new_full),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
