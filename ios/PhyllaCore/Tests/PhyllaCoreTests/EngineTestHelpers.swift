import Foundation
import Testing

@testable import PhyllaCore

// Helpers for the engine suites ported from test/*.test.ts.

/// The message an error carries, as `error.message` reads in the TypeScript.
func errorText(_ e: Error) -> String {
    if let b = e as? BookError { return b.message }
    if let f = e as? EngineFailure { return f.message }
    return String(describing: e)
}

/// The error converting these bytes fails with; nil if it doesn't fail.
func ingestFailure(_ bytes: [UInt8], _ name: String) -> Error? {
    do {
        _ = try ingestBytes(bytes, name)
        return nil
    } catch {
        return error
    }
}

/// The message converting these bytes fails with ("" if it doesn't fail).
func ingestFailureText(_ bytes: [UInt8], _ name: String) -> String {
    ingestFailure(bytes, name).map(errorText) ?? ""
}

func sniff(_ bytes: [UInt8]) -> SniffedFormat? { sniffFormat(MemoryByteSource(bytes)) }

/// A deflated ZIP of these files, as fflate's zipSync writes one.
func zipSync(_ files: [(String, [UInt8])]) -> [UInt8] { zip(files.map { ZipFile($0.0, $0.1) }) }

func zipSync(texts files: [(String, String)]) -> [UInt8] { zipTexts(files) }

/// Bytes from a JS-style generator, `count` of them.
func bytes(_ count: Int, _ f: (Int) -> UInt8) -> [UInt8] { (0..<count).map(f) }

/// The deterministic noise the TypeScript tests make with a linear congruential generator.
func lcgNoise(_ n: Int, seed: UInt32 = 9) -> [UInt8] {
    var x = seed
    return (0..<n).map { _ in
        x = x &* 1_103_515_245 &+ 12345
        return UInt8(x >> 24)
    }
}
