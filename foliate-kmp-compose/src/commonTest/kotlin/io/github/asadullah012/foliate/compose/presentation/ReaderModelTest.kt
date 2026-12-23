package io.github.asadullah012.foliate.compose.presentation

import io.github.asadullah012.foliate.domain.EpubReaderStorage
import io.github.asadullah012.foliate.domain.InMemoryEpubReaderStorage
import io.github.asadullah012.foliate.model.EpubAnnotation
import io.github.asadullah012.foliate.model.EpubBookmark
import io.github.asadullah012.foliate.model.EpubProgress
import io.github.asadullah012.foliate.model.EpubReaderFlow
import io.github.asadullah012.foliate.model.EpubReaderSheet
import io.github.asadullah012.foliate.model.EpubReaderTheme
import io.github.asadullah012.foliate.model.EpubSearchResult
import io.github.asadullah012.foliate.model.EpubTextSelection
import io.github.asadullah012.foliate.model.EpubTocItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testClock = object : Clock {
        override fun now(): Instant = Instant.fromEpochMilliseconds(1700000000000L)
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `opening a different book discards old location and stale search`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        storage.saveProgress("B", 0.2f, "cfi-B")
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init("A", "a.epub", initialCfi = "cfi-A", initialProgress = 0.45f))
        advanceUntilIdle()
        model.onEvent(ReaderEvent.SearchQueryChanged("old query"))
        model.onEvent(ReaderEvent.Init("B", "b.epub", initialCfi = " "))
        advanceUntilIdle()
        assertEquals("cfi-B", model.state.value.currentCfi)
        assertEquals(0.2f, model.state.value.progressFraction)
        assertEquals("", model.state.value.searchQuery)
    }

    @Test
    fun `a late load cannot replace a newer publication`() = runTest(testDispatcher) {
        val storage = object : EpubReaderStorage by InMemoryEpubReaderStorage() {
            override suspend fun getProgress(bookId: String): EpubProgress {
                if (bookId == "A") kotlinx.coroutines.delay(100)
                return EpubProgress(0.4f, bookId)
            }
        }
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init("A", "a.epub"))
        advanceTimeBy(1)
        model.onEvent(ReaderEvent.Init("B", "b.epub"))
        advanceUntilIdle()
        assertEquals("B", model.state.value.currentCfi)
    }

    @Test
    fun `initial state has expected default values`() {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)
        val state = model.state.value

        assertTrue(state.isLoading)
        assertTrue(state.isControlsVisible)
        assertEquals(18, state.readerConfig.fontSize)
        assertEquals(EpubReaderTheme.LIGHT, state.readerConfig.theme)
        assertEquals(EpubReaderFlow.PAGINATED, state.readerConfig.flow)
        assertTrue(state.bookmarks.isEmpty())
        assertTrue(state.annotations.isEmpty())
        assertNull(state.activeSheet)
    }

    @Test
    fun `init loads saved bookmarks annotations and progress from storage`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val bookId = "book-123"
        val savedBookmark = EpubBookmark(cfi = "cfi/1", title = "Chapter 1", timestamp = 1000L, progressFraction = 0.2f)
        val savedAnnotation = EpubAnnotation(id = "ann-1", cfi = "cfi/2", text = "Hello", color = "#FFEB3B")

        storage.saveBookmark(bookId, savedBookmark)
        storage.saveAnnotation(bookId, savedAnnotation)
        storage.saveProgress(bookId, 0.45f, "cfi/3")

        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = bookId, filePath = "/path/book.epub", bookTitle = "Test Book"))
        advanceUntilIdle()

        val state = model.state.value
        assertFalse(state.isLoading)
        assertEquals("Test Book", state.bookTitle)
        assertEquals("/path/book.epub", state.filePath)
        assertEquals(1, state.bookmarks.size)
        assertEquals(savedBookmark, state.bookmarks[0])
        assertEquals(1, state.annotations.size)
        assertEquals(savedAnnotation, state.annotations[0])
        assertEquals(0.45f, state.progressFraction)
        assertEquals("cfi/3", state.currentCfi)
    }

    @Test
    fun `toggleControls flips visibility state`() = runTest(testDispatcher) {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)
        assertTrue(model.state.value.isControlsVisible)

        model.onEvent(ReaderEvent.ToggleControls)
        advanceUntilIdle()
        assertFalse(model.state.value.isControlsVisible)

        model.onEvent(ReaderEvent.ToggleControls)
        advanceUntilIdle()
        assertTrue(model.state.value.isControlsVisible)
    }

    @Test
    fun `updateProgress clamps progress and persists to storage`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()

        model.onEvent(ReaderEvent.UpdateProgress(0.75f))
        advanceUntilIdle()

        assertEquals(0.75f, model.state.value.progressFraction)
        val persisted = storage.getProgress("book-1")
        assertNotNull(persisted)
        assertEquals(0.75f, persisted.fraction)
    }

    @Test
    fun `progress reaches storage only after the debounce delay`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()

        model.onEvent(ReaderEvent.UpdateProgress(0.10f))
        advanceTimeBy(1_900)

        // The state is current at once, but nothing has reached storage yet.
        assertEquals(0.10f, model.state.value.progressFraction)
        assertNull(storage.getProgress("book-1"))

        advanceTimeBy(200)
        assertEquals(0.10f, storage.getProgress("book-1")?.fraction)
    }

    @Test
    fun `a burst of progress events causes few writes of the last value`() = runTest(testDispatcher) {
        val storage = CountingEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()

        // Scrolled mode reports a new position many times each second. 50 reports at
        // 100 ms cover 5 seconds, which is under the 10 second ceiling.
        repeat(50) { step ->
            model.onEvent(ReaderEvent.UpdateProgress(step / 100f))
            advanceTimeBy(100)
        }
        advanceUntilIdle()

        assertEquals(1, storage.saveProgressCount)
        assertEquals(0.49f, storage.getProgress("book-1")?.fraction)
    }

    @Test
    fun `an unbroken stream of reports still reaches storage at the ceiling`() = runTest(testDispatcher) {
        val storage = CountingEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()

        // A reader who scrolls without a pause never lets the debounce timer finish.
        // The ceiling must write the position anyway.
        repeat(300) { step ->
            model.onEvent(ReaderEvent.UpdateProgress(step / 1000f))
            advanceTimeBy(100)
        }

        // 300 reports at 100 ms cover 30 seconds, so the ceiling fired about 3 times.
        assertTrue(storage.saveProgressCount >= 2, "Expected the ceiling to write, got ${storage.saveProgressCount}")
        assertNotNull(storage.getProgress("book-1"))

        advanceUntilIdle()
        assertEquals(0.299f, storage.getProgress("book-1")?.fraction)
    }

    @Test
    fun `switching immediately saves the old book including a real zero position`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init("A", "a.epub"))
        advanceUntilIdle()
        model.onEvent(ReaderEvent.LocationUpdated("start", 0f, null, 0, 1))
        model.onEvent(ReaderEvent.UpdateProgress(0f))
        model.onEvent(ReaderEvent.Init("B", "b.epub"))
        advanceUntilIdle()
        assertEquals(EpubProgress(0f, "start"), storage.getProgress("A"))
        assertNull(storage.getProgress("B"))
    }

    @Test
    fun `failed loads cannot overwrite unread progress on exit`() = runTest(testDispatcher) {
        val delegate = InMemoryEpubReaderStorage()
        delegate.saveProgress("A", 0.7f, "saved")
        val storage = object : EpubReaderStorage by delegate {
            override suspend fun getProgress(bookId: String): EpubProgress? = error("offline")
        }
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init("A", "a.epub"))
        advanceUntilIdle()
        assertNotNull(model.state.value.errorMessage)
        model.onEvent(ReaderEvent.OnNavigateBack)
        advanceUntilIdle()
        assertEquals("saved", delegate.getProgress("A")?.cfi)
    }

    @Test
    fun `exit waits for an earlier write and saves the newest snapshot last`() = runTest(testDispatcher) {
        val delegate = InMemoryEpubReaderStorage()
        val storage = object : EpubReaderStorage by delegate {
            override suspend fun saveProgress(bookId: String, fraction: Float, cfi: String) {
                if (fraction == 0.1f) kotlinx.coroutines.delay(500)
                delegate.saveProgress(bookId, fraction, cfi)
            }
        }
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init("A", "a.epub"))
        advanceUntilIdle()
        model.onEvent(ReaderEvent.UpdateProgress(0.1f))
        advanceTimeBy(2_050)
        model.onEvent(ReaderEvent.UpdateProgress(0.8f))
        model.onEvent(ReaderEvent.OnNavigateBack)
        advanceUntilIdle()
        assertEquals(0.8f, delegate.getProgress("A")?.fraction)
    }

    @Test
    fun `navigate back writes the progress that still waits`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()

        model.onEvent(ReaderEvent.UpdateProgress(0.66f))
        advanceTimeBy(100)
        assertNull(storage.getProgress("book-1"))

        model.onEvent(ReaderEvent.OnNavigateBack)
        advanceUntilIdle()

        assertEquals(0.66f, storage.getProgress("book-1")?.fraction)
    }

    @Test
    fun `two highlights made in the same millisecond get different ids`() = runTest(testDispatcher) {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()

        model.onEvent(ReaderEvent.TextSelectionChanged(EpubTextSelection(text = "one", cfi = "cfi/1")))
        model.onEvent(ReaderEvent.AddHighlight("#FFEB3B", null))
        advanceUntilIdle()

        model.onEvent(ReaderEvent.TextSelectionChanged(EpubTextSelection(text = "two", cfi = "cfi/2")))
        model.onEvent(ReaderEvent.AddHighlight("#FFEB3B", null))
        advanceUntilIdle()

        val ids = model.state.value.annotations.map { it.id }
        assertEquals(2, ids.size)
        assertEquals(2, ids.toSet().size)
    }

    @Test
    fun `appearance configuration events update readerConfig`() = runTest(testDispatcher) {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)

        model.onEvent(ReaderEvent.ChangeTheme(EpubReaderTheme.DARK))
        model.onEvent(ReaderEvent.SetFontSize(24))
        model.onEvent(ReaderEvent.ChangeFlow(EpubReaderFlow.SCROLLED))
        model.onEvent(ReaderEvent.ChangeLineHeight(1.8f))
        model.onEvent(ReaderEvent.ChangeTextAlign("left"))
        model.onEvent(ReaderEvent.ChangeFontFamily("serif"))
        model.onEvent(ReaderEvent.ChangeMargin(48))
        advanceUntilIdle()

        val config = model.state.value.readerConfig
        assertEquals(EpubReaderTheme.DARK, config.theme)
        assertEquals(24, config.fontSize)
        assertEquals(EpubReaderFlow.SCROLLED, config.flow)
        assertEquals(1.8f, config.lineHeight)
        assertEquals("left", config.textAlign)
        assertEquals("serif", config.fontFamily)
        assertEquals(48, config.margin)
    }

    @Test
    fun `resetAppearance restores default readerConfig`() = runTest(testDispatcher) {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)
        model.onEvent(ReaderEvent.ChangeTheme(EpubReaderTheme.DARK))
        model.onEvent(ReaderEvent.SetFontSize(30))
        model.onEvent(ReaderEvent.ChangeMargin(64))
        advanceUntilIdle()

        assertEquals(EpubReaderTheme.DARK, model.state.value.readerConfig.theme)
        assertEquals(30, model.state.value.readerConfig.fontSize)
        assertEquals(64, model.state.value.readerConfig.margin)

        model.onEvent(ReaderEvent.ResetAppearance)
        advanceUntilIdle()

        val defaultConfig = io.github.asadullah012.foliate.model.EpubReaderConfig()
        assertEquals(defaultConfig, model.state.value.readerConfig)
    }

    @Test
    fun `toggleBookmark adds new bookmark and removes existing bookmark`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        advanceUntilIdle()
        model.onEvent(ReaderEvent.LocationUpdated("cfi/chapter1", 0.1f, "Chapter 1", 0, 5))
        advanceUntilIdle()

        // Add
        model.onEvent(ReaderEvent.ToggleBookmark)
        advanceUntilIdle()

        assertTrue(model.state.value.isBookmarked)
        assertEquals(1, model.state.value.bookmarks.size)
        assertEquals("cfi/chapter1", model.state.value.bookmarks[0].cfi)
        assertEquals(1, storage.getBookmarks("book-1").size)

        // Toggle again -> Remove
        model.onEvent(ReaderEvent.ToggleBookmark)
        advanceUntilIdle()

        assertFalse(model.state.value.isBookmarked)
        assertTrue(model.state.value.bookmarks.isEmpty())
        assertTrue(storage.getBookmarks("book-1").isEmpty())
    }

    @Test
    fun `addHighlight and deleteHighlight update state and storage`() = runTest(testDispatcher) {
        val storage = InMemoryEpubReaderStorage()
        val model = ReaderModel(storage, testClock)
        model.onEvent(ReaderEvent.Init(bookId = "book-1", filePath = "test.epub"))
        model.onEvent(ReaderEvent.TextSelectionChanged(EpubTextSelection("highlighted text", "cfi/sel", 0)))
        advanceUntilIdle()

        model.onEvent(ReaderEvent.AddHighlight("#A5D6A7", "Note on passage"))
        advanceUntilIdle()

        assertEquals(1, model.state.value.annotations.size)
        val annotation = model.state.value.annotations[0]
        assertEquals("cfi/sel", annotation.cfi)
        assertEquals("#A5D6A7", annotation.color)
        assertEquals("Note on passage", annotation.note)
        assertNull(model.state.value.textSelection)
        assertEquals(1, storage.getAnnotations("book-1").size)

        // Delete
        model.onEvent(ReaderEvent.DeleteHighlight("cfi/sel"))
        advanceUntilIdle()

        assertTrue(model.state.value.annotations.isEmpty())
        assertTrue(storage.getAnnotations("book-1").isEmpty())
    }

    @Test
    fun `sheet management opens and closes sheets`() = runTest(testDispatcher) {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)

        model.onEvent(ReaderEvent.OpenSheet(EpubReaderSheet.APPEARANCE))
        advanceUntilIdle()
        assertEquals(EpubReaderSheet.APPEARANCE, model.state.value.activeSheet)

        model.onEvent(ReaderEvent.OpenSheet(EpubReaderSheet.TOC))
        advanceUntilIdle()
        assertEquals(EpubReaderSheet.TOC, model.state.value.activeSheet)

        model.onEvent(ReaderEvent.CloseSheet)
        advanceUntilIdle()
        assertNull(model.state.value.activeSheet)
    }

    @Test
    fun `onNavigateBack sends effect`() = runTest(testDispatcher) {
        val model = ReaderModel(InMemoryEpubReaderStorage(), testClock)
        model.onEvent(ReaderEvent.OnNavigateBack)
        advanceUntilIdle()

        val effect = model.effects.first()
        assertEquals(ReaderEffect.OnNavigateBack, effect)
    }
}

/** An in-memory storage that counts how many times the progress reaches it. */
private class CountingEpubReaderStorage : EpubReaderStorage {
    private val delegate = InMemoryEpubReaderStorage()
    var saveProgressCount: Int = 0
        private set

    override suspend fun saveProgress(bookId: String, progress: EpubProgress) {
        saveProgressCount++
        delegate.saveProgress(bookId, progress)
    }

    override suspend fun getProgress(bookId: String): EpubProgress? = delegate.getProgress(bookId)
    override suspend fun getBookmarks(bookId: String): List<EpubBookmark> = delegate.getBookmarks(bookId)
    override suspend fun saveBookmark(bookId: String, bookmark: EpubBookmark) =
        delegate.saveBookmark(bookId, bookmark)
    override suspend fun deleteBookmark(bookId: String, cfi: String) = delegate.deleteBookmark(bookId, cfi)
    override suspend fun getAnnotations(bookId: String): List<EpubAnnotation> = delegate.getAnnotations(bookId)
    override suspend fun saveAnnotation(bookId: String, annotation: EpubAnnotation) =
        delegate.saveAnnotation(bookId, annotation)
    override suspend fun deleteAnnotation(bookId: String, cfi: String) = delegate.deleteAnnotation(bookId, cfi)
}
