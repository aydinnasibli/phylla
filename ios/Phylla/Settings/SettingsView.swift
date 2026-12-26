import PhyllaCore
import SwiftUI
import UniformTypeIdentifiers

// The account, backups and the app itself: what isn't about reading.

struct SettingsView: View {
    @Environment(\.colorScheme) private var scheme
    @State private var restoring = false
    private let model = AppModel.shared
    private let friends = Friends.shared

    var body: some View {
        let c = AppColors.of(scheme)
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if friends.on {
                    group("Friends", c) {
                        if let home = friends.home, let me = home.me {
                            AccountMenu(home: home, me: me) { RuleRow(icon: "person", label: "Account", value: me.name, more: true, c: c) }
                            Rule(c: c)
                            Toggle(isOn: Binding(get: { me.sharing }, set: { friends.setProfile(me.name, sharing: $0) })) {
                                RuleRow(icon: "person.2", label: "Share my shelf", c: c)
                            }
                            .tint(c.switchOn)
                        } else {
                            Button {
                                Router.shared.path = []
                                Router.shared.tab = .friends
                            } label: {
                                RuleRow(icon: "person", label: "Account", value: "Sign in", more: true, c: c)
                            }
                        }
                    }
                }
                group("Your highlights and notes", c) {
                    Button { Task { await LibraryActions.backUp() } } label: { RuleRow(icon: "folder", label: "Back up", more: true, c: c) }
                    Rule(c: c)
                    Button { restoring = true } label: { RuleRow(icon: "arrow.uturn.backward", label: "Restore a backup", more: true, c: c) }
                }
                group("App", c) {
                    if !model.crashes.isEmpty {
                        Button { CrashDialogs.showLog() } label: { RuleRow(icon: "ladybug", label: "Crash log", value: "\(model.crashes.count)", more: true, c: c) }
                        Rule(c: c)
                    }
                    if Voices.shared.on {
                        Button { Voices.shared.showLicense() } label: { RuleRow(icon: "person.wave.2", label: "Voice license", more: true, c: c) }
                        Rule(c: c)
                    }
                    Button {
                        Alerts.alert(
                            "How reading time is counted",
                            "Time counts while a book is open in front of you: breaks, other apps and flipping quickly through pages don’t count.\n\nYour speed comes from pages read at a normal pace, and makes the “time left” estimates fit you."
                        )
                    } label: {
                        RuleRow(icon: "clock", label: "How reading time is counted", more: true, c: c)
                    }
                }
                Text(Self.version).font(.app(13)).foregroundStyle(c.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading).readableColumn()
                    .padding(.horizontal, WALL).padding(.top, 20)
            }
            .buttonStyle(CardPress())
            .padding(.bottom, 32)
        }
        .background(c.bg)
        .navigationTitle("Settings")
        .navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $restoring, allowedContentTypes: [.json, .item]) { result in
            if case .success(let url) = result { Task { await LibraryActions.restore(from: url) } }
        }
    }

    /// Rows on white from edge to edge, under their name.
    private func group(_ title: String, _ c: AppColors, @ViewBuilder rows: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(title).font(.app(17, .bold)).foregroundStyle(c.text)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading).readableColumn()
                .padding(.horizontal, WALL).padding(.top, 24).padding(.bottom, 8)
            VStack(spacing: 0) { rows() }
                .readableColumn().padding(.horizontal, WALL)
                .background(c.card, ignoresSafeAreaEdges: .horizontal)
        }
    }

    /// With the build's date: iPhone builds are installed from Xcode and all carry the same number.
    private static let version: String = {
        let number = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
        let built = Bundle.main.executableURL.flatMap { try? $0.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate }
        return "Version \(number)" + (built.map { ", \(dateText($0, "dMMMMyyyy"))" } ?? "")
    }()
}
