package com.example.myapplication.data

/** Declared supplemental media is appended only when absent from the rendered body. */
internal fun supplementalQbankMediaNames(declared: String?, renderedHtml: String): List<String> {
    val inlineNames = Regex("""(?is)(?:src|href)\s*=\s*(['"])(.*?)\1""").findAll(renderedHtml)
        .map { it.groupValues[2].substringBefore('?').substringBefore('#').substringAfterLast('/').lowercase() }.toSet()
    val safeName = Regex("""(?i)^[a-z0-9_][a-z0-9_.()\-]*\.(?:jpg|jpeg|png|gif|webp|svg|bmp|mp4|webm|mov|m4v|mp3|wav|m4a|ogg)$""")
    return declared.orEmpty().split(Regex("""[,;|\s]+"""))
        .map { it.trim('"', '\'') }.filter { safeName.matches(it) }
        .distinctBy { it.lowercase() }.filterNot { it.lowercase() in inlineNames }
}
