package quill.build

import java.io.File

data class Threshold(
    val line: Int,
    val branch: Int,
)

/** Contents of `gradle/coverage-thresholds.toml`. */
data class CoverageConfig(
    val default: Threshold,
    val modules: Map<String, Threshold>,
    val packages: Map<String, Map<String, Threshold>>,
    val excludedModules: List<String>,
    val excludedClasses: List<String>,
) {
    fun threshold(module: String): Threshold = modules[module] ?: default

    fun packageThresholds(module: String): Map<String, Threshold> = packages[module].orEmpty()

    /** Problems with the module list: modules without tests and names that match no module. */
    fun problems(moduleDirs: Map<String, File>): List<String> {
        val untested =
            moduleDirs
                .filterKeys { it !in excludedModules }
                .filterValues { !hasTests(it) }
                .map { (name, _) -> "$name has no tests under src/test*" }
        val unknown =
            (modules.keys + packages.keys + excludedModules)
                .filter { it !in moduleDirs }
                .map { "$it is listed in coverage-thresholds.toml but is not a module" }
        return untested + unknown
    }

    private fun hasTests(moduleDir: File): Boolean =
        moduleDir
            .resolve("src")
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith("test") }
            .flatMap { it.walk().toList() }
            .any { it.extension in setOf("kt", "java") && TEST_ANNOTATION.containsMatchIn(it.readText()) }

    companion object {
        private val TEST_ANNOTATION = Regex("""@(Test|ParameterizedTest|RepeatedTest|TestFactory)\b""")
        private val KEY_PART = Regex(""""([^"]*)"|([\w-]+)""")

        // A TOML library is not on the allowed dependency list, so anything unexpected fails the build.
        fun parse(text: String): CoverageConfig {
            val sections = mutableMapOf<List<String>, MutableMap<String, String>>()
            var section: MutableMap<String, String>? = null
            text.lines().forEachIndexed { index, raw ->
                val line = raw.substringBefore('#').trim()
                val where = "coverage-thresholds.toml:${index + 1}"
                when {
                    line.isEmpty() -> Unit
                    line.startsWith("[") && line.endsWith("]") -> {
                        val path = KEY_PART.findAll(line).map { it.groupValues[1] + it.groupValues[2] }.toList()
                        require(path !in sections) { "$where: section $line is repeated" }
                        section = sections.getOrPut(path) { mutableMapOf() }
                    }
                    else -> {
                        val current = requireNotNull(section) { "$where: key outside of a section" }
                        require('=' in line) { "$where: expected key = value" }
                        current[line.substringBefore('=').trim()] = line.substringAfter('=').trim()
                    }
                }
            }
            return build(sections)
        }

        private fun build(sections: Map<List<String>, Map<String, String>>): CoverageConfig {
            val default = threshold(requireNotNull(sections[listOf("default")]) { "[default] is missing" }, null)
            val excluded = sections[listOf("excluded")].orEmpty()
            require(excluded.keys.all { it == "modules" || it == "classes" }) { "[excluded]: unknown key" }
            val modules = mutableMapOf<String, Threshold>()
            val packages = mutableMapOf<String, MutableMap<String, Threshold>>()
            sections.forEach { (path, values) ->
                when {
                    path == listOf("default") || path == listOf("excluded") -> Unit
                    path.size == 2 && path[0] == "modules" -> modules[path[1]] = threshold(values, default)
                    path.size == 4 && path[0] == "modules" && path[2] == "packages" ->
                        packages.getOrPut(path[1]) { mutableMapOf() }[path[3]] = threshold(values, default)
                    else -> error("unknown section $path")
                }
            }
            return CoverageConfig(default, modules, packages, strings(excluded["modules"]), strings(excluded["classes"]))
        }

        private fun threshold(
            values: Map<String, String>,
            fallback: Threshold?,
        ): Threshold {
            require(values.keys.all { it == "line" || it == "branch" }) { "unknown key in ${values.keys}" }

            fun percent(
                key: String,
                other: Int?,
            ): Int {
                val value = values[key]?.let { requireNotNull(it.toIntOrNull()) { "$key = $it is not a number" } }
                val result = requireNotNull(value ?: other) { "$key is missing" }
                require(result in 0..100) { "$key = $result is not a percentage" }
                return result
            }
            return Threshold(percent("line", fallback?.line), percent("branch", fallback?.branch))
        }

        private fun strings(array: String?): List<String> {
            if (array == null) return emptyList()
            require(array.startsWith("[") && array.endsWith("]")) { "expected a one-line array, got $array" }
            return Regex(""""([^"]*)"""").findAll(array).map { it.groupValues[1] }.toList()
        }
    }
}
