import ReaderConsumer
import SwiftUI

private struct Reader: UIViewControllerRepresentable {
    let close: () -> Void

    func makeUIViewController(context: Context) -> UIViewController {
        ReaderHostKt.readerController(onClose: close)
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}

@main
struct ConsumerApp: App {
    @State private var reading = true

    var body: some Scene {
        WindowGroup {
            if reading {
                Reader { reading = false }
            } else {
                Button("Read Alice") { reading = true }
            }
        }
    }
}
