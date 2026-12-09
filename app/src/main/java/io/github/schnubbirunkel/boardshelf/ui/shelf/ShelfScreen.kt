package io.github.schnubbirunkel.boardshelf.ui.shelf

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import io.github.schnubbirunkel.boardshelf.ui.theme.GlassCard
import io.github.schnubbirunkel.boardshelf.ui.theme.bouncyClick
import io.github.schnubbirunkel.boardshelf.ui.theme.glass
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.schnubbirunkel.boardshelf.R
import io.github.schnubbirunkel.boardshelf.data.Game
import io.github.schnubbirunkel.boardshelf.data.GameSearch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import coil.compose.AsyncImage
import io.github.schnubbirunkel.boardshelf.ui.app
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.github.schnubbirunkel.boardshelf.data.Repository
import io.github.schnubbirunkel.boardshelf.data.Shelf
import io.github.schnubbirunkel.boardshelf.data.ShelfFill
import io.github.schnubbirunkel.boardshelf.ui.appViewModel
import io.github.schnubbirunkel.boardshelf.ui.box3d.ShelfBox
import io.github.schnubbirunkel.boardshelf.ui.theme.ShelfLabelStyle
import io.github.schnubbirunkel.boardshelf.ui.theme.Deco
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class ShelfUiState(val shelves: List<Shelf>, val games: List<Game>, val spineMode: Boolean)

class ShelfViewModel(private val repo: Repository) : ViewModel() {
    val state = combine(repo.shelves, repo.games, repo.settings.state) { s, g, set ->
        ShelfUiState(s, g, set.spineMode)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        viewModelScope.launch { repo.ensureShelves() }
    }

    fun handover(g: Game) { repo.handover[g.id] = g }

    val batch = repo.batch
    fun loadMissingCovers() { viewModelScope.launch { repo.loadMissingCovers() } }
    fun dismissBatch() = repo.dismissBatch()

    fun applyOrder(order: Map<Long, List<Long>>) {
        viewModelScope.launch { repo.applyOrder(order) }
    }

    val capacityCm = repo.shelfCapacityCm()
    private val fillHintDismissed = kotlinx.coroutines.flow.MutableStateFlow(repo.settings.fillHintDismissedCm >= capacityCm - 1f)

    /** Shown when the boards were filled on a narrower screen (e.g. a backup from the phone on a tablet). */
    val showFillHint = combine(state, fillHintDismissed) { st, dismissed ->
        !dismissed && st != null && ShelfFill.looksUnderfilled(st.shelves, st.games, capacityCm)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun dismissFillHint() {
        repo.settings.fillHintDismissedCm = capacityCm
        fillHintDismissed.value = true
    }

    fun fillShelves() {
        fillHintDismissed.value = true
        viewModelScope.launch { repo.fillShelvesToScreen() }
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShelfScreen(
    onOpenGame: (Long) -> Unit,
    onAdd: () -> Unit,
    onScan: () -> Unit,
    onSettings: () -> Unit,
    onManageShelves: () -> Unit,
    onBggImport: () -> Unit = {},
    /** Opens a game without the shelf animation (from the search results). */
    onOpenGameDirect: (Long) -> Unit = onOpenGame,
) {
    val vm = appViewModel { ShelfViewModel(it) }
    val state by vm.state.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var opening by remember { mutableStateOf<Opening?>(null) }
    var editMode by rememberSaveable { mutableStateOf(false) }
    var confirmFill by remember { mutableStateOf(false) }
    // search: the result list is shown while typing; picking a result hides it and jumps to the box
    var resultsOpen by remember { mutableStateOf(true) }
    var focusId by remember { mutableStateOf<Long?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searching) { if (searching) runCatching { searchFocus.requestFocus() } }
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val headerPx = with(density) { HEADER_HEIGHT.toPx() }
    // One UI: the big title scrolls away, the small bar title fades in
    val collapse = (scroll.value / headerPx).coerceIn(0f, 1f)
    val barTint by animateColorAsState(if (collapse > 0.95f || searching) Color(0xE6161A20) else Color.Transparent, label = "bar")

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = barTint),
                title = {
                    if (searching) {
                        TextField(
                            value = query, onValueChange = { query = it; resultsOpen = true },
                            placeholder = { Text(stringResource(R.string.shelf_search_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                keyboard?.hide()
                                // "search" on the keyboard jumps to the best match, like picking it from the list
                                val st = state
                                if (st != null) GameSearch.search(st.games, query, st.shelves.associate { it.id to it.name })
                                    .firstOrNull()?.let { focusId = it.game.id; resultsOpen = false }
                            }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocus)
                                .onFocusChanged { if (it.isFocused) resultsOpen = true }
                        )
                    } else if (editMode) {
                        Text(stringResource(R.string.shelf_edit_title))
                    } else {
                        Text(stringResource(R.string.app_name), modifier = Modifier.alpha(collapse))
                    }
                },
                actions = {
                    if (searching) IconButton(onClick = { searching = false; query = "" }) { Icon(Icons.Default.Close, stringResource(R.string.action_close)) }
                    if (editMode) androidx.compose.material3.TextButton(onClick = { editMode = false }) { Text(stringResource(R.string.action_done)) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.shelf_edit_title)) }, onClick = { menu = false; editMode = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_manage_shelves)) }, onClick = { menu = false; onManageShelves() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.shelf_fill_menu)) }, onClick = { menu = false; confirmFill = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.covers_load_missing)) }, onClick = { menu = false; vm.loadMissingCovers() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.import_title)) }, onClick = { menu = false; onBggImport() })
                            DropdownMenuItem(text = { Text(stringResource(R.string.menu_settings)) }, onClick = { menu = false; onSettings() })
                        }
                    }
                }
            )
        },
        bottomBar = {
            GlassActionBar(
                onSearch = { searching = !searching; if (!searching) query = "" },
                onScan = onScan,
                onAdd = onAdd,
                searching = searching,
            )
        }
    ) { padding ->
        val st = state ?: return@Scaffold
        val shelfNames = remember(st.shelves) { st.shelves.associate { it.id to it.name } }
        val hits = remember(st.games, shelfNames, query, searching) {
            if (searching) GameSearch.search(st.games, query, shelfNames) else emptyList()
        }
        val matchIds = remember(hits, query, searching) {
            if (searching && query.isNotBlank()) hits.map { it.game.id }.toSet() else null
        }
        Box(Modifier.fillMaxSize()) {
            ShelfWall(
                shelves = st.shelves, games = st.games, spineMode = true, matchIds = matchIds,
                focusId = focusId, onFocusDone = { focusId = null },
                hiddenId = opening?.game?.id,
                onOpen = { id, rect -> if (opening == null) st.games.firstOrNull { it.id == id }?.let { vm.handover(it); opening = Opening(it, rect) } },
                onOrder = vm::applyOrder, padding = padding, scroll = scroll, editMode = editMode,
                header = {
                    Column(Modifier.padding(start = 24.dp, end = 24.dp).alpha(1f - collapse)) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(R.string.shelf_count, st.games.size),
                            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
            )
            if (editMode) {
                Text(
                    stringResource(R.string.shelf_edit_hint),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = padding.calculateTopPadding() + 6.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xF0161A20))
                        .glass(RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
            val fillHint by vm.showFillHint.collectAsStateWithLifecycle()
            if (fillHint && !editMode && !searching) {
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = padding.calculateBottomPadding() + 52.dp, start = 24.dp, end = 24.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xF0161A20))
                        .glass(RoundedCornerShape(22.dp))
                        .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.shelf_fill_hint), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
                    androidx.compose.material3.TextButton(onClick = vm::fillShelves) { Text(stringResource(R.string.shelf_fill_action)) }
                    IconButton(onClick = vm::dismissFillHint, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, stringResource(R.string.action_close), Modifier.size(16.dp)) }
                }
            }
            val batch by vm.batch.collectAsStateWithLifecycle()
            batch?.let { b ->
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = padding.calculateBottomPadding() + 6.dp, start = 24.dp, end = 24.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xF0161A20))
                        .glass(RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (b.running) {
                        androidx.compose.material3.CircularProgressIndicator(
                            progress = { if (b.total > 0) b.done.toFloat() / b.total else 0f },
                            modifier = Modifier.size(18.dp), strokeWidth = 2.dp
                        )
                        Text("  " + stringResource(R.string.covers_progress, b.done, b.total, b.covers), style = MaterialTheme.typography.labelLarge)
                    } else {
                        Text(stringResource(R.string.covers_done, b.covers, b.total), style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = vm::dismissBatch, modifier = Modifier.size(28.dp)) { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }
                    }
                }
            }
            if (searching && query.isNotBlank() && resultsOpen) {
                SearchResults(
                    hits = hits,
                    places = remember(st.shelves, st.games) { shelfPlaces(st.shelves, st.games) },
                    topPadding = padding.calculateTopPadding(),
                    onLocate = { id -> keyboard?.hide(); resultsOpen = false; focusId = id },
                    onOpen = { id ->
                        keyboard?.hide()
                        st.games.firstOrNull { it.id == id }?.let(vm::handover)
                        onOpenGameDirect(id)
                    },
                )
            }
            if (st.games.isEmpty()) {
                GlassCard(Modifier.align(Alignment.Center).padding(32.dp)) {
                    Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.shelf_empty_title), style = MaterialTheme.typography.titleLarge)
                        Text(stringResource(R.string.shelf_empty_text), style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = onScan) { Text(stringResource(R.string.action_scan)) }
                            FilledTonalButton(onClick = onAdd) { Text(stringResource(R.string.action_add_game)) }
                        }
                    }
                }
            }
        }
    }
    if (confirmFill) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmFill = false },
            title = { Text(stringResource(R.string.shelf_fill_menu)) },
            text = { Text(stringResource(R.string.shelf_fill_text)) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmFill = false; vm.fillShelves() }) { Text(stringResource(R.string.shelf_fill_action)) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmFill = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    opening?.let { o ->
        OpeningOverlay(o, onFinished = { onOpenGame(o.game.id) }, onReset = { opening = null })
    }
    }
}

private val HEADER_HEIGHT = 96.dp

/** Floating glass pill at the bottom (One UI / Liquid Glass): search, scan, add. */
@Composable
private fun GlassActionBar(onSearch: () -> Unit, onScan: () -> Unit, onAdd: () -> Unit, searching: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .height(64.dp)
            .clip(RoundedCornerShape(32.dp))
            .background(Color(0xF0161A20))
            .glass(RoundedCornerShape(32.dp), 1.3f)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarButton(Icons.Default.Search, stringResource(R.string.action_search), selected = searching, modifier = Modifier.weight(1f), onClick = onSearch)
        BarButton(Icons.Default.QrCodeScanner, stringResource(R.string.action_scan), modifier = Modifier.weight(1f), onClick = onScan)
        BarButton(Icons.Default.Add, stringResource(R.string.action_add_game), primary = true, modifier = Modifier.weight(1.3f), onClick = onAdd)
    }
}

@Composable
private fun BarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier,
    selected: Boolean = false, primary: Boolean = false, onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        when {
            primary -> MaterialTheme.colorScheme.primary
            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            else -> Color.Transparent
        }, label = "barBg"
    )
    val fg = if (primary) MaterialTheme.colorScheme.onPrimary else if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(26.dp))
            .background(bg)
            .bouncyClick(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        Text(" $label", color = fg, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

private data class DragState(
    val id: Long,
    val pointer: Offset,
    val grab: Offset,
    val size: Size,
    val baseOrder: Map<Long, List<Long>>,
    val baseLayout: ShelfLayout,
    val preview: Map<Long, List<Long>>,
) {
    val center get() = pointer - grab + Offset(size.width / 2, size.height / 2)
}

@Composable
private fun ShelfWall(
    shelves: List<Shelf>,
    games: List<Game>,
    spineMode: Boolean,
    /** Ids of the search results; null when not searching. Other boxes are dimmed. */
    matchIds: Set<Long>?,
    /** A box to scroll to and pull out briefly (picked from the search results). */
    focusId: Long?,
    onFocusDone: () -> Unit,
    hiddenId: Long?,
    onOpen: (Long, Rect) -> Unit,
    onOrder: (Map<Long, List<Long>>) -> Unit,
    padding: PaddingValues,
    scroll: androidx.compose.foundation.ScrollState,
    header: @Composable () -> Unit,
    editMode: Boolean = false,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    // "peek": long-press and slide over the boxes – the box under the finger comes out and shows its front
    var peekId by remember { mutableStateOf<Long?>(null) }
    val peekAnims = remember { androidx.compose.runtime.mutableStateMapOf<Long, androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>>() }
    LaunchedEffect(peekId) {
        val cur = peekId
        if (cur != null) {
            val a = peekAnims.getOrPut(cur) { androidx.compose.animation.core.Animatable(0f) }
            launch { a.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.72f, stiffness = 420f)) }
        }
        peekAnims.keys.filter { it != cur }.forEach { id ->
            val a = peekAnims[id] ?: return@forEach
            launch {
                a.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.95f, stiffness = 520f))
                if (peekId != id) peekAnims.remove(id)
            }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize()
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val viewportH = constraints.maxHeight.toFloat()
        val barPx = with(density) { padding.calculateTopPadding().toPx() }
        val topPx = barPx + with(density) { HEADER_HEIGHT.toPx() }
        val bottomPx = with(density) { padding.calculateBottomPadding().toPx() + 88.dp.toPx() }
        val dims = remember(density, widthPx, topPx, bottomPx) { ShelfDims(density, widthPx, topPx, bottomPx) }
        val gamesById = remember(games) { games.associateBy { it.id } }
        val dbOrder = remember(shelves, games) {
            val known = shelves.map { it.id }.toSet()
            val orphans = games.filter { it.shelfId == null || it.shelfId !in known }.map { it.id }
            shelves.mapIndexed { i, s ->
                s.id to (games.filter { it.shelfId == s.id }.sortedBy { it.position }.map { it.id } + if (i == 0) orphans else emptyList())
            }.toMap()
        }
        var order by remember(dbOrder) { mutableStateOf(dbOrder) }
        var drag by remember { mutableStateOf<DragState?>(null) }
        val displayOrder = drag?.preview ?: order
        val layout = remember(shelves, displayOrder, gamesById, dims, spineMode) {
            computeLayout(shelves, displayOrder, gamesById, dims, spineMode)
        }
        val origin = remember { FloatArray(2) }
        val currentLayout by rememberUpdatedState(layout)
        val currentOrder by rememberUpdatedState(order)
        val currentGames by rememberUpdatedState(gamesById)
        val currentSpine by rememberUpdatedState(spineMode)
        val currentShelves by rememberUpdatedState(shelves)

        fun moved(d: DragState, newPointer: Offset): DragState {
            val nd = d.copy(pointer = newPointer)
            val target = d.baseLayout.dropTarget(nd.center, dims) ?: return nd
            return nd.copy(preview = d.baseOrder.withInserted(d.id, target.first, target.second))
        }

        // Auto-scroll while dragging near the top or bottom edge.
        LaunchedEffect(drag != null) {
            while (drag != null) {
                awaitFrame()
                val d = drag ?: break
                val edge = with(density) { 80.dp.toPx() }
                val yInView = d.center.y - scroll.value
                val delta = when {
                    yInView < topPx + edge -> -((topPx + edge - yInView) / edge).coerceAtMost(1f) * 22f
                    yInView > viewportH - edge -> ((yInView - (viewportH - edge)) / edge).coerceAtMost(1f) * 22f
                    else -> 0f
                }
                if (delta != 0f) {
                    val consumed = scroll.scrollBy(delta)
                    if (consumed != 0f) drag = drag?.let { moved(it, it.pointer + Offset(0f, consumed)) }
                }
            }
        }

        // jump to a search result: scroll it to the middle of the screen and let it come out for a moment
        val currentFocusDone by rememberUpdatedState(onFocusDone)
        LaunchedEffect(focusId) {
            val id = focusId ?: return@LaunchedEffect
            val item = currentLayout.items[id]
            if (item != null) {
                val visibleBottom = viewportH - with(density) { padding.calculateBottomPadding().toPx() }
                val target = (item.y + item.h / 2 - (barPx + visibleBottom) / 2).roundToInt().coerceIn(0, scroll.maxValue)
                scroll.animateScrollTo(target, androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 200f))
                peekId = id
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                kotlinx.coroutines.delay(1600)
                if (peekId == id) peekId = null
            }
            currentFocusDone()
        }

        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll, enabled = drag == null && peekId == null)
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(with(density) { layout.totalHeight.toDp() })
                    .onGloballyPositioned { c -> c.positionInWindow().let { origin[0] = it.x; origin[1] = it.y } }
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { p ->
                            val l = currentLayout
                            l.hitTest(p)?.let { id ->
                                val r = l.items.getValue(id).rect
                                onOpen(id, r.translate(Offset(origin[0], origin[1])))
                            }
                        })
                    }
                    .pointerInput(editMode) {
                        if (!editMode) {
                            var finger = Offset.Zero
                            detectDragGesturesAfterLongPress(
                                onDragStart = { p ->
                                    finger = p
                                    currentLayout.peekTarget(p, dims)?.let {
                                        peekId = it
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    finger += amount
                                    val id = currentLayout.peekTarget(finger, dims)
                                    if (id != null && id != peekId) {
                                        peekId = id
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onDragEnd = { peekId = null },
                                onDragCancel = { peekId = null },
                            )
                            return@pointerInput
                        }
                        detectDragGesturesAfterLongPress(
                            onDragStart = { p ->
                                val l = currentLayout
                                val id = l.hitTest(p) ?: return@detectDragGesturesAfterLongPress
                                val item = l.items[id] ?: return@detectDragGesturesAfterLongPress
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val base = currentOrder.without(id)
                                drag = DragState(
                                    id = id, pointer = p, grab = p - Offset(item.x, item.y),
                                    size = Size(item.w, item.h), baseOrder = base,
                                    baseLayout = computeLayout(currentShelves, base, currentGames, dims, currentSpine),
                                    preview = currentOrder,
                                )
                            },
                            onDrag = { change, amount ->
                                val d = drag ?: return@detectDragGesturesAfterLongPress
                                change.consume()
                                drag = moved(d, d.pointer + amount)
                            },
                            onDragEnd = {
                                drag?.let { d ->
                                    order = d.preview
                                    onOrder(d.preview)
                                }
                                drag = null
                            },
                            onDragCancel = { drag = null },
                        )
                    }
            ) {
                Canvas(Modifier.fillMaxSize()) { drawShelf(layout, dims) }
                Box(Modifier.offset { IntOffset(0, barPx.roundToInt()) }) { header() }

                // shelf labels on the boards
                layout.shelves.forEach { sp ->
                    Text(
                        sp.shelf.name,
                        style = ShelfLabelStyle,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .offset { IntOffset((dims.side + dims.inner).roundToInt(), (sp.boardTop + dims.board * 0.18f).roundToInt()) }
                            .background(Deco.label.copy(alpha = 0.9f), RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp)
                    )
                }

                val dragging = drag
                layout.items.values.forEach { item ->
                    if (item.id == dragging?.id || item.id == hiddenId) return@forEach
                    if ((peekAnims[item.id]?.value ?: 0f) > 0.02f) return@forEach
                    val g = gamesById[item.id] ?: return@forEach
                    key(item.id) {
                        val pos by animateIntOffsetAsState(IntOffset(item.x.roundToInt(), item.y.roundToInt()), label = "box")
                        val match = matchIds == null || g.id in matchIds
                        ShelfBox(
                            g, SPINE_YAW, SHELF_PITCH,
                            Modifier
                                .offset { pos }
                                .size(with(density) { item.w.toDp() }, with(density) { item.h.toDp() })
                                .alpha(if (match) 1f else 0.25f)
                        )
                    }
                }

                // boxes pulled out by the peek gesture (the newest on top)
                peekAnims.entries.sortedBy { if (it.key == peekId) 1 else 0 }.forEach { (id, anim) ->
                    val g = gamesById[id] ?: return@forEach
                    val item = layout.items[id] ?: return@forEach
                    key("peek$id") { PeekBox(g, item, anim.value, layout) }
                }

                if (dragging != null) {
                    val g = gamesById[dragging.id]
                    if (g != null) {
                        val tl = dragging.pointer - dragging.grab
                        ShelfBox(
                            g, SPINE_YAW, SHELF_PITCH,
                            Modifier
                                .offset { IntOffset(tl.x.roundToInt(), tl.y.roundToInt()) }
                                .size(with(density) { dragging.size.width.toDp() }, with(density) { dragging.size.height.toDp() })
                                .scale(1.1f)
                                .shadow(16.dp, RoundedCornerShape(2.dp), clip = false)
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawShelf(layout: ShelfLayout, d: ShelfDims) {
    val w = size.width
    if (layout.shelves.isEmpty()) return
    val top = d.startY
    val bottom = layout.shelves.last().boardTop + d.board
    // back panel
    layout.shelves.forEach { sp ->
        drawRect(
            Brush.verticalGradient(
                0f to Color(0xFF07080A), 0.25f to Deco.back, 1f to Color(0xFF22272D),
                startY = sp.top, endY = sp.boardTop
            ),
            topLeft = Offset(d.side, sp.top), size = Size(w - 2 * d.side, sp.height)
        )
        // subtle vertical plank seams of the back panel
        var x = d.side + 90f
        while (x < w - d.side) {
            drawLine(Color(0x0CFFFFFF), Offset(x, sp.top), Offset(x, sp.boardTop), strokeWidth = 2f)
            x += 180f
        }
    }
    val plank = Brush.verticalGradient(listOf(Deco.plankLight, Deco.plank, Deco.plankDark))
    // crown
    drawRect(plank, topLeft = Offset(0f, top), size = Size(w, d.crown))
    // boards
    layout.shelves.forEach { sp ->
        drawRect(
            Brush.verticalGradient(listOf(Deco.plankLight, Deco.plank, Deco.plankDark), startY = sp.boardTop, endY = sp.boardTop + d.board),
            topLeft = Offset(0f, sp.boardTop), size = Size(w, d.board)
        )
        drawLine(Color(0x40FFFFFF), Offset(0f, sp.boardTop + 1f), Offset(w, sp.boardTop + 1f), strokeWidth = 2f)
        for (k in 1..3) {
            val gy = sp.boardTop + d.board * k / 4f
            drawLine(Deco.grain, Offset(0f, gy), Offset(w, gy + (k - 2) * 3f), strokeWidth = 1.5f)
        }
        // shadow that the board casts onto the compartment below
        drawRect(
            Brush.verticalGradient(listOf(Color(0xAA000000), Color.Transparent), startY = sp.boardTop + d.board, endY = sp.boardTop + d.board + 40f),
            topLeft = Offset(d.side, sp.boardTop + d.board), size = Size(w - 2 * d.side, 40f)
        )
    }
    // side walls
    val sideBrush = Brush.horizontalGradient(listOf(Deco.plankDark, Deco.plank, Deco.plankLight, Deco.plank), startX = 0f, endX = d.side)
    drawRect(sideBrush, topLeft = Offset(0f, top), size = Size(d.side, bottom - top))
    val sideBrushR = Brush.horizontalGradient(listOf(Deco.plank, Deco.plankLight, Deco.plank, Deco.plankDark), startX = w - d.side, endX = w)
    drawRect(sideBrushR, topLeft = Offset(w - d.side, top), size = Size(d.side, bottom - top))
}

/** Shelf name and 1-based spot of every game, in the order the shelf shows them. */
private fun shelfPlaces(shelves: List<Shelf>, games: List<Game>): Map<Long, Pair<String, Int>> {
    val known = shelves.map { it.id }.toSet()
    val out = HashMap<Long, Pair<String, Int>>()
    shelves.forEachIndexed { i, s ->
        val onShelf = games.filter { it.shelfId == s.id }.sortedBy { it.position } +
            if (i == 0) games.filter { it.shelfId == null || it.shelfId !in known } else emptyList()
        onShelf.forEachIndexed { k, g -> out[g.id] = s.name to k + 1 }
    }
    return out
}

@Composable
private fun fieldLabel(f: GameSearch.Field): String? = when (f) {
    GameSearch.Field.NAME, GameSearch.Field.SHELF -> null
    GameSearch.Field.DESIGNER -> stringResource(R.string.search_field_designer)
    GameSearch.Field.PUBLISHER -> stringResource(R.string.search_field_publisher)
    GameSearch.Field.CATEGORY -> stringResource(R.string.search_field_category)
    GameSearch.Field.MECHANIC -> stringResource(R.string.search_field_mechanic)
    GameSearch.Field.YEAR -> stringResource(R.string.search_field_year)
    GameSearch.Field.BARCODE -> stringResource(R.string.search_field_barcode)
    GameSearch.Field.NOTES -> stringResource(R.string.search_field_notes)
}

/** Glass panel under the search field: every match with its cover, shelf and spot. */
@Composable
private fun SearchResults(
    hits: List<GameSearch.Hit>,
    places: Map<Long, Pair<String, Int>>,
    topPadding: androidx.compose.ui.unit.Dp,
    onLocate: (Long) -> Unit,
    onOpen: (Long) -> Unit,
) {
    val repo = androidx.compose.ui.platform.LocalContext.current.app().repository
    Box(
        Modifier
            .fillMaxSize()
            .imePadding()
            .padding(top = topPadding + 4.dp, start = 12.dp, end = 12.dp, bottom = 12.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF0161A20))
                .glass(RoundedCornerShape(24.dp))
        ) {
            Text(
                if (hits.isEmpty()) stringResource(R.string.search_none)
                else pluralStringResource(R.plurals.search_results, hits.size, hits.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = if (hits.isEmpty()) 12.dp else 4.dp)
            )
            LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
                items(hits, key = { it.game.id }) { hit ->
                    val g = hit.game
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onLocate(g.id) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val cover: Any? = repo.files.resolve(g.coverPath)?.takeIf { it.exists() } ?: g.imageUrl
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0x22FFFFFF)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (cover != null) AsyncImage(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Text(g.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                g.name + (g.year?.let { " ($it)" } ?: ""),
                                style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            places[g.id]?.let { (shelf, spot) ->
                                Text(
                                    stringResource(R.string.search_place, shelf, spot),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val label = fieldLabel(hit.field)
                            if (label != null && hit.fieldText != null) {
                                Text(
                                    "$label: ${hit.fieldText}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        IconButton(onClick = { onOpen(g.id) }) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.search_open))
                        }
                    }
                }
            }
        }
    }
}
