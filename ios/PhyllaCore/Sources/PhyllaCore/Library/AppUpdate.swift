import Foundation

// The pure parts of the self-update check: CI publishes each build as a
// GitHub release tagged build-<n>, and an app compares <n> with its own build
// number. (Installing an update is Android's; an iPhone app only learns that
// one exists.)

public struct AvailableUpdate: Sendable, Equatable {
    public var build: Int
    public var url: String
    public var size: Int
    public var notes: String
    /// SHA-256 of the APK as GitHub reports it (hex), to check the download against.
    public var sha256: String?
}

/// The release GitHub reports as latest, read; nil when it isn't a build with an APK.
public func parseRelease(_ data: Data) -> AvailableUpdate? {
    guard let rel = JSONValue.parse(data)?.objectValue else { return nil }
    let tag = rel["tag_name"]?.stringValue ?? ""
    // /^build-(\d+)$/
    guard tag.hasPrefix("build-") else { return nil }
    let digits = tag.dropFirst(6)
    guard !digits.isEmpty, digits.utf8.allSatisfy({ $0 >= 0x30 && $0 <= 0x39 }), let build = Int(digits), build > 0 else { return nil }
    guard
        let apk = rel["assets"]?.arrayValue?.lazy.compactMap({ $0.objectValue }).first(where: { $0["name"]?.stringValue?.hasSuffix(".apk") == true }),
        let url = apk["browser_download_url"]?.stringValue
    else { return nil }
    var sha: String?
    if let d = apk["digest"]?.stringValue, d.utf8.count == 71, d.lowercased().hasPrefix("sha256:") {
        let hex = d.dropFirst(7)
        if hex.utf8.allSatisfy({ ($0 >= 0x30 && $0 <= 0x39) || ($0 >= 0x61 && $0 <= 0x66) || ($0 >= 0x41 && $0 <= 0x46) }) { sha = hex.lowercased() }
    }
    return AvailableUpdate(build: build, url: url, size: Int(apk["size"]?.numberValue ?? 0), notes: rel["body"]?.stringValue ?? "", sha256: sha)
}

/// A release newer than this build, if the answer is one.
public func newerRelease(_ data: Data, than current: Int) -> AvailableUpdate? {
    guard let r = parseRelease(data), r.build > current else { return nil }
    return r
}

public enum UpdateProblem: String, Sendable { case offline, busy, server, incomplete, installer, space, damaged }

public let UPDATE_MESSAGES: [UpdateProblem: String] = [
    .offline: "Couldn’t connect. Check the internet connection and try again.",
    .busy: "The update server is busy right now. Try again in a while.",
    .server: "Couldn’t check for updates right now. Try again later.",
    .incomplete: "The download didn’t finish. Please try again.",
    .installer: "Couldn’t open Android’s installer. Please try again.",
    .space: "There isn’t enough free space on the phone for the update. Free some up and try again.",
    .damaged: "The download came out damaged. Please try again.",
]

/// What a failed answer from GitHub's releases API means.
public func updateProblem(status: Int) -> UpdateProblem {
    status == 403 || status == 429 ? .busy : .server
}

/// The releases address for a repository ("owner/name").
public func latestReleaseURL(_ repo: String) -> URL? {
    URL(string: "https://api.github.com/repos/\(repo)/releases/latest")
}
