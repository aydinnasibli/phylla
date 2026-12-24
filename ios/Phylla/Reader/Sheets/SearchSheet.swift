import PhyllaCore
import SwiftUI

// Search in the open book: hits stream in as the chunks are searched (off the
// main actor, with a copy of the book of its own).

struct SearchSheet: View {
    let t: ThemeColors
    let book: BookData
    let state: BookState
    let onGo: (Position, (Int, Int)) -> Void
    @State private var query = ""
    @State private var result: SearchProgress?
    @State private var started = false
    @State private var running: Task<Void, Never>?
    @FocusState private var focused: Bool

    private func cancel() {
        running?.cancel()
        running = nil
    }

    private func run() {
        cancel()
        result = nil
        started = false
        let q = query
        if q.trimmed.count < 2 { return }
        started = true
        let id = book.id
        let storage = book.storage
        let source = book.sourceURL
        let state = state
        running = Task {
            let stream = AsyncStream<SearchProgress> { out in
                let job = Task.detached(priority: .userInitiated) {
                    let copy = BookData(id: id, storage: storage, sourceURL: source)
                    if let m = state.manifest { copy.setManifest(m) } else if let l = state.live { copy.setLive(l) }
                    // Chunks are searched several at a time: each is read from its file, not through the book's cache.
                    let starts = (0..<copy.chunkCount).map { copy.chunkStart($0) }
                    let files = (0..<copy.chunkCount).map { storage.chunkFile(id, $0) }
                    copy.close()
                    await searchChunks(
                        count: files.count, chunkStart: { starts[$0] }, load: { try ChunkJSON.decode(Data(contentsOf: files[$0])) }, query: q
                    ) {
                        out.yield($0)
                    }
                    out.finish()
                }
                out.onTermination = { _ in job.cancel() }
            }
            for await p in stream {
                if Task.isCancelled { break }
                result = p
            }
        }
    }

    var body: some View {
        let hits = result?.hits ?? []
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass").font(.system(size: 15)).foregroundStyle(t.muted)
                TextField("", text: $query, prompt: Text("Search in book").foregroundStyle(t.muted))
                    .font(.app(.callout)).foregroundStyle(t.text).tint(t.accent)
                    .focused($focused)
                    .submitLabel(.search)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                    .onSubmit(run)
                if !query.isEmpty {
                    Button {
                        query = ""
                        cancel()
                        result = nil
                        started = false
                    } label: {
                        Image(systemName: "xmark.circle.fill").font(.system(size: 16)).foregroundStyle(t.muted).frame(width: 28, height: 28)
                    }
                    .accessibilityLabel("Clear")
                }
            }
            .padding(.horizontal, 12).frame(height: 44)
            .background(t.bg, in: RoundedRectangle(cornerRadius: 12))
            .padding(.horizontal, 16).padding(.top, 16)
            if started {
                let finished = result?.finished == true
                HStack(spacing: 8) {
                    if !finished { ProgressView().controlSize(.small).tint(t.muted) }
                    let status =
                        !finished
                        ? "\(hits.count) so far · searched \(Int(jsRound((result?.done ?? 0) * 100)))%"
                        : hits.count >= MAX_HITS ? "First \(MAX_HITS) results" : "\(hits.count) result\(hits.count == 1 ? "" : "s")"
                    Text(status).font(.app(.footnote)).foregroundStyle(t.muted)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 20).padding(.vertical, 10)
            }
            List {
                ForEach(Array(hits.enumerated()), id: \.offset) { _, h in
                    Button { onGo(Position(b: h.b, o: h.o), (h.o, h.o + h.len)) } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            (Text(h.before) + Text(AttributedString(h.match, attributes: hitStyle)) + Text(h.after))
                                .font(.app(.subheadline)).lineSpacing(4).foregroundStyle(t.text).lineLimit(3)
                            Text(book.chapterAt(h.b)?.t ?? "").font(.app(.caption)).foregroundStyle(t.muted)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(PressDim())
                    .listRowBackground(Color.clear)
                    .listRowSeparatorTint(t.border)
                    .listRowInsets(EdgeInsets(top: 12, leading: 20, bottom: 12, trailing: 20))
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .scrollDismissesKeyboard(.immediately)
        }
        .frame(maxHeight: .infinity, alignment: .top)
        .onAppear { focused = true }
        .onDisappear(perform: cancel)
    }

    private var hitStyle: AttributeContainer {
        var a = AttributeContainer()
        a.backgroundColor = t.accentHit
        a.font = .subheadline.bold()
        return a
    }
}
