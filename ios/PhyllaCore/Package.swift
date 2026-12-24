// swift-tools-version: 6.0
// Phylla's platform-neutral core: the book converters (EPUB, FB2, MOBI/AZW3,
// TXT) and the reader's pure logic. No UIKit/SwiftUI, so `swift test` runs it
// on the Mac.

import PackageDescription

let package = Package(
    name: "PhyllaCore",
    platforms: [.iOS(.v18), .macOS(.v15)],
    products: [
        .library(name: "PhyllaCore", targets: ["PhyllaCore"]),
    ],
    targets: [
        .target(name: "PhyllaCore"),
        .testTarget(name: "PhyllaCoreTests", dependencies: ["PhyllaCore"]),
    ]
)
