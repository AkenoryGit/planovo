import SwiftUI
import UIKit
import PlanovoUI

/// Окно UIKit с экранами Compose Multiplatform на весь экран (под вырезом и полосой «Домой» — тоже лист тетради).
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView()
            .ignoresSafeArea(.all)
            // Касание виджета: planovo://open?to=… — нужный экран (лента на дату, «+», главная).
            .onOpenURL { url in MainViewControllerKt.openUrl(url: url.absoluteString) }
    }
}
