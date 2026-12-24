// The normalized book format every source format is converted into.
//
// A book is a flat sequence of blocks (paragraphs, headings, images...),
// stored on disk in chunks of a few tens of KB. The reader only ever loads the
// chunks around the current position, which is what keeps enormous books fast.
//
// The JSON written here is read by the reader page and by backups made on the
// other platform, so every shape matches the TypeScript original key for key.
package com.aydinnasibli.phylla.core.engine

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** Inline style bits. */
const val BOLD = 1
const val ITALIC = 2
const val MONO = 4
const val SUP = 8
const val SUB = 16
/** Part of an internal link (footnote reference); the target is the run's link. */
const val LINK = 32
/** Small capitals (from the book's own styles). */
const val SMALLCAPS = 64

/**
 * A run of text. On disk: a plain string, [text, style bits], or
 * [text, style bits, link target].
 */
@Serializable(with = RunSerializer::class)
data class Run(val text: String, val style: Int = 0, val link: String? = null)

@Serializable
enum class BlockKind {
    /** paragraph */
    @SerialName("p") P,
    /** heading, level in `l` */
    @SerialName("h") H,
    /** quote / epigraph / cite */
    @SerialName("q") Q,
    /** verse line */
    @SerialName("v") V,
    /** preformatted */
    @SerialName("pre") PRE,
    /** empty line */
    @SerialName("sp") SP,
    /** separator */
    @SerialName("hr") HR,
    /** image, key into Manifest.images in `s` */
    @SerialName("img") IMG;

    /** The kind as the JSON (and the page's CSS classes) name it. */
    val code: String
        get() = when (this) {
            P -> "p"; H -> "h"; Q -> "q"; V -> "v"; PRE -> "pre"; SP -> "sp"; HR -> "hr"; IMG -> "img"
        }
}

@Serializable
data class Block(
    val k: BlockKind,
    val r: List<Run>? = null,
    /** Heading level 1..6. */
    val l: Int? = null,
    /** Continuation of the previous block (a long paragraph split for speed): no indent, no gap. */
    val c: Int? = null,
    /** Image key. */
    val s: String? = null,
    /** Alignment the book's own styles give it: "c" (centred) or "r" (right). */
    val a: String? = null,
)

@Serializable
data class TocEntry(
    /** Title */
    val t: String,
    /** Depth, 0-based */
    val l: Int,
    /** Global block index */
    val b: Int,
)

/** Where an image lives: inside the source zip, inside the Palm database, or already extracted to a file. */
@Serializable(with = ImageRefSerializer::class)
sealed interface ImageRef {
    data class Zip(val offset: Long, val compressedSize: Long, val size: Long, val method: Int, val ext: String) : ImageRef
    data class Pdb(val offset: Long, val length: Long, val ext: String) : ImageRef
    data class File(val file: String) : ImageRef
}

@Serializable
enum class BookFormat {
    @SerialName("epub") EPUB,
    @SerialName("fb2") FB2,
    @SerialName("txt") TXT,
    @SerialName("mobi") MOBI,
    @SerialName("azw3") AZW3;

    val code: String
        get() = when (this) {
            EPUB -> "epub"; FB2 -> "fb2"; TXT -> "txt"; MOBI -> "mobi"; AZW3 -> "azw3"
        }

    companion object {
        fun of(code: String): BookFormat? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Version of the converters' output, saved in each book's manifest. Bump it
 * whenever the same file would come out as different blocks (split, merged,
 * dropped or reordered): highlights, bookmarks and reading positions are
 * block numbers, so a book converted again by a newer version needs its
 * annotations moved along (by their saved text) or they land elsewhere.
 */
const val ENGINE_VERSION = 3

/** Where a chunk starts: [first global block index, chars before the chunk]. */
@Serializable(with = ChunkStartSerializer::class)
data class ChunkStart(val block: Int, val chars: Int)

/** [first block, end block) of a note or section a link points at. */
@Serializable(with = BlockRangeSerializer::class)
data class BlockRange(val first: Int, val end: Int)

@Serializable
data class Manifest(
    /** ENGINE_VERSION of the converter that made it. */
    val v: Int,
    val format: BookFormat,
    val title: String,
    val author: String,
    /** Two-letter language code: from the book's metadata, checked against its text, or guessed. */
    val lang: String? = null,
    val totalBlocks: Int,
    val totalChars: Int,
    /** One entry per chunk. */
    val chunks: List<ChunkStart>,
    /** One per chunk: how much page space it takes, in estimated lines (page numbers use it). */
    val weights: List<Int>? = null,
    /** The chunks that start a chapter (cut where the book starts one, not for size). */
    val opens: List<Int>? = null,
    /** Link targets that aren't notes -> the block they're in. */
    val anchors: Map<String, Int>? = null,
    /** Where in its block an anchor is, when it isn't at the block's start (blockText offset). */
    val anchorOffsets: Map<String, Int>? = null,
    val toc: List<TocEntry>,
    val images: Map<String, ImageRef>,
    val cover: String? = null,
    /** Link target -> the note/section it points at. */
    val notes: Map<String, BlockRange>? = null,
)

@Serializable
data class ChunkFile(val b: List<Block>)

/** A reading position: block index plus character offset (UTF-16 units) within that block. */
@Serializable
data class Position(val b: Int, val o: Int)

/**
 * JSON as the converters write it and the reader reads it: absent optional
 * fields are left out (never written as null), and keys from other versions
 * are ignored.
 */
val EngineJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
}

fun runText(r: Run): String = r.text
fun runStyle(r: Run): Int = r.style
fun runLink(r: Run): String? = r.link

fun makeRun(text: String, style: Int, link: String? = null): Run =
    if (!link.isNullOrEmpty()) Run(text, style or LINK, link) else Run(text, style)

fun blockText(b: Block): String {
    val r = b.r ?: return ""
    if (r.size == 1) return r[0].text
    val sb = StringBuilder()
    for (run in r) sb.append(run.text)
    return sb.toString()
}

/** Length used for progress math; non-text blocks count as one character. */
fun blockLength(b: Block): Int {
    val r = b.r ?: return 1
    var n = 0
    for (run in r) n += run.text.length
    return maxOf(n, 1)
}

/** Cut runs to the [start, end) character range. */
fun sliceRuns(runs: List<Run>, start: Int, end: Int): List<Run> {
    val out = ArrayList<Run>()
    var pos = 0
    for (r in runs) {
        val t = r.text
        val rs = pos
        val re = pos + t.length
        pos = re
        if (re <= start) continue
        if (rs >= end) break
        val piece = t.substring(maxOf(0, start - rs), minOf(t.length, end - rs))
        if (piece.isEmpty()) continue
        out.add(makeRun(piece, r.style and LINK.inv(), r.link))
    }
    return out
}

object RunSerializer : KSerializer<Run> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Run")

    override fun serialize(encoder: Encoder, value: Run) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("Run is JSON only")
        json.encodeJsonElement(toJson(value))
    }

    override fun deserialize(decoder: Decoder): Run {
        val json = decoder as? JsonDecoder ?: throw SerializationException("Run is JSON only")
        return fromJson(json.decodeJsonElement())
    }

    fun toJson(value: Run): JsonElement = when {
        value.link != null -> buildJsonArray {
            add(JsonPrimitive(value.text)); add(JsonPrimitive(value.style)); add(JsonPrimitive(value.link))
        }
        value.style != 0 -> buildJsonArray { add(JsonPrimitive(value.text)); add(JsonPrimitive(value.style)) }
        else -> JsonPrimitive(value.text)
    }

    fun fromJson(e: JsonElement): Run = when (e) {
        is JsonPrimitive -> Run(e.content)
        is JsonArray -> Run(
            e[0].jsonPrimitive.content,
            e.getOrNull(1)?.jsonPrimitive?.intOrNull ?: 0,
            e.getOrNull(2)?.jsonPrimitive?.content,
        )
        else -> throw SerializationException("Not a run: $e")
    }
}

object ImageRefSerializer : KSerializer<ImageRef> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ImageRef")

    override fun serialize(encoder: Encoder, value: ImageRef) {
        val json = encoder as? JsonEncoder ?: throw SerializationException("ImageRef is JSON only")
        json.encodeJsonElement(
            when (value) {
                is ImageRef.Zip -> buildJsonObject {
                    put("zip", buildJsonArray {
                        add(JsonPrimitive(value.offset)); add(JsonPrimitive(value.compressedSize))
                        add(JsonPrimitive(value.size)); add(JsonPrimitive(value.method))
                    })
                    put("ext", JsonPrimitive(value.ext))
                }
                is ImageRef.Pdb -> buildJsonObject {
                    put("pdb", buildJsonArray { add(JsonPrimitive(value.offset)); add(JsonPrimitive(value.length)) })
                    put("ext", JsonPrimitive(value.ext))
                }
                is ImageRef.File -> buildJsonObject { put("file", JsonPrimitive(value.file)) }
            },
        )
    }

    override fun deserialize(decoder: Decoder): ImageRef {
        val json = decoder as? JsonDecoder ?: throw SerializationException("ImageRef is JSON only")
        val o = json.decodeJsonElement() as? JsonObject ?: throw SerializationException("ImageRef must be an object")
        val ext = (o["ext"] as? JsonPrimitive)?.content ?: ""
        o["zip"]?.let {
            val a = it.jsonArray
            return ImageRef.Zip(a[0].jsonPrimitive.long, a[1].jsonPrimitive.long, a[2].jsonPrimitive.long, a[3].jsonPrimitive.int, ext)
        }
        o["pdb"]?.let {
            val a = it.jsonArray
            return ImageRef.Pdb(a[0].jsonPrimitive.long, a[1].jsonPrimitive.long, ext)
        }
        val file = (o["file"] as? JsonPrimitive)?.content ?: throw SerializationException("Unknown image reference")
        return ImageRef.File(file)
    }
}

object ChunkStartSerializer : KSerializer<ChunkStart> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ChunkStart")
    override fun serialize(encoder: Encoder, value: ChunkStart) {
        (encoder as JsonEncoder).encodeJsonElement(buildJsonArray { add(JsonPrimitive(value.block)); add(JsonPrimitive(value.chars)) })
    }
    override fun deserialize(decoder: Decoder): ChunkStart {
        val a = (decoder as JsonDecoder).decodeJsonElement().jsonArray
        return ChunkStart(a[0].jsonPrimitive.int, a[1].jsonPrimitive.int)
    }
}

object BlockRangeSerializer : KSerializer<BlockRange> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("BlockRange")
    override fun serialize(encoder: Encoder, value: BlockRange) {
        (encoder as JsonEncoder).encodeJsonElement(buildJsonArray { add(JsonPrimitive(value.first)); add(JsonPrimitive(value.end)) })
    }
    override fun deserialize(decoder: Decoder): BlockRange {
        val a = (decoder as JsonDecoder).decodeJsonElement().jsonArray
        return BlockRange(a[0].jsonPrimitive.int, a[1].jsonPrimitive.int)
    }
}
