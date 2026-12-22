package dev.catbit.composegltf.internal

import dev.catbit.composegltf.SceneNode

/** Answers questions about the nodes of a model without going through all of them. */
internal class NodeTree(val nodes: List<SceneNode>) {

    private val byName: Map<String, List<SceneNode>> = nodes.groupBy { it.name }
    private val children: List<List<Int>> = List(nodes.size) { mutableListOf<Int>() }.also { children ->
        nodes.forEach { node -> node.parentIndex?.let { children[it] += node.index } }
    }

    /** Every node, parents always ahead of their children. */
    val topDown: IntArray = buildList {
        nodes.forEach { if (it.parentIndex == null) addSubtreeOf(it.index) }
    }.toIntArray()

    fun named(name: String): List<SceneNode> = byName[name].orEmpty()

    fun named(names: Collection<String>): List<SceneNode> = names.toSet().flatMap(::named)

    /** The node itself comes first. */
    fun subtreeOf(node: Int): List<Int> = buildList { addSubtreeOf(node) }

    private fun MutableList<Int>.addSubtreeOf(node: Int) {
        var next = size
        add(node)
        while (next < size) addAll(children[this[next++]])
    }

    companion object {
        val Empty = NodeTree(emptyList())
    }
}
