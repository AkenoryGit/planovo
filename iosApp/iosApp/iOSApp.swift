import SwiftUI
import UIKit
import WidgetKit
import PlanovoUI

/// Planovo на iPhone (этап 12): всё приложение — общие экраны Kotlin (модуль ui, фреймворк PlanovoUI).
@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var appDelegate

    init() {
        // Уведомления — до первого экрана: касание уведомления, которым открыли Planovo, ведёт на нужный экран.
        MainViewControllerKt.startPlanovo()
        // Виджеты (шаг 12.6): после правки приложение кладёт снимок и просит перерисовать их — это умеет только Swift.
        MainViewControllerKt.setWidgetReloader { WidgetCenter.shared.reloadAllTimelines() }
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

/// Тихие пуши семьи (шаг 12.4): токен APNs и пуш «в семье есть новое» — в Kotlin (обмен с сервером).
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
        MainViewControllerKt.onPushToken(token: deviceToken)
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        MainViewControllerKt.onPushToken(token: nil)
    }

    func application(
        _ application: UIApplication,
        didReceiveRemoteNotification userInfo: [AnyHashable: Any],
        fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void
    ) {
        MainViewControllerKt.onRemotePush(userInfo: userInfo) { ok in
            completionHandler(ok.boolValue ? .newData : .failed)
        }
    }
}
