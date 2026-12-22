package dev.catbit.composegltf.internal

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NodeMaterialsTest {

    private val backend = FakeBackend()
    private val materials = NodeMaterials(backend)
    private fun look(node: Int) = backend.assigned[node to 0]?.let(backend.materials::get)

    @Test
    fun nodesPaintedAlikeShareMaterials() {
        val colors = listOf(Color.Red, Color.Green, Color.Yellow, Color.Blue)
        materials.setPaints((0 until 2300).associateWith { colors[it / 2 % 4] })
        materials.flush()
        // 4 colors over 2 original materials.
        assertEquals(8, backend.materials.size)
        assertEquals(2300 * 2, backend.assigned.size)
    }

    @Test
    fun clearingAndRepaintingTheSameTouchesNothing() {
        val paints = (0 until 100).associateWith { Color.Red }
        materials.setPaints(paints)
        materials.flush()
        val changes = backend.materialChanges

        materials.setPaints(emptyMap())
        materials.setPaints(paints)
        materials.flush()
        assertEquals(changes, backend.materialChanges)
    }

    @Test
    fun paintAndHighlightAreIndependent() {
        materials.setPaint(3, Color.Red)
        materials.setHighlight(listOf(3), Color.White)
        materials.flush()
        assertNotNull(look(3)?.second)

        materials.setHighlight(emptyList(), Color.White)
        materials.flush()
        assertContentEquals(Color.Red.toLinear(), look(3)?.first)
        assertNull(look(3)?.second)

        materials.setHighlight(listOf(3), Color.White)
        materials.setPaint(3, null)
        materials.flush()
        assertContentEquals(Color.White.toLinear(), look(3)?.first)
        assertNotNull(look(3)?.second)
    }

    @Test
    fun onlyOneSelectionIsHighlighted() {
        materials.setHighlight(listOf(1), Color.White)
        materials.flush()
        materials.setHighlight(listOf(2), Color.White)
        materials.flush()
        assertNull(look(1))
        assertNotNull(look(2))
    }

    @Test
    fun removingEverythingRestoresTheOriginalsAndLeavesNoMaterialBehind() {
        repeat(50) { materials.setPaint(it, if (it % 3 == 0) Color.Red else Color.Green) }
        materials.setHighlight(listOf(7), Color.White)
        materials.flush()
        materials.setPaints(emptyMap())
        materials.setHighlight(emptyList(), Color.White)
        materials.flush()
        assertTrue(backend.assigned.isEmpty())
        assertTrue(backend.materials.isEmpty())
        assertEquals(0, materials.variantCount)
    }

    @Test
    fun paintIsConvertedToLinear() {
        val linear = Color(0xFF808080).toLinear()
        assertEquals(0.216f, linear[0], 0.002f)
        assertEquals(1f, linear[3])
    }
}
