// Shared helpers for the engine tests (the port of test/helpers.ts).
package com.aydinnasibli.phylla.core.engine

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.Deflater

class MemorySink(private val keep: Boolean = true) : BookSink {
    val chunks = ArrayList<String?>()

    /** What each chunk was reported as while converting. */
    val infos = ArrayList<ChunkInfo?>()
    val images = LinkedHashMap<String, Any>()
    var bytesWritten = 0L

    override fun writeChunk(index: Int, json: String, info: ChunkInfo) {
        bytesWritten += json.length
        while (infos.size <= index) infos.add(null)
        infos[index] = info
        if (keep) {
            while (chunks.size <= index) chunks.add(null)
            chunks[index] = json
        }
    }

    override fun writeImage(name: String, data: ByteArray) {
        images[name] = data
    }

    override fun writeImageBase64(name: String, base64: String) {
        images[name] = base64
    }

    fun blocks(): List<Block> = chunks.filterNotNull().flatMap { EngineJson.decodeFromString(ChunkFile.serializer(), it).b }
}

class Ingested(val manifest: Manifest, val sink: MemorySink, val blocks: List<Block>)

fun ingestBytes(bytes: ByteArray, name: String): Ingested {
    val sink = MemorySink()
    val manifest = ingestBook(IngestContext(BytesSource(bytes), sink, name), name)
    return Ingested(manifest, sink, sink.blocks())
}

fun enc(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

/** `s` in a one-byte encoding the JDK knows ("windows-1254", "ISO-8859-9"...). */
fun legacy(s: String, label: String): ByteArray {
    val cs = Charset.forName(label)
    val encoder = cs.newEncoder()
    for (ch in s) require(encoder.canEncode(ch)) { "no $label byte for $ch" }
    return s.toByteArray(cs)
}

fun bytesOf(vararg b: Int): ByteArray = ByteArray(b.size) { b[it].toByte() }

/**
 * A ZIP of these files, in this order. Sizes and CRCs are in the local
 * headers too (no data descriptors), as fflate's zipSync writes them.
 * `stored`: names kept uncompressed (all others are deflated).
 */
fun zipOf(files: Map<String, ByteArray>, stored: Set<String> = emptySet()): ByteArray {
    val out = ByteArrayOutputStream()
    val central = ByteArrayOutputStream()
    fun u16(o: ByteArrayOutputStream, v: Int) {
        o.write(v and 0xff)
        o.write((v shr 8) and 0xff)
    }
    fun u32(o: ByteArrayOutputStream, v: Long) {
        for (i in 0 until 4) o.write(((v shr (8 * i)) and 0xff).toInt())
    }
    for ((name, data) in files) {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val method = if (name in stored) 0 else 8
        val body = if (method == 0) {
            data
        } else {
            val d = Deflater(6, true)
            d.setInput(data)
            d.finish()
            val buf = ByteArrayOutputStream()
            val tmp = ByteArray(8192)
            while (!d.finished()) buf.write(tmp, 0, d.deflate(tmp))
            d.end()
            buf.toByteArray()
        }
        val crc = CRC32().also { it.update(data) }.value
        val offset = out.size().toLong()
        u32(out, 0x04034b50)
        u16(out, 20)
        u16(out, 0x800)
        u16(out, method)
        u16(out, 0)
        u16(out, 0x21)
        u32(out, crc)
        u32(out, body.size.toLong())
        u32(out, data.size.toLong())
        u16(out, nameBytes.size)
        u16(out, 0)
        out.write(nameBytes)
        out.write(body)

        u32(central, 0x02014b50)
        u16(central, 20)
        u16(central, 20)
        u16(central, 0x800)
        u16(central, method)
        u16(central, 0)
        u16(central, 0x21)
        u32(central, crc)
        u32(central, body.size.toLong())
        u32(central, data.size.toLong())
        u16(central, nameBytes.size)
        u16(central, 0)
        u16(central, 0)
        u16(central, 0)
        u16(central, 0)
        u32(central, 0)
        u32(central, offset)
        central.write(nameBytes)
    }
    val cdOffset = out.size().toLong()
    val cd = central.toByteArray()
    out.write(cd)
    u32(out, 0x06054b50)
    u16(out, 0)
    u16(out, 0)
    u16(out, files.size)
    u16(out, files.size)
    u32(out, cd.size.toLong())
    u32(out, cdOffset)
    u16(out, 0)
    return out.toByteArray()
}

class EpubParts(
    /** Chapter path under OEBPS/ -> its XHTML (String) or bytes. In the spine in this order unless `spine` says otherwise. */
    val chapters: Map<String, Any>,
    /** OPF <metadata> content. */
    val metadata: String? = null,
    /** More <item>s for the OPF manifest. */
    val items: String? = null,
    /** Spine item ids (chapters are c0, c1...). */
    val spine: List<String>? = null,
    /** The nav document's body; none if left out. */
    val nav: String? = null,
    /** More files, by full path (String or ByteArray). */
    val files: Map<String, Any> = emptyMap(),
    /** OPF <guide> content. */
    val guide: String? = null,
)

private fun bytesOfPart(d: Any): ByteArray = when (d) {
    is String -> enc(d)
    is ByteArray -> d
    else -> error("a part is a String or a ByteArray")
}

/** A small EPUB 3 from its parts. */
fun makeEpub(o: EpubParts): ByteArray {
    val names = o.chapters.keys.toList()
    val items = StringBuilder()
    names.forEachIndexed { i, n -> items.append("<item id=\"c$i\" href=\"$n\" media-type=\"application/xhtml+xml\"/>") }
    if (o.nav != null) items.append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>")
    items.append(o.items ?: "")
    val spine = (o.spine ?: names.indices.map { "c$it" }).joinToString("") { "<itemref idref=\"$it\"/>" }
    val f = LinkedHashMap<String, ByteArray>()
    f["mimetype"] = enc("application/epub+zip")
    f["META-INF/container.xml"] = enc("<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>")
    f["OEBPS/content.opf"] = enc(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\"><metadata>${o.metadata ?: "<dc:title>T</dc:title>"}</metadata>" +
            "<manifest>$items</manifest><spine>$spine</spine>${if (o.guide != null) "<guide>${o.guide}</guide>" else ""}</package>",
    )
    if (o.nav != null) f["OEBPS/nav.xhtml"] = enc("<html xmlns:epub=\"http://www.idpf.org/2007/ops\"><body>${o.nav}</body></html>")
    for ((n, d) in o.chapters) f["OEBPS/${decodeUriComponent(n)}"] = bytesOfPart(d)
    for ((n, d) in o.files) f[n] = bytesOfPart(d)
    return zipOf(f)
}

/** An XHTML page with this body (and head). */
fun xhtml(body: String, head: String = "<title>x</title>"): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head>$head</head><body>$body</body></html>"
