package io.github.schnubbirunkel.boardshelf.data

/**
 * How many boxes fit on one board depends on the screen: the shelf is drawn at a fixed scale,
 * so a tablet board holds about twice as many boxes as a phone board. The games stay assigned to
 * their boards (manual rearranging works across boards), so a collection that was filled on a
 * phone leaves the boards of a tablet half empty. [ShelfFill] re-distributes the boxes in their
 * current order so that every board is filled up to the width of this screen.
 */
object ShelfFill {
    /** Same numbers as the shelf drawing (ShelfDims): 4.3 dp per cm, 44 dp frame, 150 dp line height. */
    private const val DP_PER_CM = 4.3f
    private const val FRAME_DP = 44f
    private const val GAP_CM = 0.25f
    private const val MAX_BOX_HEIGHT_CM = (150f - 12f) / DP_PER_CM

    /** Usable width of one board in cm for a screen whose shorter side is [shortSideDp] wide. */
    fun capacityCm(shortSideDp: Float): Float = ((shortSideDp - FRAME_DP) / DP_PER_CM).coerceAtLeast(20f)

    /** Width a box takes on the board in cm, incl. the gap (very tall boxes are drawn scaled down). */
    fun widthCm(g: Game): Float {
        val scale = if (g.boxHeightCm > MAX_BOX_HEIGHT_CM) MAX_BOX_HEIGHT_CM / g.boxHeightCm else 1f
        return g.boxDepthCm * scale + GAP_CM
    }

    data class Plan(
        /** Board id -> game ids from left to right, for every board that is kept. */
        val order: Map<Long, List<Long>>,
        /** How many boxes go onto new boards (in order), each list is one new board. */
        val newBoards: List<List<Long>>,
        /** Boards that end up empty and still carry their automatic name – they are removed. */
        val removeBoards: List<Long>,
    ) {
        /** Number of boards that hold games afterwards. */
        val usedBoards get() = order.values.count { it.isNotEmpty() } + newBoards.size
    }

    /**
     * Fills the boards one after the other, keeping the order of all boxes (board 1 left to right,
     * then board 2, …). [isAutoName] tells whether a board still has its automatic name: empty
     * boards at the end are only removed when they do, renamed boards are always kept.
     */
    fun plan(shelves: List<Shelf>, games: List<Game>, capacityCm: Float, isAutoName: (Shelf) -> Boolean): Plan {
        val sorted = shelves.sortedBy { it.position }
        val byShelf = games.groupBy { it.shelfId }
        val sequence = sorted.flatMap { s -> byShelf[s.id].orEmpty().sortedBy { it.position } } +
            // games whose board no longer exists go to the end
            games.filter { g -> sorted.none { it.id == g.shelfId } }.sortedBy { it.position }
        val boards = ArrayList<MutableList<Long>>()
        var used = 0f
        for (g in sequence) {
            val w = widthCm(g)
            if (boards.isEmpty() || (used + w > capacityCm + 0.01f && boards.last().isNotEmpty())) {
                boards += mutableListOf<Long>(); used = 0f
            }
            boards.last() += g.id
            used += w
        }
        val order = LinkedHashMap<Long, List<Long>>()
        sorted.forEachIndexed { i, s -> order[s.id] = boards.getOrNull(i).orEmpty() }
        val newBoards = if (boards.size > sorted.size) boards.subList(sorted.size, boards.size).map { it.toList() } else emptyList()
        // empty boards at the end that were created automatically are dropped (at least one board stays)
        val remove = ArrayList<Long>()
        for (s in sorted.asReversed()) {
            if (order[s.id].orEmpty().isNotEmpty() || !isAutoName(s)) break
            if (sorted.size - remove.size <= 1) break
            remove += s.id
        }
        remove.forEach { order.remove(it) }
        return Plan(order, newBoards, remove)
    }

    /**
     * True when the boards look as if they were filled on a narrower screen: there are at least two
     * boards with games and even the fullest of them uses less than 3/4 of this screen's width.
     */
    fun looksUnderfilled(shelves: List<Shelf>, games: List<Game>, capacityCm: Float): Boolean {
        val ids = shelves.map { it.id }.toSet()
        val fill = games.filter { it.shelfId in ids }.groupBy { it.shelfId }.values.map { l -> l.sumOf { widthCm(it).toDouble() } }
        if (fill.size < 2) return false
        return fill.max() < capacityCm * 0.75
    }

    /** True when at least one board holds more boxes than fit on this screen (filled on a wider screen). */
    fun looksOverfilled(shelves: List<Shelf>, games: List<Game>, capacityCm: Float): Boolean {
        val ids = shelves.map { it.id }.toSet()
        return games.filter { it.shelfId in ids }.groupBy { it.shelfId }.values
            .any { l -> l.size > 1 && l.sumOf { widthCm(it).toDouble() } > capacityCm + 0.5 }
    }

    /**
     * Whether the boards must be re-filled after a backup (e.g. from Google Drive) was loaded.
     * [sourceCm] is the board width of the device that made the backup (null for older backups,
     * then only boards that are too full for this screen count).
     */
    fun needsReflowAfterImport(
        sourceCm: Float?,
        shelves: List<Shelf>,
        games: List<Game>,
        capacityCm: Float,
    ): Boolean = if (sourceCm != null) kotlin.math.abs(sourceCm - capacityCm) > 1f
    else looksOverfilled(shelves, games, capacityCm) // half-empty boards: the fill hint on the shelf offers it
}
