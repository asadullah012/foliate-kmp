package consumer

import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSBundle
import platform.UIKit.UIViewController

fun readerController(onClose: () -> Unit): UIViewController {
    val path = requireNotNull(NSBundle.mainBundle.pathForResource("alice", "epub"))
    return ComposeUIViewController { Reader(path, onClose) }
}
