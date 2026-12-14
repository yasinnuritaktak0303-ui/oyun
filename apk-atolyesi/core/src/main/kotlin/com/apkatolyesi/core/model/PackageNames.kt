package com.apkatolyesi.core.model

/** Paket adı doğrulama hatalarının türleri. Arayüz her birini kendi metniyle gösterir. */
enum class PackageNameError {
    EMPTY,
    TOO_LONG,
    NEEDS_TWO_SEGMENTS,
    EMPTY_SEGMENT,
    SEGMENT_STARTS_WITH_DIGIT,
    INVALID_CHARACTER,
    RESERVED_WORD,
    EXAMPLE_PREFIX,
    RESERVED_PREFIX,
}

object PackageNames {
    const val MAX_LENGTH = 150

    private val JAVA_KEYWORDS = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
        "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
        "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
        "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
        "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
        "volatile", "while", "true", "false", "null",
    )

    private val RESERVED_PREFIXES = listOf("android.", "com.android.", "com.google.", "com.apkatolyesi.shell")

    /** Geçerliyse null, değilse ilk bulunan hatayı döndürür. */
    fun validate(name: String): PackageNameError? {
        if (name.isEmpty()) return PackageNameError.EMPTY
        if (name.length > MAX_LENGTH) return PackageNameError.TOO_LONG
        val lower = name.lowercase()
        if (lower == "com.example" || lower.startsWith("com.example.")) return PackageNameError.EXAMPLE_PREFIX
        if (RESERVED_PREFIXES.any { lower == it.trimEnd('.') || lower.startsWith(it) }) return PackageNameError.RESERVED_PREFIX
        val segments = name.split('.')
        if (segments.size < 2) return PackageNameError.NEEDS_TWO_SEGMENTS
        for (segment in segments) {
            if (segment.isEmpty()) return PackageNameError.EMPTY_SEGMENT
            if (segment[0].isDigit()) return PackageNameError.SEGMENT_STARTS_WITH_DIGIT
            if (!segment[0].isAsciiLetter()) return PackageNameError.INVALID_CHARACTER
            if (!segment.all { it.isAsciiLetter() || it.isDigit() && it.code < 128 || it == '_' }) {
                return PackageNameError.INVALID_CHARACTER
            }
            if (segment in JAVA_KEYWORDS) return PackageNameError.RESERVED_WORD
        }
        return null
    }

    fun isValid(name: String): Boolean = validate(name) == null

    /** Uygulama adından (Türkçe karakterler dönüştürülerek) bir paket adı önerir. */
    fun suggest(appName: String, owner: String = "benim"): String {
        val appSlug = slug(appName).ifEmpty { "uygulamam" }
        val ownerSlug = slug(owner).ifEmpty { "benim" }
        val candidate = "com.$ownerSlug.$appSlug"
        return if (isValid(candidate)) candidate else "com.benim.uygulama${appSlug.filter { it.isLetterOrDigit() }}"
    }

    /** Metni paket adı parçasına uygun hale getirir: küçük harf, ASCII, harfle başlar. */
    fun slug(text: String): String {
        val transliterated = buildString {
            for (c in text.trim()) {
                append(
                    when (c) {
                        'ç', 'Ç' -> 'c'
                        'ğ', 'Ğ' -> 'g'
                        'ı', 'I', 'İ', 'i' -> 'i'
                        'ö', 'Ö' -> 'o'
                        'ş', 'Ş' -> 's'
                        'ü', 'Ü' -> 'u'
                        'â', 'Â' -> 'a'
                        'î', 'Î' -> 'i'
                        'û', 'Û' -> 'u'
                        else -> c.lowercaseChar()
                    },
                )
            }
        }
        val cleaned = transliterated.filter { it in 'a'..'z' || it in '0'..'9' }
        val trimmed = cleaned.dropWhile { it.isDigit() }
        val result = if (trimmed.isEmpty()) "" else trimmed.take(40)
        return if (result in JAVA_KEYWORDS) "${result}app" else result
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
}
