package consumer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var book by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                book = withContext(Dispatchers.IO) {
                    val file = cacheDir.resolve("alice.epub")
                    assets.open(file.name).use { input ->
                        file.outputStream().use { input.copyTo(it) }
                    }
                    file.absolutePath
                }
            }
            book?.let { Reader(it, ::finish) }
        }
    }
}
