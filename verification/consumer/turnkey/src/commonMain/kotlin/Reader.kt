package consumer

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import io.github.asadullah012.foliate.compose.ui.ReaderScreen
import io.github.asadullah012.foliate.compose.ui.components.ReaderTopBar
import io.github.asadullah012.foliate.model.EpubReaderConfig

@Composable
internal fun Reader(path: String, onClose: () -> Unit) {
    MaterialTheme {
        ReaderScreen(filePath = path, bookTitle = "Alice in Wonderland", onNavigateBack = onClose)
    }
}

// Keep this source compatible with beta01, including its default modifier.
@Composable
internal fun LegacyToolbar() {
    ReaderTopBar("Alice", null, false, {}, {}, {}, {}, {})
    EpubReaderConfig()
}
