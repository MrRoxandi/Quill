package dev.roxandi.quill.architecture

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ArchitectureTest {
    private val root = File("..").canonicalFile
    private val sources = sourcesOf(root)

    private fun assertNone(violations: List<String>) = assertEquals("", violations.joinToString("\n"))

    @Test
    fun `sources of every module are scanned`() {
        val modules = sources.map { it.module }.distinct()

        assertEquals(
            listOf(
                "quill-actions",
                "quill-architecture-tests",
                "quill-benchmarks",
                "quill-core",
                "quill-expr",
                "quill-testkit",
            ),
            modules.sorted(),
        )
    }

    @Test
    fun `no module knows a Minecraft platform`() = assertNone(sourcesWithoutPlatform(sources))

    @Test
    fun `core knows neither expressions nor actions`() = assertNone(layersWithoutTheirNeighbours(sources))

    @Test
    fun `third party APIs stay in their module`() = assertNone(thirdPartyApisStayInTheirModule(sources))

    @Test
    fun `real time is read only by clocks`() = assertNone(realTimeOnlyInClocks(sources))

    @Test
    fun `randomness comes only from RandomSource`() = assertNone(randomnessOnlyInRandomSources(sources))

    @Test
    fun `public types are documented`() = assertNone(publicTypesWithoutKDoc(sources))

    @Test
    fun `singletons carry no state`() = assertNone(singletonObjectsWithoutState(sources))

    @Test
    fun `every diagnostic code in code is in the specification`() {
        val specification = root.resolve("docs/SPEC.md").readText()

        assertTrue(
            Regex("""`QL-[A-Z]+-\d{3}`""").findAll(specification).count() >= 20,
            "the diagnostics table of docs/SPEC.md §9 was not read",
        )
        assertNone(codesMissingFromTheSpecification(sources, specification))
    }

    // Only tracked files: docs/ also holds local working files that git ignores.
    @Test
    fun `no tracked document under docs contains a NUL byte`() {
        val process = ProcessBuilder("git", "ls-files", "-z", "docs").directory(root).start()
        val tracked =
            process.inputStream
                .bufferedReader()
                .readText()
                .split('\u0000')
                .filter { it.isNotEmpty() }
        assertEquals(0, process.waitFor())

        val damaged = tracked.filter { 0.toByte() in root.resolve(it).readBytes() }

        assertEquals(emptyList<String>(), damaged)
    }

    // The rules must fail on violations, not only pass on the repository.
    @Test
    fun `rules report an unknown code and a mutable public object`() {
        val source =
            Source(
                "quill-core/src/main/kotlin/Fake.kt",
                """
                /** Loader. */
                public object YamlLoader { var counter = 0 }
                /** Stateless, its local var is not a member. */
                public object Stateless { fun f() { var local = 1 } }
                const val CODE = "QL-CFG-999"
                """.trimIndent(),
            )

        assertEquals(
            listOf("quill-core/src/main/kotlin/Fake.kt: public object YamlLoader"),
            singletonObjectsWithoutState(listOf(source)),
        )
        assertEquals(
            listOf("quill-core/src/main/kotlin/Fake.kt: QL-CFG-999"),
            codesMissingFromTheSpecification(listOf(source), "`QL-CFG-001`"),
        )
    }
}
