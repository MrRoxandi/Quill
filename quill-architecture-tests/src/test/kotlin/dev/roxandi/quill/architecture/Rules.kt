package dev.roxandi.quill.architecture

import java.io.File

internal const val ROOT_PACKAGE = "dev.roxandi.quill"

// Strings are consumed too, so that "//" inside one does not start a comment.
private val COMMENT_OR_STRING =
    Regex("""("{3}[\s\S]*?"{3}|"(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])+'|//[^\n]*|/\*[\s\S]*?\*/)""")
private val TEMPLATE = Regex("""\$\{([^}]*)}""")

/** A Kotlin or Java file with comments and string contents removed; `${...}` expressions are kept. */
internal class Source(
    val path: String,
    val text: String,
) {
    val code =
        COMMENT_OR_STRING.replace(text) { match ->
            if (match.value.startsWith('/')) {
                " "
            } else {
                TEMPLATE.findAll(match.value).joinToString(" ", " ", " ") { it.groupValues[1] }
            }
        }
    val module = path.substringBefore('/')
    val isMain = "/src/main/" in path
    val packageName =
        Regex("""(?m)^\s*package\s+([\w.]+)""")
            .find(code)
            ?.groupValues
            ?.get(1)
            .orEmpty()
    val imports =
        Regex("""(?m)^\s*import\s+(?:static\s+)?([\w.]+)""")
            .findAll(code)
            .map { it.groupValues[1] }
            .toList()
}

/** Sources of every module, tests included. */
internal fun sourcesOf(root: File): List<Source> =
    root
        .listFiles()
        .orEmpty()
        .filter { it.isDirectory && it.name.startsWith("quill-") }
        .flatMap { it.resolve("src").walk().toList() }
        .filter { it.extension == "kt" || it.extension == "java" }
        .map { Source(it.relativeTo(root).invariantSeparatorsPath, it.readText()) }

private fun List<Source>.forbid(
    pattern: Regex,
    applies: (Source) -> Boolean = { true },
): List<String> =
    filter(applies).flatMap { source ->
        pattern.findAll(source.code).map { "${source.path}: ${it.value.trim()}" }.distinct()
    }

// Only the supertype list counts: taking a clock as a constructor parameter does not make a class a clock.
private const val PARENS = """\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\)"""
private const val SUPERTYPE = """(?:[\w.]+(?:<[^<>{}]*>)?(?:$PARENS)?\s*,\s*)*(?:[\w.]+\.)?"""

private fun Source.implements(type: String) =
    Regex(
        """\b(?:class|object)(?:\s+\w+)?(?:\s*<[^<>{}]*>)?(?:(?:\s+\w+)?\s+constructor)?(?:\s*$PARENS)?""" +
            """\s*:\s*$SUPERTYPE(?:$type)\b|\bimplements\s+$SUPERTYPE(?:$type)\b""",
    ).containsMatchIn(code)

private const val PLATFORM = """\b(org\.bukkit|io\.papermc|net\.kyori|net\.minecraft|com\.mojang)\."""

// Rule 1 of docs/TESTING.md §5.
internal fun sourcesWithoutPlatform(sources: List<Source>) = sources.forbid(Regex(PLATFORM))

// Rule 2.
internal fun layersWithoutTheirNeighbours(sources: List<Source>): List<String> {
    val core = sources.forbid(Regex("""\b$ROOT_PACKAGE\.(expr|actions)\b""")) { it.module == "quill-core" }
    val expr = sources.forbid(Regex("""\b$ROOT_PACKAGE\.actions\b""")) { it.module == "quill-expr" }
    return core + expr
}

private val THIRD_PARTY_OWNERS =
    mapOf(
        "org.apache.commons.jexl3" to "quill-expr",
        "org.snakeyaml.engine" to "quill-core",
    )

// Rule 3.
internal fun thirdPartyApisStayInTheirModule(sources: List<Source>): List<String> =
    THIRD_PARTY_OWNERS.flatMap { (api, owner) ->
        sources.forbid(Regex("""\b${Regex.escape(api)}\.""")) { it.module != owner }
    }

// Rule 4. Clock implementations may read real time; benchmarks may measure it.
internal fun realTimeOnlyInClocks(sources: List<Source>): List<String> {
    val notClock = { source: Source -> !source.implements("Clock") }
    return sources.forbid(
        Regex("""\b(System\s*(\.|::)\s*currentTimeMillis|(Instant|LocalDateTime)\s*(\.|::)\s*now)\b"""),
        { it.isMain && notClock(it) },
    )
}

// Rule 5 of docs/TESTING.md §5. `list.random()` and `shuffled()` without arguments use Random.Default as well.
internal fun randomnessOnlyInRandomSources(sources: List<Source>): List<String> =
    sources.forbid(
        Regex(
            """\bjava\.util\.(Random|concurrent\.ThreadLocalRandom)\b|\bThreadLocalRandom\b|\bMath\.random\b""" +
                """|\bRandom\.(Default\b|next\w+)|\bRandom\(\s*\)|\.(random|shuffled|shuffle)\(\s*\)""",
        ),
    ) { it.isMain && !it.implements("RandomSource") }

// Rule 6. Top-level types are written with an explicit `public`, so the declaration starts at the column 0.
private val PUBLIC_TYPE =
    Regex(
        """(?m)^public\s+(?:(?:data|sealed|enum|annotation|abstract|open|value|inner)\s+)*""" +
            """(?:class|interface|object|typealias)\b""",
    )

internal fun publicTypesWithoutKDoc(sources: List<Source>): List<String> =
    sources
        .filter { it.isMain && it.path.endsWith(".kt") }
        .flatMap { source ->
            PUBLIC_TYPE
                .findAll(source.text)
                .filterNot { hasKDocBefore(source.text, it.range.first) }
                .map { "${source.path}: ${it.value.trim()}" }
                .toList()
        }

private fun hasKDocBefore(
    text: String,
    offset: Int,
): Boolean {
    val before =
        text
            .substring(0, offset)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    return before.lastOrNull()?.endsWith("*/") == true
}

// Rule 7. An `object` that is reachable from everywhere must not carry state.
private val TOP_OBJECT = Regex("""(?m)^(?:(?:public|internal|private|data)\s+)*object\s+\w+""")
private val MUTABLE_MEMBER =
    Regex(
        """(?m)(?:^|;)\s*(?:(?:public|private|internal|protected)\s+)*""" +
            """(?:var\s|val\s+\w+\s*:\s*Mutable|val\s+\w+\s*=\s*(?:mutable|arrayListOf|hashMapOf|hashSetOf))""",
    )

internal fun singletonObjectsWithoutState(sources: List<Source>): List<String> =
    sources.filter { it.isMain }.flatMap { source ->
        TOP_OBJECT
            .findAll(source.code)
            .mapNotNull { match ->
                val body = membersOf(bodyOf(source.code, match.range.last + 1))
                if (MUTABLE_MEMBER.containsMatchIn(body)) "${source.path}: ${match.value.trim()}" else null
            }.toList()
    }

// Only the object's own members count: the `var`s of its functions and lambdas are locals.
private fun membersOf(body: String): String {
    val members = StringBuilder()
    var depth = 0
    for (char in body) {
        when (char) {
            '{' -> depth++
            '}' -> depth--
            else -> if (depth == 0) members.append(char)
        }
    }
    return members.toString()
}

private fun bodyOf(
    code: String,
    from: Int,
): String {
    val start = code.indexOf('{', from)
    if (start < 0) return ""
    return code.substring(start + 1, closingBrace(code, start))
}

private fun closingBrace(
    code: String,
    start: Int,
): Int {
    var depth = 0
    for (index in start until code.length) {
        when (code[index]) {
            '{' -> depth++
            '}' -> if (--depth == 0) return index
        }
    }
    return code.length
}

// Rule 8: the code and the diagnostics table of docs/SPEC.md §9 name the same codes.
// The codes are string literals, so the raw text is scanned, not `Source.code`.
private val CODE = Regex("""\bQL-[A-Z]+-\d{3}\b""")

internal fun codesMissingFromTheSpecification(
    sources: List<Source>,
    specification: String,
): List<String> {
    val documented = CODE.findAll(specification).map { it.value }.toSet()
    return sources
        .filter { it.isMain }
        .flatMap { source -> CODE.findAll(source.text).map { "${source.path}: ${it.value}" }.toList() }
        .distinct()
        .filterNot { it.substringAfterLast(": ") in documented }
}
