package io.github.schnubbirunkel.boardshelf.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfFillTest {
    private fun shelves(n: Int) = (1..n).map { Shelf(id = it.toLong(), name = "Board $it", position = it - 1) }

    /** [perShelf] boxes of 7.2 cm on each of [n] boards, ids counting up in shelf order. */
    private fun games(n: Int, perShelf: Int): List<Game> = (0 until n * perShelf).map { i ->
        Game(id = 100L + i, name = "G$i", shelfId = (i / perShelf + 1).toLong(), position = i % perShelf)
    }

    private val phone = ShelfFill.capacityCm(411f)
    private val tablet = ShelfFill.capacityCm(800f)

    @Test fun tabletBoardsTakeTwiceAsMany() {
        val g = games(10, 11)
        val plan = ShelfFill.plan(shelves(10), g, tablet) { true }
        val perBoard = (tablet / ShelfFill.widthCm(g[0])).toInt()
        assertEquals(perBoard, plan.order.getValue(1L).size)
        // order of all boxes is kept
        assertEquals(g.map { it.id }, plan.order.values.flatten())
        assertTrue(plan.newBoards.isEmpty())
        // empty automatic boards at the end are removed
        assertEquals(10 - plan.order.size, plan.removeBoards.size)
        assertEquals((110 + perBoard - 1) / perBoard, plan.order.size)
    }

    @Test fun renamedEmptyBoardsAreKept() {
        val s = shelves(10).map { if (it.id == 10L) it.copy(name = "Kennerspiele") else it }
        val plan = ShelfFill.plan(s, games(10, 11), tablet) { it.name.startsWith("Board") }
        assertTrue(plan.removeBoards.isEmpty())
        assertTrue(plan.order.getValue(10L).isEmpty())
    }

    @Test fun narrowerScreenAddsBoards() {
        val g = games(2, 22)
        val plan = ShelfFill.plan(shelves(2), g, phone) { true }
        assertTrue(plan.newBoards.isNotEmpty())
        assertEquals(g.map { it.id }, plan.order.values.flatten() + plan.newBoards.flatten())
    }

    @Test fun underfilledDetection() {
        assertTrue(ShelfFill.looksUnderfilled(shelves(10), games(10, 11), tablet))
        assertFalse(ShelfFill.looksUnderfilled(shelves(10), games(10, 11), phone))
        assertFalse(ShelfFill.looksUnderfilled(shelves(1), games(1, 5), tablet))
    }

    @Test fun tabletLayoutIsOverfilledOnPhone() {
        val g = games(10, 11)
        val plan = ShelfFill.plan(shelves(10), g, tablet) { true }
        val onTablet = g.map { game -> game.copy(shelfId = plan.order.entries.first { game.id in it.value }.key) }
        assertTrue(ShelfFill.looksOverfilled(shelves(10), onTablet, phone))
        assertFalse(ShelfFill.looksOverfilled(shelves(10), onTablet, tablet))
    }

    @Test fun reflowAfterImportOnlyForOtherWidth() {
        val g = games(4, 5)
        assertTrue(ShelfFill.needsReflowAfterImport(tablet, shelves(4), g, phone))
        assertTrue(ShelfFill.needsReflowAfterImport(phone, shelves(4), g, tablet))
        assertFalse(ShelfFill.needsReflowAfterImport(phone + 0.5f, shelves(4), g, phone))
        // older backups without the width: only when the boards do not fit this screen
        assertFalse(ShelfFill.needsReflowAfterImport(null, shelves(4), g, phone))
        assertTrue(ShelfFill.needsReflowAfterImport(null, shelves(2), games(2, 30), phone))
    }
}
