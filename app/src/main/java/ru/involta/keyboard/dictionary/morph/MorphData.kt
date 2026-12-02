package ru.involta.keyboard.dictionary.morph

/**
 * Download spec for the morphology data used by [MorphLexicon]: the pymorphy3-dicts-ru wheel
 * from PyPI (a zip). The downloader fetches [url], checks [size] and [sha256], extracts each
 * of [entries] byte-for-byte to `<dir>/<name>`, checks the entry's sha256 and then writes the
 * `.verified` marker. The files must not be modified (CC BY-SA: we ship them unchanged).
 */
object MorphData {
    data class Entry(val path: String, val name: String, val size: Long, val sha256: String)

    const val version = "2.4.417150.4580142"

    const val url = "https://files.pythonhosted.org/packages/b0/67/" +
        "469e9e52d046863f5959928794d3067d455a77f580bf4a662630a43eb426/" +
        "pymorphy3_dicts_ru-2.4.417150.4580142-py2.py3-none-any.whl"

    const val sha256 = "718bac64c73c10c16073a199402657283d9b64c04188b694f6d3e9b0d85440f4"

    const val size = 8_442_043L

    val entries: List<Entry> = listOf(
        Entry(
            "pymorphy3_dicts_ru/data/meta.json", "meta.json", 1_268L,
            "0c16fa06946dbda7db6df209128004f5edb36f9d8bdf48e5efff6045ec21a2fd",
        ),
        Entry(
            "pymorphy3_dicts_ru/data/paradigms.array", "paradigms.array", 856_862L,
            "dfc465558f1a2760bbde6fa89f0447a5c93896da429efe658fe2f0638954758b",
        ),
        Entry(
            "pymorphy3_dicts_ru/data/suffixes.json", "suffixes.json", 322_769L,
            "c827ccc32b85e42c3edab8ac235bf91fdbc392e94455ad139da06fb1babcdb74",
        ),
        Entry(
            "pymorphy3_dicts_ru/data/words.dawg", "words.dawg", 7_360_520L,
            "ae4381a9d6e4e636309ac1a242e480a9470a05723f6673d5fcc3fcf293aa8a9e",
        ),
    )

    const val license = "CC BY-SA 3.0"

    const val licenseUrl = "https://creativecommons.org/licenses/by-sa/3.0/"

    const val attribution = "Russian morphology: OpenCorpora dictionary (opencorpora.org), " +
        "revision 417150, licensed under CC BY-SA 3.0 " +
        "(https://creativecommons.org/licenses/by-sa/3.0/), in the binary form compiled by " +
        "pymorphy3-dicts-ru 2.4.417150.4580142 (https://pypi.org/project/pymorphy3-dicts-ru/). " +
        "The files are downloaded at your request and used unmodified."
}
