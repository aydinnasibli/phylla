#!/usr/bin/env python3
"""Builds shared/assets/catalog/gutenberg.bin, the free books both apps list.

Project Gutenberg publishes its whole catalog as one file and asks programs to
use that rather than its search pages, so the apps carry a compact copy and
search it on the phone; only a book someone picks is downloaded.

    curl -LO https://www.gutenberg.org/cache/epub/feeds/pg_catalog.csv.gz
    python3 build_catalog.py pg_catalog.csv.gz

The file is raw deflate over UTF-8 lines:
    #<shelf name>\t<id>,<id>,...
    <id>\t<title>\t<author>\t<language>       (best known first)
"""
import csv
import gzip
import io
import re
import sys
import unicodedata
import zlib
from pathlib import Path

OUT = Path(__file__).resolve().parent.parent / "assets/catalog/gutenberg.bin"
LANGUAGES = {"en", "fr", "de", "es", "it", "pt"}

SHELVES = {
    "Start here": [1342, 84, 1661, 11, 64317, 345, 174, 2701, 43, 120],
    "Love stories": [1342, 1260, 768, 158, 105, 161, 2641, 4276, 541, 16389, 1399, 969],
    "Mystery": [1661, 2852, 244, 2097, 155, 583, 863, 175],
    "Horror and the uncanny": [345, 84, 43, 10007, 209, 1952, 2147, 174],
    "Adventure": [120, 1184, 1257, 103, 215, 2701, 60, 2166, 74, 76],
    "Science fiction": [35, 36, 5230, 159, 164, 18857, 62, 139],
    "Big novels": [2600, 1399, 2554, 28054, 135, 145, 1400, 98, 996],
    "Short reads": [5200, 1952, 43, 35, 219, 2814, 844, 2500],
    "For all ages": [11, 16, 55, 113, 45, 514, 289, 236, 67098, 2591, 1597],
    "Ideas": [2680, 1497, 205, 1232, 132, 4363, 1998, 1727],
}


# Names the catalog writes in a way that doesn't turn around well.
NAMES = {
    "Marcus Aurelius, Emperor of Rome": "Marcus Aurelius",
    "Orczy, Emmuska Orczy, Baroness": "Baroness Orczy",
    "Sunzi, active 6th century B.C.": "Sun Tzu",
}


def clean(s: str) -> str:
    return re.sub(r"\s+", " ", s).strip()


def author(raw: str) -> str:
    """'Austen, Jane, 1775-1817; Someone [Editor]' -> 'Jane Austen'."""
    names = []
    for part in raw.split(";"):
        part = clean(part)
        if not part or part.endswith("]"):
            continue
        known = next((v for k, v in NAMES.items() if part.startswith(k)), None)
        if known:
            names.append(known)
            continue
        part = re.sub(r"\([^)]*\)", "", part)
        bits = [clean(b) for b in part.split(",")]
        bits = [b for b in bits if b and not re.search(r"\d", b)]
        if not bits:
            continue
        # "Tolstoy, Leo, graf": titles after the first name are left out.
        names.append(f"{bits[1]} {bits[0]}" if len(bits) > 1 else bits[0])
    return ", ".join(names[:2])


def rank(r: dict, picked: dict) -> tuple:
    i = int(r["Text#"])
    s = r["Bookshelves"]
    return (picked.get(i, 10**6), "Best Books" not in s, "Classics of Literature" not in s, r["Language"] != "en", i)


def main() -> None:
    csv.field_size_limit(10**9)
    with gzip.open(sys.argv[1]) as f:
        rows = list(csv.DictReader(io.TextIOWrapper(f, "utf-8")))
    keep = [
        r
        for r in rows
        if r["Type"] == "Text"
        and r["Language"] in LANGUAGES
        and r["Authors"].strip()
        and "Journals" not in r["Bookshelves"]
        and "Periodical" not in r["Bookshelves"]
        and not re.search(r"\b(?:Vol\.|No\.) ?\d+.*\b1[789]\d\d\b", r["Title"])
    ]
    order = {i: n for n, i in reversed(list(enumerate(i for ids in SHELVES.values() for i in ids)))}
    keep.sort(key=lambda r: rank(r, order))
    byid = {int(r["Text#"]): r for r in keep}
    missing = {i for ids in SHELVES.values() for i in ids} - byid.keys()
    if missing:
        sys.exit(f"picked books not in the catalog: {sorted(missing)}")

    lines = [f"#{name}\t{','.join(map(str, ids))}" for name, ids in SHELVES.items()]
    for r in keep:
        # Later lines of a title are its subtitle.
        title = clean(re.split(r"[\r\n]", r["Title"].strip())[0])
        lines.append("\t".join((r["Text#"], title, author(r["Authors"]), r["Language"])))
    # Composed (NFC), as the apps fold text for searching.
    data = unicodedata.normalize("NFC", "\n".join(lines)).encode()
    z = zlib.compressobj(9, zlib.DEFLATED, -15)
    packed = z.compress(data) + z.flush()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_bytes(packed)
    print(f"{len(keep)} books, {len(data)} bytes, {len(packed)} packed")
    if "-v" in sys.argv:
        for name, ids in SHELVES.items():
            print(name, "|", "; ".join(f"{i} {clean(byid[i]['Title'])[:42]} ({author(byid[i]['Authors'])})" for i in ids))


main()
