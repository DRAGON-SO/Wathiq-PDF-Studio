package com.wathiq.pdfstudio.feature.settings

/**
 * Pure logic behind the third-party notices screen.
 *
 * Every module that bundles third-party material ships its licence texts
 * under the shared `assets/licenses/` directory (subdirectories allowed,
 * e.g. `assets/licenses/pdfium/…`). The screen discovers them at runtime
 * from the merged assets, so a new bundled component only has to add its
 * licence file there — no list in code can drift out of date.
 */

/** Root asset directory every bundled licence text lives under. */
internal const val LICENSES_ASSET_ROOT = "licenses"

/** Safety cap so a corrupt or unexpected asset cannot exhaust memory. */
internal const val MAX_LICENSE_BYTES = 8 * 1024 * 1024

/** One licence file discovered under [LICENSES_ASSET_ROOT]. */
internal data class LicenseEntry(
    /** Full asset path, e.g. `licenses/pdfium/pdfium.txt`. */
    val assetPath: String,
    /** Subdirectory below the root (`pdfium`), or empty for top-level files. */
    val group: String,
    /** Human-readable title derived from the file name. */
    val title: String
)

/**
 * Recursively collects licence file paths below [root] using [listChildren]
 * (backed by `AssetManager.list` at runtime). A path whose children list is
 * null or empty is treated as a file, matching `AssetManager` semantics.
 * Results are sorted with top-level files first, then by group and name, so
 * font/OCR notices precede the large PDFium subdirectory.
 */
internal fun collectLicenseEntries(
    root: String = LICENSES_ASSET_ROOT,
    listChildren: (String) -> Array<String>?
): List<LicenseEntry> {
    val paths = mutableListOf<String>()
    val visited = mutableSetOf<String>()

    fun walk(directory: String, depth: Int) {
        if (depth > MAX_LICENSE_DEPTH || !visited.add(directory)) return
        val children = listChildren(directory)?.filter { it.isNotBlank() } ?: return
        for (child in children.sorted()) {
            val path = "$directory/$child"
            val grandChildren = listChildren(path)
            if (grandChildren.isNullOrEmpty()) {
                paths += path
            } else {
                walk(path, depth + 1)
            }
        }
    }

    walk(root, depth = 0)
    return paths
        .map { path ->
            val relative = path.removePrefix("$root/")
            val group = relative.substringBeforeLast('/', missingDelimiterValue = "")
            LicenseEntry(
                assetPath = path,
                group = group,
                title = licenseTitle(relative.substringAfterLast('/'))
            )
        }
        .sortedWith(
            compareBy<LicenseEntry> { it.group.isNotEmpty() }
                .thenBy { it.group.lowercase() }
                .thenBy { it.title.lowercase() }
        )
}

private const val MAX_LICENSE_DEPTH = 6

/** Well-known bundled notices get exact titles; the rest are prettified. */
private val KnownLicenseTitles = mapOf(
    "notice-fonts.txt" to "Fonts — NOTICE index",
    "notice.txt" to "OCR & Translate — NOTICE",
    "roboto-ofl-1.1.txt" to "Roboto — SIL OFL 1.1",
    "noto-sans-arabic-ofl-1.1.txt" to "Noto Sans Arabic — SIL OFL 1.1",
    "notonaskharabic-ofl.txt" to "Noto Naskh Arabic — SIL OFL 1.1",
    "license-bblanchon.txt" to "PDFium binaries (bblanchon) — MIT",
    "pdfium.txt" to "PDFium",
    "rust-library.html" to "Rust library licences"
)

/**
 * Turns a licence file name into a display title without inventing facts:
 * known names map exactly, others only lose their extension and separators
 * (the original file name stays visible as the entry subtitle).
 */
internal fun licenseTitle(fileName: String): String {
    KnownLicenseTitles[fileName.lowercase()]?.let { return it }
    val stem = fileName
        .substringBeforeLast('.', missingDelimiterValue = fileName)
        .replace('-', ' ')
        .replace('_', ' ')
        .trim()
    if (stem.isEmpty()) return fileName
    return stem.replaceFirstChar { it.uppercase() }
}

/** Display label for a subdirectory group, e.g. `pdfium` → `PDFium`. */
internal fun licenseGroupTitle(group: String): String = when (group.lowercase()) {
    "pdfium" -> "PDFium"
    else -> group.replace('-', ' ').replace('_', ' ')
        .replaceFirstChar { it.uppercase() }
}

/**
 * Converts a bundled HTML licence (e.g. PDFium's `rust-library.html`) to
 * readable plain text: block tags become line breaks, all other tags are
 * dropped and the common entities are unescaped. Plain-text licences are
 * returned unchanged apart from line-ending normalisation.
 */
internal fun licensePlainText(assetPath: String, raw: String): String {
    val normalised = raw.replace("\r\n", "\n").replace('\r', '\n')
    if (!assetPath.endsWith(".html", ignoreCase = true) &&
        !assetPath.endsWith(".htm", ignoreCase = true)
    ) {
        return normalised
    }
    return normalised
        .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</(p|div|li|tr|h[1-6]|pre|section|article)>"), "\n")
        .replace(Regex("(?s)<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
        .lines()
        .joinToString("\n") { it.trim().replace(Regex("[ \\t]{2,}"), " ") }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}
