package io.github.schnubbirunkel.boardshelf.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSearchTest {
    private val games = listOf(
        Game(id = 1, name = "Die Siedler von Catan", publishers = "Kosmos", designers = "Klaus Teuber", year = 1995, shelfId = 10),
        Game(id = 2, name = "Catan: Seefahrer", publishers = "Kosmos", designers = "Klaus Teuber", year = 1997, shelfId = 10),
        Game(id = 3, name = "Azul", publishers = "Next Move, Pegasus Spiele", designers = "Michael Kiesling", year = 2017, shelfId = 11),
        Game(id = 4, name = "Bohnanza", publishers = "Amigo", designers = "Uwe Rosenberg", year = 1997, mechanics = "Hand Management, Trading", shelfId = 11),
        Game(id = 5, name = "Zug um Zug", publishers = "Days of Wonder", designers = "Alan R. Moon", year = 2004, notes = "Mit Märklin-Erweiterung", shelfId = 12),
        Game(id = 6, name = "Queendomino", designers = "Bruno Cathala", ean = "3760269590403", shelfId = 12),
    )
    private val shelves = mapOf(10L to "Strategie", 11L to "Familienspiele", 12L to "Große Schachteln")
    private fun ids(q: String) = GameSearch.search(games, q, shelves).map { it.game.id }

    @Test fun blankQueryFindsNothing() = assertEquals(emptyList<Long>(), ids("  "))

    @Test fun titleStartRanksFirst() = assertEquals(listOf(2L, 1L), ids("catan"))

    @Test fun caseAndAccents() {
        assertEquals(listOf(5L), ids("MARKLIN"))
        assertEquals(listOf(5L), ids("märklin"))
        assertEquals(listOf(5L), ids("maerklin"))
        assertEquals(listOf(6L), ids("que")) // typing must not break on "ue"
        assertEquals(listOf(6L, 5L), ids("grosse")) // shelf "Große Schachteln"
    }

    @Test fun allWordsMustMatch() {
        assertEquals(listOf(4L), ids("rosenberg 1997"))
        assertEquals(listOf(2L), ids("kosmos 1997"))
    }

    @Test fun otherFieldsAndHint() {
        val hit = GameSearch.search(games, "pegasus", shelves).single()
        assertEquals(3L, hit.game.id)
        assertEquals(GameSearch.Field.PUBLISHER, hit.field)
        assertEquals("Pegasus Spiele", hit.fieldText)
        assertEquals(listOf(3L, 4L), ids("familien"))
        assertEquals(listOf(6L), ids("3760269590403"))
    }

    @Test fun yearMustBeExact() {
        assertTrue(ids("199").isEmpty())
        assertEquals(listOf(1L), ids("1995"))
    }
}
