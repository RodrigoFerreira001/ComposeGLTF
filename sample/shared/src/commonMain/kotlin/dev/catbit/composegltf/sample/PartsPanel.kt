package dev.catbit.composegltf.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.catbit.composegltf.SceneNode
import dev.catbit.composegltf.SceneState

@Composable
fun PartsPanel(scene: SceneState, model: SampleModel, tags: MutableMap<String, Tag>, modifier: Modifier = Modifier) {
    val parts = remember(scene.nodes) { scene.nodes.filter { it.isPart } }
    var query by remember(model) { mutableStateOf("") }
    val matches = remember(parts, query) {
        val text = query.trim()
        if (text.isEmpty()) parts else parts.filter { it.name.contains(text, ignoreCase = true) }
    }
    // Whether a part is selected gets asked once per row.
    val selection = remember { derivedStateOf { scene.selectedNodes.mapTo(HashSet()) { it.index } } }
    val list = rememberLazyListState()

    // A part tapped on the model may be anywhere in the list.
    LaunchedEffect(scene.selectedNode) {
        val index = matches.indexOf(scene.selectedNode)
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }

    Column(modifier, Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${tags.size} of ${parts.size} parts painted", Modifier.weight(1f))
            TextButton(onClick = tags::clear, enabled = tags.isNotEmpty()) { Text("Clear") }
            TextButton(
                onClick = {
                    // At once: each change to a snapshot map copies part of it.
                    tags.putAll(matches.mapIndexed { i, part -> part.name to model.tags[i % model.tags.size] })
                },
                enabled = matches.isNotEmpty(),
            ) { Text(if (query.isBlank()) "Paint all" else "Paint found") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Find a part") },
            singleLine = true,
        )
        Text(model.credit, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        LazyColumn(state = list) {
            items(matches, key = { it.index }, contentType = { "part" }) { part ->
                PartRow(
                    part = part,
                    options = model.tags,
                    tag = { tags[part.name] },
                    isSelected = { part.index in selection.value },
                    onClick = {
                        val others = if (scene.isMultiSelection) scene.selectedNodes - part else emptyList()
                        val selection = if (part in scene.selectedNodes) others else others + part
                        if (selection.isEmpty()) scene.clearSelection() else scene.selectNodes(selection.map { it.name })
                    },
                    onTag = { tag ->
                        // Given to the whole selection at once.
                        scene.selectedNodes.forEach {
                            if (tag == null) tags -= it.name else tags[it.name] = tag
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PartRow(
    part: SceneNode,
    options: List<Tag>,
    tag: () -> Tag?,
    isSelected: () -> Boolean,
    onClick: () -> Unit,
    onTag: (Tag?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // Read here, so that a change composes only the rows, and not the list.
    val tag = tag()
    val isSelected = isSelected()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) colors.surfaceContainerHighest else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Row(Modifier, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(tag?.color ?: colors.outlineVariant, CircleShape))
            Column {
                Text(part.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                part.parentName?.let {
                    Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (isSelected) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { option ->
                    FilterChip(
                        selected = tag == option,
                        onClick = { onTag(option.takeIf { it != tag }) },
                        label = { Text(option.label) },
                        leadingIcon = { Box(Modifier.size(10.dp).background(option.color, CircleShape)) },
                    )
                }
            }
        }
    }
}
