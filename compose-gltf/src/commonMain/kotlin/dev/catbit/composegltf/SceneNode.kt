package dev.catbit.composegltf

import androidx.compose.runtime.Immutable

/**
 * A node of the glTF file. [SceneState.nodes] has all of them.
 *
 * @property index position in the file's `nodes` array; unique, unlike [name]
 * @property name the raw `node.name`, character by character. Nodes without one get a positional
 * path from their closest named ancestor, such as `Armature>[0]` — see [hasOwnName]
 * @property hasOwnName whether [name] comes from the file
 * @property parentIndex [index] of the node this one is in, or `null` at the root
 * @property parentName [name] of the node this one is in, or `null` at the root
 * @property childCount how many nodes are directly in this one
 * @property extras the node's `extras` as raw JSON, or `null` if it has none
 * @property isPart whether this is a named leaf below some other node, i.e. a piece of the model
 * rather than a group or a scene root
 */
@Immutable
data class SceneNode(
    val index: Int,
    val name: String,
    val hasOwnName: Boolean,
    val parentIndex: Int?,
    val parentName: String?,
    val childCount: Int,
    val extras: String?,
    val isPart: Boolean,
)
