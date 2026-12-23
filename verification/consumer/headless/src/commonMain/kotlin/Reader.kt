package consumer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.asadullah012.foliate.EpubReaderController
import io.github.asadullah012.foliate.ui.FoliateReaderView

@Composable
internal fun Reader(path: String, onClose: () -> Unit) {
    val controller = remember(path) { EpubReaderController() }
    val location by controller.location.collectAsState()
    val error by controller.errorMessage.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Row {
            BasicText("Close", Modifier.clickable(onClick = onClose).padding(16.dp))
            BasicText("Previous", Modifier.clickable(onClick = controller::prevPage).padding(16.dp))
            BasicText("Next", Modifier.clickable(onClick = controller::nextPage).padding(16.dp))
        }
        BasicText(error ?: location.chapterTitle.orEmpty())
        FoliateReaderView(bookPath = path, controller = controller, modifier = Modifier.weight(1f))
    }
}
