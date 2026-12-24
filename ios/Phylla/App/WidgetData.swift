import PhyllaCore
import UIKit
import WidgetKit

// Keeps the home screen widget up to date with the book being read.

enum WidgetData {
    /// Written when the app leaves the front, and only when something changed.
    static func update() {
        guard let folder = WidgetSnapshot.folder else { return }
        let model = AppModel.shared
        let before = WidgetSnapshot.read(folder)
        var now: WidgetSnapshot?
        if let b = currentBook(model.books) {
            now = WidgetSnapshot(id: b.id, title: b.title, author: b.author, percent: ((b.percent ?? 0) * 100).rounded() / 100, color: coverColor(b.id))
            if let url = model.library.store.coverURL(b) {
                let name = "cover-\(b.id)-\(url.lastPathComponent).jpg"
                if before?.cover == name || saveCover(url, folder.appendingPathComponent(name)) { now?.cover = name }
            }
        }
        guard now != before else { return }
        do {
            try WidgetSnapshot.write(now, folder)
            if let old = before?.cover, old != now?.cover { try? FileManager.default.removeItem(at: folder.appendingPathComponent(old)) }
            WidgetCenter.shared.reloadAllTimelines()
        } catch {
            // The device is full: the widget keeps what it shows.
        }
    }

    /// Small: a widget gets little memory.
    private static func saveCover(_ from: URL, _ to: URL) -> Bool {
        guard let img = UIImage(contentsOfFile: from.path)?.preparingThumbnail(of: CGSize(width: 300, height: 450)), let data = img.jpegData(compressionQuality: 0.85) else {
            return false
        }
        return (try? data.write(to: to, options: .atomic)) != nil
    }
}
