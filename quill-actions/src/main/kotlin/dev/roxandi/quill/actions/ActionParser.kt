package dev.roxandi.quill.actions

import dev.roxandi.quill.core.DiagnosticCode
import dev.roxandi.quill.core.DiagnosticSink
import dev.roxandi.quill.core.ListNode
import dev.roxandi.quill.core.MapNode
import dev.roxandi.quill.core.RawNode
import dev.roxandi.quill.core.ScalarNode
import dev.roxandi.quill.core.ScalarType
import dev.roxandi.quill.core.SourcePos
import dev.roxandi.quill.core.value.Chance
import dev.roxandi.quill.core.value.ValueRegistry
import dev.roxandi.quill.expr.CompiledExpr
import java.time.Duration

// The keys each flow takes; anything else in its map is a typo, not an argument.
private val KEYS =
    mapOf(
        "sequence" to setOf("sequence", "if", "delay"),
        "random" to setOf("random", "if", "delay"),
        "chance" to setOf("chance", "do", "if", "delay"),
        "repeat" to setOf("repeat", "every", "do", "if", "delay"),
        "if" to setOf("if", "then", "else", "delay"),
    )

// `repeat` is unrolled at load, so it has a limit.
private const val MAX_REPEAT = 100

// A list unrolls to at most this many actions, repeats included: nested repeats multiply, so each one is counted.
private const val MAX_ACTIONS = 10_000

/**
 * The grammar of R-ACT: a line `mechanic{args} @targeter ?condition ~delay` (R-ACT-02) and the flows of R-ACT-03.
 * Every mistake is a diagnostic at the part it belongs to, never an exception.
 */
@Suppress("TooManyFunctions")
internal class ActionParser(
    private val calls: CallParser,
    private val values: ValueRegistry,
    private val condition: (RawNode) -> CompiledExpr<Boolean>?,
) {
    // The actions of this parser so far, every repeat unrolled; one parser is one top-level list.
    private var produced = 0L
    private var overflowed = false

    /** The actions of a list, in the order of the file; a `delay{…}` line of its own moves what follows it. */
    fun actions(node: RawNode?): List<CompiledAction> {
        if (node == null) return emptyList()
        val items = if (node is ListNode) node.items else listOf(node)
        var offset = 0L
        return items.mapNotNull { item ->
            val delay = (item as? ScalarNode)?.let { DELAY.matchEntire(it.value) }
            if (delay == null) {
                action(item)?.later(offset)
            } else {
                val text = delay.groupValues[1]
                val parsed = duration(ScalarNode(text, typeOf(text), item.pos), DiagnosticCode.ACTION_SYNTAX)
                offset += parsed?.toMillis() ?: 0L
                null
            }
        }
    }

    /** One action of a list: a line of R-ACT-02, a flow of R-ACT-03, or `~` for nothing at all. */
    fun action(node: RawNode): CompiledAction? {
        if (!reserve(1, node.pos)) return null
        return when (node) {
            is ScalarNode -> {
                if (node.type == ScalarType.NULL) null else short(Line(node.value, node.pos))
            }

            is MapNode -> {
                val flow = KEYS.keys.firstOrNull { it in node.entries }
                if (flow != null && "mechanic" !in node.entries) flow(flow, node) else long(node)
            }

            is ListNode -> {
                calls.wrong(node.pos, "an action is a line or a map, not a list")
            }
        }
    }

    // Reports the first list that grows past MAX_ACTIONS, and builds nothing more of it (QL-ACT-001).
    private fun reserve(
        count: Long,
        at: SourcePos,
    ): Boolean {
        if (!overflowed && produced + count <= MAX_ACTIONS) {
            produced += count
            return true
        }
        if (!overflowed) {
            overflowed = true
            calls.wrong(at, "more than $MAX_ACTIONS actions, counting every repeat unrolled")
        }
        return false
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun short(line: Line): CompiledAction? {
        val start = line.skipSpaces(0)
        val mechanic = calls.mechanic(line, start) ?: return null
        var at = line.skipSpaces(mechanic.end)
        var targeter: CompiledCall? = null
        if (at < line.text.length && line.text[at] == '@') {
            val parsed = calls.targeter(line, at + 1) ?: return null
            targeter = parsed.first
            at = line.skipSpaces(parsed.second)
        }
        var guard: CompiledExpr<Boolean>? = null
        if (at < line.text.length && line.text[at] == '?') {
            val from = line.skipSpaces(at + 1)
            val to = endOfDelay(line, from)
            if (from == to) return calls.wrong(line.at(from), "empty condition")
            val text = line.text.substring(from, to)
            guard = condition(ScalarNode(text, ScalarType.STRING, line.at(from))) ?: return null
            at = line.skipSpaces(to)
        }
        var delay: Duration? = null
        if (at < line.text.length && line.text[at] == '~') {
            val from = line.skipSpaces(at + 1)
            val text = line.text.substring(from)
            delay = duration(ScalarNode(text, typeOf(text), line.at(from)), DiagnosticCode.ACTION_SYNTAX)
                ?: return null
            at = line.text.length
        }
        at = line.skipSpaces(at)
        if (at < line.text.length) {
            return calls.wrong(line.at(at), "unexpected \"${shorten(line.text.substring(at))}\"")
        }
        val accepted = mechanic.definition.targeters
        if (targeter != null && accepted.isNotEmpty() && targeter.name !in accepted) {
            return calls.refused(targeter.pos, accepts(mechanic.definition), null)
        }
        return CompiledAction(mechanic.call, targeter, guard, delay, line.at(start))
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun long(map: MapNode): CompiledAction? {
        val node = map["mechanic"] ?: return calls.missing(map.pos, "mechanic")
        val name = (node as? ScalarNode)?.value?.takeIf { WORD.matches(it) }
        if (name == null) return calls.wrong(node.pos, "a mechanic is a name, such as sound")
        val definition = calls.mechanic(name, node.pos) ?: return null
        var target: RawNode? = null
        var guard: RawNode? = null
        var delay: RawNode? = null
        val args = ArrayList<Arg>()
        map.entries.forEach { (key, entry) ->
            when (key) {
                "mechanic" -> Unit
                "target" -> target = entry.value
                "if" -> guard = entry.value
                "delay" -> delay = entry.value
                else -> args += Arg(key, entry.value, entry.key.pos)
            }
        }
        val call = CompiledCall(definition.name, calls.arguments(args, definition.args), node.pos)
        val targeter = target?.let { this.targeter(it) ?: return null }
        val parsedGuard = guard?.let { condition(it) ?: return null }
        val parsedDelay = delay?.let { duration(it, DiagnosticCode.ACTION_SYNTAX) ?: return null }
        val accepted = definition.targeters
        if (targeter != null && accepted.isNotEmpty() && targeter.name !in accepted) {
            return calls.refused(targeter.pos, accepts(definition), null)
        }
        return CompiledAction(call, targeter, parsedGuard, parsedDelay, map.pos)
    }

    @Suppress("ReturnCount")
    private fun targeter(node: RawNode): CompiledCall? {
        val scalar = node as? ScalarNode ?: return calls.wrong(node.pos, "a target is written as @name{args}")
        val line = Line(scalar.value, scalar.pos)
        val start = if (line.text.startsWith('@')) 1 else 0
        val parsed = calls.targeter(line, start) ?: return null
        val rest = line.skipSpaces(parsed.second)
        if (rest < line.text.length) {
            return calls.wrong(line.at(rest), "unexpected \"${shorten(line.text.substring(rest))}\" after the targeter")
        }
        return parsed.first
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun flow(
        kind: String,
        map: MapNode,
    ): CompiledAction? {
        val keys = KEYS.getValue(kind)
        map.entries.forEach { (key, entry) ->
            if (key !in keys) return calls.wrong(entry.key.pos, "unknown key \"${shorten(key)}\" of $kind")
        }
        val head = map.entries.getValue(kind).value
        val guard = map["if"]?.let { condition(it) ?: return null }
        val delay = map["delay"]?.let { duration(it, DiagnosticCode.ACTION_SYNTAX) ?: return null }
        var otherwise = emptyList<CompiledAction>()
        val branches =
            when (kind) {
                "sequence" -> {
                    listOf(ActionBranch(1.0, actions(head)))
                }

                "random" -> {
                    val choices = head as? ListNode ?: return calls.wrong(head.pos, "random is a list of choices")
                    if (choices.items.isEmpty()) return calls.wrong(head.pos, "random needs at least one choice")
                    choices.items.map { choice(it) ?: return null }
                }

                "chance" -> {
                    val share = calls.value(head, values.chance, DiagnosticCode.ACTION_ARGUMENT)
                    val chance = share as? Chance ?: return null
                    val doing = body(map, "do") ?: return null
                    listOf(ActionBranch(chance.share, doing), ActionBranch(1.0 - chance.share, emptyList()))
                }

                "repeat" -> {
                    // `repeat: {times: 3, every: 1s}` as R-ACT-03 writes it, or `repeat: 3` with `every:` beside it.
                    val fields = head as? MapNode
                    fields?.entries?.forEach { (key, entry) ->
                        if (key != "times" && key != "every") {
                            return calls.wrong(entry.key.pos, "unknown key \"${shorten(key)}\" of repeat")
                        }
                    }
                    val timesNode = fields?.get("times") ?: head
                    val everyNode = fields?.get("every") ?: map["every"]
                    val times = (timesNode as? ScalarNode)?.value?.toIntOrNull()
                    if (times == null || times !in 1..MAX_REPEAT) {
                        return calls.wrong(head.pos, "repeat takes a number of times from 1 to $MAX_REPEAT")
                    }
                    val every =
                        everyNode
                            ?.let {
                                duration(it, DiagnosticCode.ACTION_ARGUMENT) ?: return null
                            }?.toMillis() ?: 0L
                    val before = produced
                    val turns = body(map, "do") ?: return null
                    // The body is counted already; each further turn adds as much again. Checked before unrolling.
                    if (!reserve((times - 1).toLong() * (produced - before), head.pos)) return null
                    listOf(ActionBranch(1.0, List(times) { turn -> turns.map { it.later(turn * every) } }.flatten()))
                }

                else -> {
                    otherwise = actions(map["else"])
                    listOf(ActionBranch(1.0, body(map, "then") ?: return null))
                }
            }
        return CompiledAction(CompiledCall(kind, emptyMap(), map.pos), null, guard, delay, map.pos, branches, otherwise)
    }

    private fun duration(
        node: RawNode,
        code: DiagnosticCode,
    ): Duration? {
        // A duration of the consumer's units first, in ticks; a time shorter than a tick in milliseconds (R-ACT-02).
        val ticks = values.duration.parse(node, DiagnosticSink())?.let { Duration.ofMillis(it.millis) }
        val millis = ticks ?: values.millis.parse(node, DiagnosticSink())
        // Neither: reported as a duration, the word an author knows.
        if (millis == null) calls.value(node, values.duration, code)
        return millis
    }

    private fun body(
        map: MapNode,
        key: String,
    ): List<CompiledAction>? {
        val node = map[key] ?: return calls.missing(map.pos, key)
        return actions(node)
    }

    // A choice of `random`: `{ weight: 3, do: [...] }`, or an action of its own with the weight 1.
    @Suppress("ReturnCount")
    private fun choice(node: RawNode): ActionBranch? {
        val map = node as? MapNode
        if (map == null || "do" !in map.entries) return ActionBranch(1.0, listOf(action(node) ?: return null))
        val weight = map["weight"]?.let { weight(it) ?: return null } ?: 1.0
        return ActionBranch(weight, actions(map["do"]))
    }

    private fun weight(node: RawNode): Double? {
        val number = (node as? ScalarNode)?.value?.toDoubleOrNull()?.takeIf { it >= 0.0 && it.isFinite() }
        if (number == null) return calls.wrong(node.pos, "a weight is a number from 0")
        return number
    }

    // The condition ends where the `~` of the delay starts, outside brackets and quotes: a text may hold both symbols.
    private fun endOfDelay(
        line: Line,
        from: Int,
    ): Int {
        var depth = 0
        var quote: Char? = null
        var i = from
        while (i < line.text.length) {
            val c = line.text[i]
            when {
                quote != null -> if (c == quote) quote = null
                c == '\'' || c == '"' -> quote = c
                c == '[' || c == '(' || c == '{' -> depth++
                c == ']' || c == ')' || c == '}' -> depth--
                c == '~' && depth == 0 -> return i
            }
            i++
        }
        return line.text.length
    }
}

/** The message of a targeter that the mechanic does not accept. */
private fun accepts(definition: MechanicDef): String =
    "${definition.name} accepts ${definition.targeters.sorted().joinToString()}"
