package com.aydinnasibli.phylla.core.reader

import com.aydinnasibli.phylla.core.engine.Block
import com.aydinnasibli.phylla.core.engine.BlockKind
import com.aydinnasibli.phylla.core.engine.Run
import java.io.File

/** The shared assets (hyphenation patterns, fonts), as the build hands them to tests. */
internal fun sharedAssets(): File = File(System.getProperty("phylla.sharedAssets") ?: error("phylla.sharedAssets is not set"))

internal fun useSharedAssets() {
    if (Hyphenation.assets == null) Hyphenation.assets = DirectoryAssets(sharedAssets())
}

internal fun p(vararg runs: Any, c: Int? = null, a: String? = null): Block = Block(BlockKind.P, runs.map(::run), c = c, a = a)

/** A run as the TypeScript tests write them: "text", or listOf(text, style[, link]). */
internal fun run(r: Any): Run = when (r) {
    is String -> Run(r)
    is Run -> r
    is List<*> -> Run(r[0] as String, r[1] as Int, r.getOrNull(2) as String?)
    else -> error("not a run: $r")
}

internal fun block(k: BlockKind, vararg runs: Any, l: Int? = null, c: Int? = null): Block = Block(k, runs.map(::run), l = l, c = c)
