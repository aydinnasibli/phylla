import PhyllaCore
import SwiftUI

// A definition or translation of selected text, in a sheet over the page.

enum LookupKind { case define, translate }

struct LookupRequest: Equatable, Identifiable {
    var kind: LookupKind
    var text: String
    var id: String { text }
}

private enum LookupState {
    case loading
    case defined(Definition?)
    case translated(Translation)
    case failed(offline: Bool)
}

/// Who a definition is from, as credited under it.
private func sourceName(_ s: DefinitionSource) -> String {
    switch s {
    case .tdk: "TDK Güncel Türkçe Sözlük"
    case .wiktionary: "Wiktionary"
    case .google: "Google Translate"
    }
}

struct LookupSheet: View {
    let request: LookupRequest
    let lang: String?
    let t: ThemeColors
    let onClose: () -> Void
    let onSwitch: (LookupKind) -> Void
    @State private var attempt = 0
    @State private var state = LookupState.loading
    private let model = AppModel.shared

    private var to: String {
        let s = model.settings
        // Remembered per book language: English books into Turkish, Turkish books into English.
        return translateTarget(lang, s.translateTargets, s.translateTo, Locale.current.language.languageCode?.identifier ?? "en")
    }

    var body: some View {
        let define = request.kind == .define
        let to = to
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 8) {
                Text(define ? "Dictionary" : "Translation").font(.app(.headline)).foregroundStyle(t.text).frame(maxWidth: .infinity, alignment: .leading)
                Button { onSwitch(define ? .translate : .define) } label: {
                    Label(define ? "Translate" : "Define", systemImage: define ? "globe" : "book").font(.app(.subheadline, .semibold))
                        .foregroundStyle(t.accent).frame(minHeight: TARGET)
                }
                .accessibilityLabel(define ? "Show translation" : "Show definition")
                SheetCloseButton(t: t, label: define ? "Close dictionary" : "Close translation", action: onClose)
            }
            .padding(.leading, 20).padding(.trailing, 8).padding(.top, 8).padding(.bottom, 4)
            if !define {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(LANGUAGES, id: \.code) { l in
                            let on = l.code == to
                            Button {
                                Haptics.select()
                                let from = normaliseLanguage(lang) ?? ""
                                model.setSettings { $0.translateTargets[from] = l.code }
                            } label: {
                                Text(l.name).font(.app(.footnote)).foregroundStyle(on ? t.accent : t.text)
                                    .padding(.horizontal, 12).padding(.vertical, 5)
                                    .background(on ? t.accentTint : .clear, in: RoundedRectangle(cornerRadius: 14))
                                    .overlay(RoundedRectangle(cornerRadius: 14).stroke(on ? t.accent : t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Translate into \(l.name)")
                            .accessibilityAddTraits(on ? .isSelected : [])
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .padding(.bottom, 10)
                Text(request.text).font(.quote(15)).foregroundStyle(t.muted).lineLimit(2)
                    .padding(.horizontal, 20).padding(.bottom, 6)
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 0) { content(define) }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 20).padding(.bottom, 12)
            }
        }
        .frame(maxHeight: .infinity, alignment: .top)
        .task(id: "\(request.kind)|\(request.text)|\(lang ?? "")|\(to)|\(attempt)") { await load(to) }
    }

    private func load(_ to: String) async {
        state = .loading
        let lookup = model.lookup
        let text = request.text
        let lang = lang
        let define = request.kind == .define
        let next: LookupState
        do {
            next = define ? .defined(try await lookup.defineWord(text, lang: lang)) : .translated(try await lookup.translateText(text, to: to))
        } catch let e as LookupError {
            next = .failed(offline: e.offline)
        } catch {
            next = .failed(offline: true)
        }
        if !Task.isCancelled { state = next }
    }

    @ViewBuilder private func content(_ define: Bool) -> some View {
        switch state {
        case .loading:
            ProgressView().tint(t.muted).frame(maxWidth: .infinity).padding(.vertical, 24)
        case .failed(let offline):
            message(
                (define ? "Couldn’t reach the dictionary." : "Couldn’t translate right now.") + " "
                    + (offline ? "Check the internet connection." : "The service didn’t answer; try again in a moment."), "Try again"
            ) { attempt += 1 }
        case .defined(let def):
            if let def {
                (Text(def.word) + Text(def.language.map { "  \($0)" } ?? "").font(.app(.subheadline)).fontWeight(.regular).foregroundStyle(t.muted))
                    .font(.app(.title2, .bold)).foregroundStyle(t.text)
                    .padding(.bottom, 4)
                // An inflected word looked up as its base word: what the form itself means.
                if let gloss = def.gloss {
                    Text("“\(cleanWord(request.text))”: \(gloss)").font(.quote(15)).foregroundStyle(t.muted).padding(.bottom, 2)
                }
                senses(def.senses)
                source("From \(sourceName(def.source))")
                if let en = def.english {
                    (Text("In English") + Text(en.word != def.word ? "  \(en.word)" : "").font(.app(.subheadline)).fontWeight(.regular).foregroundStyle(t.muted))
                        .font(.app(.headline)).foregroundStyle(t.text)
                        .padding(.top, 18)
                    senses(en.senses)
                    source("From \(sourceName(en.source))")
                }
            } else {
                message("No dictionary entry for “\(request.text)”.", "Translate instead") { onSwitch(.translate) }
            }
        case .translated(let tr):
            Text(tr.text).font(.app(.title3)).lineSpacing(9).foregroundStyle(t.text).textSelection(.enabled).padding(.top, 4)
            if tr.partial == true { source("Only the beginning was translated. Select less text to translate the rest.") }
            HStack {
                let from = languageName(tr.from)
                Text(from.map { "From \($0) · \(tr.source.rawValue)" } ?? tr.source.rawValue).font(.app(.caption)).foregroundStyle(t.muted)
                Spacer()
                Button {
                    Clipboard.copy(tr.text)
                    Haptics.light()
                } label: {
                    Image(systemName: "doc.on.doc").font(.system(size: 17)).foregroundStyle(t.muted).frame(width: 32, height: 32)
                }
                .accessibilityLabel("Copy translation")
            }
            .padding(.top, 12)
        }
    }

    private func message(_ text: String, _ button: String, _ action: @escaping () -> Void) -> some View {
        VStack(spacing: 14) {
            Text(text).font(.app(.subheadline)).foregroundStyle(t.muted).multilineTextAlignment(.center)
            Button(action: action) {
                Text(button).font(.app(.subheadline, .semibold)).foregroundStyle(t.accent)
                    .padding(.horizontal, 16).padding(.vertical, 8)
                    .frame(minHeight: 36)
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(t.border, lineWidth: hairline))
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 24)
    }

    private func source(_ text: String) -> some View {
        Text(text).font(.app(.caption)).foregroundStyle(t.muted).padding(.top, 12)
    }

    /// Numbered meanings, grouped by part of speech.
    private func senses(_ senses: [Sense]) -> some View {
        ForEach(Array(senses.enumerated()), id: \.offset) { _, s in
            VStack(alignment: .leading, spacing: 0) {
                if !s.pos.isEmpty { Text(s.pos.lowercased()).font(.app(.footnote)).foregroundStyle(t.muted).padding(.bottom, 4) }
                ForEach(Array(s.defs.enumerated()), id: \.offset) { j, d in
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text("\(j + 1).").font(.app(.subheadline)).foregroundStyle(t.muted).frame(minWidth: 18, alignment: .leading)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(d.text).font(.app(.callout)).lineSpacing(6).foregroundStyle(t.text)
                            if let ex = d.example { Text(ex).font(.quote(15)).foregroundStyle(t.muted) }
                        }
                    }
                    .padding(.bottom, 6)
                }
            }
            .padding(.top, 10)
        }
    }
}
