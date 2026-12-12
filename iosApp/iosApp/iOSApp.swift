import SwiftUI
import shared
import Network
import BackgroundTasks

@main
struct iOSApp: App {
    private static let backgroundSyncTaskIdentifier = "com.rld.justlisten.sync"
    private let networkMonitor = NWPathMonitor()

    init() {
        IOSModuleKt.doInitKoin(apiKey: "")
        Self.registerBackgroundTasks()

        networkMonitor.pathUpdateHandler = { path in
            if path.status == .satisfied {
                DispatchQueue.main.async {
                    IOSModuleKt.retrySessionRestoration()
                }
            }
        }
        networkMonitor.start(queue: DispatchQueue(label: "JustListen.NetworkRecovery"))
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }

    private static func registerBackgroundTasks() {
        BGTaskScheduler.shared.register(
            forTaskWithIdentifier: backgroundSyncTaskIdentifier,
            using: nil
        ) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            handleBackgroundSync(task: refreshTask)
        }
    }

    private static func handleBackgroundSync(task: BGAppRefreshTask) {
        let lock = NSLock()
        var completed = false

        func finishOnce(success: Bool) {
            lock.lock()
            let shouldComplete = !completed
            completed = true
            lock.unlock()
            if shouldComplete {
                task.setTaskCompleted(success: success)
            }
        }

        let cancelSync = IOSModuleKt.iosHandleBackgroundSyncTask { success in
            finishOnce(success: success.boolValue)
        }

        task.expirationHandler = {
            cancelSync()
            finishOnce(success: false)
        }
    }
}
