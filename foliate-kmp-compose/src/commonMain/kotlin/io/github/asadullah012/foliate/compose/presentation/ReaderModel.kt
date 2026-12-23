package io.github.asadullah012.foliate.compose.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.asadullah012.foliate.domain.EpubReaderStorage
import io.github.asadullah012.foliate.domain.InMemoryEpubReaderStorage
import io.github.asadullah012.foliate.model.EpubAnnotation
import io.github.asadullah012.foliate.model.EpubBookmark
import io.github.asadullah012.foliate.model.EpubReaderConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.uuid.Uuid

/**
 * Production-ready MVI ViewModel managing the lifecycle, configuration,
 * annotations, bookmarks, and UI state of the EPUB reader.
 */
public open class ReaderModel(
    private val storage: EpubReaderStorage = InMemoryEpubReaderStorage(),
    private val clock: Clock = Clock.System
) : ViewModel() {

    private val _state = MutableStateFlow(ReaderState())
    public val state: StateFlow<ReaderState> = _state.asStateFlow()

    private val _effects = Channel<ReaderEffect>(Channel.BUFFERED)
    public val effects: Flow<ReaderEffect> = _effects.receiveAsFlow()

    private data class Position(val bookId: String, val fraction: Float, val cfi: String)

    private var pendingPosition: Position? = null
    private val progressLock = Mutex()
    private val mutationLock = Mutex()
    private var session = 0L
    private var exiting = false
    private var initialization: Job? = null
    private var brightnessDismissJob: Job? = null
    private var progressSaveJob: Job? = null
    private var progressCeilingJob: Job? = null

    public fun onEvent(event: ReaderEvent) {
        when (event) {
            is ReaderEvent.Init -> beginSession(event)
            is ReaderEvent.OnNavigateBack -> navigateBack()
            is ReaderEvent.ToggleControls -> handleToggleControls()
            is ReaderEvent.UpdateProgress -> handleUpdateProgress(event.progress)
            is ReaderEvent.LocationUpdated -> handleLocationUpdated(event)
            is ReaderEvent.TocLoaded -> _state.update { it.copy(tocItems = event.items) }
            is ReaderEvent.ChangeTheme -> _state.update { it.copy(readerConfig = it.readerConfig.copy(theme = event.theme)) }
            is ReaderEvent.ChangeFontSize -> handleChangeFontSize(event.delta)
            is ReaderEvent.SetFontSize -> handleSetFontSize(event.sizePx)
            is ReaderEvent.ChangeFlow -> _state.update { it.copy(readerConfig = it.readerConfig.copy(flow = event.flow)) }
            is ReaderEvent.ChangeLineHeight -> _state.update { it.copy(readerConfig = it.readerConfig.copy(lineHeight = event.lineHeight)) }
            is ReaderEvent.ChangeMargin -> _state.update { it.copy(readerConfig = it.readerConfig.copy(margin = event.margin)) }
            is ReaderEvent.ChangeTextAlign -> _state.update { it.copy(readerConfig = it.readerConfig.copy(textAlign = event.align)) }
            is ReaderEvent.ChangeFontFamily -> _state.update { it.copy(readerConfig = it.readerConfig.copy(fontFamily = event.family)) }
            is ReaderEvent.ResetAppearance -> _state.update { it.copy(readerConfig = EpubReaderConfig()) }
            is ReaderEvent.OpenSheet -> _state.update { it.copy(activeSheet = event.sheet) }
            is ReaderEvent.CloseSheet -> _state.update { it.copy(activeSheet = null) }
            is ReaderEvent.SearchQueryChanged -> _state.update { it.copy(searchQuery = event.query) }
            is ReaderEvent.SearchResultsLoaded -> _state.update { it.copy(searchResults = event.results, isSearching = false) }
            is ReaderEvent.ToggleBookmark -> mutateStorage { handleToggleBookmark(it) }
            is ReaderEvent.DeleteBookmark -> mutateStorage { handleDeleteBookmark(event.cfi) }
            is ReaderEvent.AdjustBrightness -> handleAdjustBrightness(event.delta)
            is ReaderEvent.EndBrightness -> handleEndBrightness()
            is ReaderEvent.TextSelectionChanged -> _state.update { it.copy(textSelection = event.selection) }
            is ReaderEvent.AddHighlight -> mutateStorage { handleAddHighlight(it, event.color, event.note) }
            is ReaderEvent.DeleteHighlight -> mutateStorage { handleDeleteHighlight(event.cfi) }
            is ReaderEvent.ClearSelection -> _state.update { it.copy(textSelection = null) }
            is ReaderEvent.OnAnnotationClicked -> handleAnnotationClicked(event.cfi)
            is ReaderEvent.DismissAnnotationDetail -> _state.update { it.copy(selectedAnnotation = null) }
            is ReaderEvent.ShowFootnote -> _state.update { it.copy(activeFootnote = event.footnote) }
            is ReaderEvent.DismissFootnote -> _state.update { it.copy(activeFootnote = null) }
            is ReaderEvent.OnError -> _state.update { it.copy(errorMessage = event.message, isLoading = false) }
        }
    }

    private fun navigateBack() {
        if (exiting) return
        exiting = true
        val owner = session
        viewModelScope.launch {
            flushProgress()
            if (session == owner) _effects.send(ReaderEffect.OnNavigateBack)
        }
    }

    private fun beginSession(event: ReaderEvent.Init) {
        session++
        exiting = false
        initialization?.cancel()
        val previous = _state.value
        val sameBook = previous.bookId == event.bookId && previous.filePath == event.filePath
        brightnessDismissJob?.cancel()
        _state.value = ReaderState(
            bookId = event.bookId,
            filePath = event.filePath,
            bookTitle = event.bookTitle,
            readerConfig = previous.readerConfig,
            brightness = previous.brightness
        )
        initialization = viewModelScope.launch {
            flushProgress()
            try {
                restore(event, previous.takeIf { sameBook })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                onEvent(ReaderEvent.OnError("Could not load your reading data. Go back and try again."))
            }
        }
    }

    private suspend fun restore(event: ReaderEvent.Init, previous: ReaderState?) {
        val bookmarks = storage.getBookmarks(event.bookId)
        val annotations = storage.getAnnotations(event.bookId)
        val saved = storage.getProgress(event.bookId)
        currentCoroutineContext().ensureActive()

        // A CFI and its fallback fraction must come from the same publication and source.
        val (activeCfi, fraction) = when {
            !event.initialCfi.isNullOrBlank() || event.initialProgress > 0f ->
                event.initialCfi?.takeIf { it.isNotBlank() } to event.initialProgress
            previous != null && (!previous.currentCfi.isNullOrBlank() || previous.progressFraction > 0f) ->
                previous.currentCfi to previous.progressFraction
            else -> saved?.cfi?.takeIf { it.isNotBlank() } to (saved?.fraction ?: 0f)
        }
        val activeProgress = fraction.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        val isBookmarked = activeCfi != null && bookmarks.any { it.cfi == activeCfi }

        _state.update {
            it.copy(
                bookmarks = bookmarks,
                annotations = annotations,
                progressFraction = activeProgress,
                currentCfi = activeCfi,
                isBookmarked = isBookmarked,
                isLoading = false
            )
        }
    }

    private fun handleToggleControls() {
        _state.update { it.copy(isControlsVisible = !it.isControlsVisible) }
    }

    /**
     * Records the new progress in the state at once, and writes it to storage later.
     *
     * The reader reports a new position many times each second in scrolled mode. A
     * write for each report would give a storage implementation one disk write per
     * report. The state stays current, and only the write waits.
     *
     * Each report puts the write off by [PROGRESS_SAVE_DEBOUNCE_MS]. A long scroll
     * reports without a pause, so a second timer writes the position anyway after
     * [PROGRESS_SAVE_CEILING_MS]. Without that timer a reader who scrolls for ten
     * minutes without a pause would write nothing.
     */
    private fun handleUpdateProgress(progress: Float) {
        val state = _state.value
        if (!progress.isFinite() || state.isLoading || state.errorMessage != null || state.bookId.isBlank()) return
        val clamped = progress.coerceIn(0f, 1f)
        pendingPosition = Position(state.bookId, clamped, state.currentCfi.orEmpty())
        _state.update { it.copy(progressFraction = clamped) }

        progressSaveJob?.cancel()
        progressSaveJob = viewModelScope.launch {
            delay(PROGRESS_SAVE_DEBOUNCE_MS)
            // Stop the other timer, never this one. A coroutine that cancels itself
            // never reaches the write.
            progressCeilingJob?.cancel()
            progressCeilingJob = null
            progressSaveJob = null
            saveProgressNow()
        }

        if (progressCeilingJob == null) {
            progressCeilingJob = viewModelScope.launch {
                delay(PROGRESS_SAVE_CEILING_MS)
                progressSaveJob?.cancel()
                progressSaveJob = null
                progressCeilingJob = null
                saveProgressNow()
            }
        }
    }

    /**
     * Writes the progress that is still waiting, and stops the timer.
     *
     * Call this before the screen closes. The [viewModelScope] ends with the screen,
     * and a write that still waits would never happen.
     */
    private suspend fun flushProgress() {
        progressSaveJob?.cancel()
        progressSaveJob = null
        progressCeilingJob?.cancel()
        progressCeilingJob = null
        saveProgressNow(drain = true)
    }

    internal fun onReaderStopped() {
        viewModelScope.launch { flushProgress() }
    }

    private suspend fun saveProgressNow(drain: Boolean = false) {
        progressLock.withLock {
            do {
                val position = pendingPosition ?: return
                try {
                    storage.saveProgress(position.bookId, position.fraction, position.cfi)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    _effects.trySend(ReaderEffect.ShowMessage("Could not save your reading position."))
                    return
                }
                // A relocation can arrive while the storage implementation suspends.
                if (pendingPosition === position) pendingPosition = null
            } while (drain)
        }
    }

    private fun mutateStorage(change: suspend (ReaderState) -> Unit) {
        // Snapshot before dispatch. Selection and page can change while a write waits.
        val snapshot = _state.value
        val owner = session
        viewModelScope.launch {
            mutationLock.withLock {
                if (session != owner) return@withLock
                try {
                    change(snapshot)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (session == owner) _effects.send(ReaderEffect.ShowMessage("Could not save this change."))
                }
            }
        }
    }

    private fun handleLocationUpdated(event: ReaderEvent.LocationUpdated) {
        val isBookmarked = _state.value.bookmarks.any { it.cfi == event.cfi }
        _state.update {
            it.copy(
                currentCfi = event.cfi,
                progressFraction = event.fraction,
                currentChapterTitle = event.chapterTitle,
                currentSectionIndex = event.sectionIndex,
                totalSections = event.totalSections,
                isBookmarked = isBookmarked
            )
        }
    }

    private fun handleChangeFontSize(delta: Int) {
        val currentSize = _state.value.readerConfig.fontSize
        val newSize = (currentSize + delta).coerceIn(12, 36)
        _state.update { it.copy(readerConfig = it.readerConfig.copy(fontSize = newSize)) }
    }

    private fun handleSetFontSize(sizePx: Int) {
        val newSize = sizePx.coerceIn(12, 36)
        _state.update { it.copy(readerConfig = it.readerConfig.copy(fontSize = newSize)) }
    }

    private suspend fun handleToggleBookmark(snapshot: ReaderState) {
        val cfi = snapshot.currentCfi?.takeIf { it.isNotBlank() } ?: return
        val currentBookmarks = _state.value.bookmarks
        val existing = currentBookmarks.find { it.cfi == cfi }

        if (existing != null) {
            handleDeleteBookmark(cfi)
            return
        }

        val title = snapshot.currentChapterTitle ?: "Section ${snapshot.currentSectionIndex + 1}"
        val bookmark = EpubBookmark(
            cfi = cfi,
            title = title,
            timestamp = clock.now().toEpochMilliseconds(),
            progressFraction = snapshot.progressFraction
        )
        val owner = session
        storage.saveBookmark(_state.value.bookId, bookmark)
        if (owner != session) return
        _state.update {
            it.copy(
                bookmarks = currentBookmarks + bookmark,
                isBookmarked = it.currentCfi == cfi || it.isBookmarked
            )
        }
    }

    private suspend fun handleDeleteBookmark(cfi: String) {
        val owner = session
        storage.deleteBookmark(_state.value.bookId, cfi)
        if (owner != session) return
        _state.update {
            val updated = it.bookmarks.filterNot { b -> b.cfi == cfi }
            it.copy(
                bookmarks = updated,
                isBookmarked = if (it.currentCfi == cfi) false else it.isBookmarked
            )
        }
    }

    private fun handleAdjustBrightness(delta: Float) {
        val current = _state.value.brightness
        val updated = (current + delta).coerceIn(0.05f, 1.0f)
        _state.update {
            it.copy(
                brightness = updated,
                isBrightnessOverlayVisible = true
            )
        }
        viewModelScope.launch {
            _effects.send(ReaderEffect.ApplyWindowBrightness(updated))
        }
        brightnessDismissJob?.cancel()
    }

    private fun handleEndBrightness() {
        brightnessDismissJob?.cancel()
        brightnessDismissJob = viewModelScope.launch {
            delay(1500)
            _state.update { it.copy(isBrightnessOverlayVisible = false) }
        }
    }

    private suspend fun handleAddHighlight(snapshot: ReaderState, color: String, note: String?) {
        val sel = snapshot.textSelection ?: return
        if (sel.cfi.isBlank()) return

        val now = clock.now().toEpochMilliseconds()
        val annotation = EpubAnnotation(
            id = Uuid.random().toString(),
            cfi = sel.cfi,
            text = sel.text,
            color = color,
            note = note,
            timestamp = now
        )
        val owner = session
        storage.saveAnnotation(_state.value.bookId, annotation)
        if (owner != session) return
        _state.update {
            it.copy(
                annotations = it.annotations.filterNot { a -> a.cfi == annotation.cfi } + annotation,
                textSelection = it.textSelection?.takeUnless { selection -> selection == sel }
            )
        }
    }

    private suspend fun handleDeleteHighlight(cfi: String) {
        val owner = session
        storage.deleteAnnotation(_state.value.bookId, cfi)
        if (owner != session) return
        _state.update {
            it.copy(
                annotations = it.annotations.filterNot { a -> a.cfi == cfi },
                selectedAnnotation = if (it.selectedAnnotation?.cfi == cfi) null else it.selectedAnnotation
            )
        }
    }

    private fun handleAnnotationClicked(cfi: String) {
        val now = clock.now().toEpochMilliseconds()
        val clicked = _state.value.annotations.find { it.cfi == cfi }
            ?: EpubAnnotation(
                id = Uuid.random().toString(),
                cfi = cfi,
                text = "",
                color = "#FFEB3B",
                timestamp = now
            )
        _state.update { it.copy(selectedAnnotation = clicked) }
    }

    private companion object {
        /** How long a new reading position waits before it reaches storage. */
        const val PROGRESS_SAVE_DEBOUNCE_MS = 2_000L

        /** The longest that a position waits while the reader reports without a pause. */
        const val PROGRESS_SAVE_CEILING_MS = 10_000L
    }
}
