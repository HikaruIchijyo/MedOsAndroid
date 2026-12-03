package com.example.myapplication.data

import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.Node
import org.mozilla.javascript.Parser
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Token
import org.mozilla.javascript.Undefined
import org.mozilla.javascript.ast.Assignment
import org.mozilla.javascript.ast.AstNode
import org.mozilla.javascript.ast.InfixExpression
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.NodeVisitor
import java.util.ArrayDeque

class FormulaRejected(
    message: String,
    val reason: FormulaFailureReason = FormulaFailureReason.RUNTIME,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause) {
    constructor(message: String, cause: Throwable?) : this(message, FormulaFailureReason.RUNTIME, cause)
}

/**
 * Executes bundled formula snippets only. A fresh Rhino safe scope is created for every
 * calculation. The source is checked for blocked capabilities and structural bounds, then a
 * hardened runtime keeps the small JavaScript surface that the bundled formulas actually use.
 * The instruction budget and wall clock remain the boundary for anything that runs.
 */
object MdCalcFormulaEngine {
    private const val MAX_SOURCE_CHARS = 1_048_576
    private const val MAX_INPUTS = 128
    private const val MAX_OUTPUT_COMPONENTS = 64L
    private const val MAX_NAME_CHARS = 256
    private const val MAX_VALUE_CHARS = 1_024
    private const val MAX_UNIT_CHARS = 256
    private const val MAX_MESSAGE_CHARS = 8_192
    private const val MAX_AST_NODES = 400_000
    private const val MAX_AST_DEPTH = 512
    private val reservedInputNames = setOf(
        "Math", "calc_output", "parseFloat", "parseInt", "Number", "String", "Boolean",
        "Array", "Date", "JSON", "Object", "console", "UOMSYSTEM", "NaN", "Infinity",
        "undefined", "isNaN", "isFinite",
    )
    private val suspiciousAccess = Regex(
        """(?i)\b(java|javax|android|packages|importclass|importpackage|javaadapter|classloader|runtime|processbuilder|url|httpurlconnection|socket|fetch|xmlhttprequest|websocket|webview)\b"""
    )
    private val suspiciousAllocation = Regex(
        """\beval\s*\(|\bFunction\s*\(|\bRegExp\s*\(|\bfromCharCode\s*\(|\.\s*(?:repeat|join)\s*\("""
    )

    fun evaluate(logic: String, inputs: Map<String, Double>): List<ImportedCalculatorOutput> {
        val normalized = normalizeFormula(logic)
        validateNormalized(normalized, inputs)
        return SandboxContextFactory.call { context ->
            val scope = context.initSafeStandardObjects()
            val output = context.newArray(scope, 0) as? NativeArray
                ?: throw FormulaRejected(
                    "The local formula output channel could not be initialized.",
                    FormulaFailureReason.RUNTIME,
                )
            hardenRuntime(scope, output)
            installFormulaPrelude(context, scope)
            inputs.forEach { (name, value) -> ScriptableObject.putProperty(scope, name, value) }
            ScriptableObject.putProperty(scope, "calc_output", output)
            try {
                context.evaluateString(scope, normalized, "bundled-mdcalc-formula", 1, null)
            } catch (error: FormulaRejected) {
                throw error
            } catch (error: Throwable) {
                throw FormulaRejected("The local formula could not be safely evaluated.", error)
            }
            outputs(output)
        }
    }

    private val calcOutputReinit = Regex(
        """(?:\bvar\s+)?\bcalc_output\s*=\s*\[\s*\]\s*;?"""
    )

    private fun normalizeFormula(logic: String): String =
        calcOutputReinit.replace(logic, ";")

    /**
     * Keeps the standard globals that bundled formulas use, then empties every standard
     * prototype and re-attaches only the listed methods. Constructors that enable code
     * generation or reflection are not restored.
     */
    private fun hardenRuntime(scope: ScriptableObject, output: NativeArray) {
        val globalIds = scope.allIds
        val math = global(scope, "Math")
        val parseFloatFn = global(scope, "parseFloat")
        val parseIntFn = global(scope, "parseInt")
        val numberFn = global(scope, "Number")
        val stringFn = global(scope, "String")
        val booleanFn = global(scope, "Boolean")
        val arrayFn = global(scope, "Array")
        val dateFn = global(scope, "Date")
        val jsonFn = global(scope, "JSON")
        val objectFn = global(scope, "Object")
        val isNaNFn = global(scope, "isNaN")
        val isFiniteFn = global(scope, "isFinite")
        val outputPush = ScriptableObject.getProperty(output, "push")
        if (outputPush == Scriptable.NOT_FOUND) {
            throw FormulaRejected(
                "The local formula output channel could not be initialized.",
                FormulaFailureReason.RUNTIME,
            )
        }

        val numberMethods = setOf("toFixed", "toPrecision", "toExponential", "toString", "valueOf")
        val stringMethods = setOf(
            "toString", "valueOf", "charAt", "charCodeAt", "includes", "indexOf", "lastIndexOf",
            "slice", "split", "substring", "substr", "replace", "toLowerCase", "toUpperCase", "trim",
        )
        val booleanMethods = setOf("toString", "valueOf")
        val arrayMethods = setOf(
            "push", "pop", "shift", "unshift", "slice", "splice", "concat", "reverse", "sort",
            "filter", "forEach", "map", "reduce", "indexOf", "lastIndexOf", "includes",
        )
        val dateMethods = setOf(
            "getTime", "valueOf", "toString", "toISOString", "toLocaleString",
            "toLocaleDateString", "getFullYear", "getMonth", "getDate", "getDay",
            "getHours", "getMinutes", "getSeconds", "getUTCFullYear", "getUTCMonth", "getUTCDate",
        )
        val objectMethods = setOf("toString", "valueOf")
        val allowedPrototypeMethods = listOf(
            prototypeOf(numberFn) to numberMethods,
            prototypeOf(stringFn) to stringMethods,
            prototypeOf(booleanFn) to booleanMethods,
            prototypeOf(arrayFn) to arrayMethods,
            prototypeOf(dateFn) to dateMethods,
            prototypeOf(objectFn) to objectMethods,
        ).filter { it.first != null }.associate { it.first!! to it.second }

        val prototypes = mutableListOf<ScriptableObject>()
        globalIds.forEach { id ->
            val value = property(scope, id) as? Scriptable ?: return@forEach
            val prototype = ScriptableObject.getProperty(value, "prototype") as? ScriptableObject
                ?: return@forEach
            if (prototypes.none { it === prototype }) prototypes += prototype
        }
        (output.prototype as? ScriptableObject)?.let { prototype ->
            if (prototypes.none { it === prototype }) prototypes += prototype
        }

        prototypes.forEach { prototype ->
            val allowed = allowedPrototypeMethods[prototype].orEmpty()
            val preserved = allowed.associateWith { id -> ScriptableObject.getProperty(prototype, id) }
                .filterValues { it != Scriptable.NOT_FOUND }
            prototype.allIds.forEach { id -> deleteProperty(prototype, id) }
            preserved.forEach { (id, value) ->
                ScriptableObject.putProperty(prototype, id, value)
            }
            // Rhino's array filter/map/slice build their result through
            // Array[Symbol.species]; the species getter returns whatever object holds it.
            // A deleted constructor reads back as NOT_FOUND, which Rhino treats as a broken
            // constructor instead of falling back to a plain array, so keep an explicit
            // undefined there. The constructor stays unreachable to formulas either way.
            ScriptableObject.putProperty(prototype, "constructor", Undefined.instance)
            prototype.sealObject()
        }
        globalIds.forEach { id -> deleteProperty(scope, id) }
        listOf("Packages", "java", "javax", "org", "com", "android", "JavaAdapter").forEach {
            ScriptableObject.deleteProperty(scope, it)
        }

        listOf(
            "Math" to math,
            "parseFloat" to parseFloatFn,
            "parseInt" to parseIntFn,
            "Number" to numberFn,
            "String" to stringFn,
            "Boolean" to booleanFn,
            "Array" to arrayFn,
            "Date" to dateFn,
            "JSON" to jsonFn,
            "Object" to objectFn,
            "isNaN" to isNaNFn,
            "isFinite" to isFiniteFn,
        ).forEach { (name, value) ->
            if (value != Scriptable.NOT_FOUND) {
                ScriptableObject.putProperty(scope, name, value)
            }
        }

        (arrayFn as? ScriptableObject)?.let { array ->
            listOf("from", "of").forEach { ScriptableObject.deleteProperty(array, it) }
        }
        (stringFn as? ScriptableObject)?.let { string ->
            listOf("fromCharCode", "fromCodePoint", "raw").forEach { ScriptableObject.deleteProperty(string, it) }
        }
        (objectFn as? ScriptableObject)?.let { obj ->
            val objectStatics = setOf("keys", "values", "entries")
            obj.allIds.forEach { id ->
                if (id.toString() !in objectStatics) deleteProperty(obj, id)
            }
        }

        output.defineProperty(
            "push",
            outputPush,
            ScriptableObject.READONLY or ScriptableObject.PERMANENT or ScriptableObject.DONTENUM,
        )
    }

    private fun installFormulaPrelude(context: Context, scope: ScriptableObject) {
        context.evaluateString(scope, FORMULA_PRELUDE, "bundled-mdcalc-prelude", 1, null)
    }

    private fun global(scope: ScriptableObject, name: String): Any =
        ScriptableObject.getProperty(scope, name)

    private fun prototypeOf(value: Any): ScriptableObject? =
        (value as? Scriptable)?.let { ScriptableObject.getProperty(it, "prototype") as? ScriptableObject }

    private fun property(value: Scriptable, id: Any): Any = when (id) {
        is Number -> ScriptableObject.getProperty(value, id.toInt())
        else -> ScriptableObject.getProperty(value, id.toString())
    }

    private fun deleteProperty(value: Scriptable, id: Any) {
        when (id) {
            is Number -> ScriptableObject.deleteProperty(value, id.toInt())
            else -> ScriptableObject.deleteProperty(value, id.toString())
        }
    }

    private fun validateNormalized(formula: String, inputs: Map<String, Double>) {
        if (formula.isBlank() || formula.length > MAX_SOURCE_CHARS) {
            throw FormulaRejected("Invalid local formula.", FormulaFailureReason.STATIC_VALIDATION)
        }
        if (suspiciousAccess.containsMatchIn(formula)) {
            throw FormulaRejected("Formula requests blocked class or network access.", FormulaFailureReason.BLOCKED_ACCESS)
        }
        if (suspiciousAllocation.containsMatchIn(formula)) {
            throw FormulaRejected("Formula requests a blocked native allocation primitive.", FormulaFailureReason.BLOCKED_ACCESS)
        }
        if (inputs.size > MAX_INPUTS) {
            throw FormulaRejected("Formula has too many local inputs.", FormulaFailureReason.STATIC_VALIDATION)
        }
        inputs.forEach { (name, value) ->
            if (!name.matches(Regex("[A-Za-z_$][A-Za-z0-9_$]*")) || name in reservedInputNames) {
                throw FormulaRejected("Formula has an invalid local input name.", FormulaFailureReason.STATIC_VALIDATION)
            }
            if (!value.isFinite()) {
                throw FormulaRejected("One or more local inputs are not finite numbers.", FormulaFailureReason.INVALID_INPUT)
            }
        }
        validateStructure(formula)
    }

    /**
     * Structural validation only. The hardening above, the instruction budget and the wall clock
     * are the execution boundary; a type-inference pass would reject ordinary JavaScript that the
     * bundled formulas legitimately use (truthiness, switch, functions, arrays, dates).
     */
    private fun validateStructure(source: String) {
        val root = try {
            Parser().parse(source, "bundled-mdcalc-formula", 1)
        } catch (error: StackOverflowError) {
            throw FormulaRejected(
                "Formula is too deeply nested for local evaluation.",
                FormulaFailureReason.STATIC_VALIDATION,
                error,
            )
        } catch (error: OutOfMemoryError) {
            throw FormulaRejected(
                "Formula is too large for local evaluation.",
                FormulaFailureReason.STATIC_VALIDATION,
                error,
            )
        } catch (error: Throwable) {
            throw FormulaRejected(
                "Formula could not be parsed for local evaluation.",
                FormulaFailureReason.STATIC_VALIDATION,
                error,
            )
        }
        enforceAstBounds(root)
        try {
            rejectUnboundedTextGrowth(root)
        } catch (error: FormulaRejected) {
            throw error
        } catch (error: StackOverflowError) {
            throw FormulaRejected(
                "Formula is too deeply nested for local evaluation.",
                FormulaFailureReason.STATIC_VALIDATION,
                error,
            )
        } catch (error: OutOfMemoryError) {
            throw FormulaRejected(
                "Formula is too large for local evaluation.",
                FormulaFailureReason.STATIC_VALIDATION,
                error,
            )
        }
    }

    private fun enforceAstBounds(root: AstNode) {
        val pending = ArrayDeque<Pair<Node, Int>>()
        pending.addLast(root to 1)
        var nodeCount = 0
        while (pending.isNotEmpty()) {
            val (node, depth) = pending.removeLast()
            nodeCount++
            if (nodeCount > MAX_AST_NODES || depth > MAX_AST_DEPTH) {
                throw FormulaRejected(
                    "Formula is too large for local evaluation.",
                    FormulaFailureReason.STATIC_VALIDATION,
                )
            }
            pushInfixOperands(node, depth, pending)
            var child = node.firstChild
            while (child != null) {
                pending.addLast(child to depth + 1)
                child = child.next
            }
        }
    }

    private fun pushInfixOperands(node: Node, depth: Int, pending: ArrayDeque<Pair<Node, Int>>) {
        if (node !is InfixExpression) return
        // Infix operands are fields, not children, so walk them explicitly; the parser
        // builds long `a + b + c` chains as deeply nested left operands.
        node.left?.let { pending.addLast(it to depth + 1) }
        node.right?.let { pending.addLast(it to depth + 1) }
    }

    private fun rejectUnboundedTextGrowth(root: AstNode) {
        // Rhino keeps many operands and statements in fields rather than the child chain,
        // so the node visitor is the only walk that reaches assignments inside loop bodies.
        root.visit(object : NodeVisitor {
            override fun visit(node: AstNode): Boolean {
                if (node is Assignment) checkAssignmentGrowth(node)
                return true
            }
        })
    }

    private fun checkAssignmentGrowth(node: Assignment) {
        val target = (node.left as? Name)?.identifier ?: return
        if (node.operator == Token.ASSIGN) {
            val right = node.right as? InfixExpression ?: return
            if (right.operator != Token.ADD) return
            if (countNameOccurrences(right, target) >= 2) rejectTextGrowth()
        } else if (node.operator == Token.ASSIGN_ADD) {
            if (countNameOccurrences(node.right, target) >= 1) rejectTextGrowth()
        }
    }

    private fun countNameOccurrences(root: AstNode, identifier: String): Int {
        var count = 0
        root.visit(object : NodeVisitor {
            override fun visit(node: AstNode): Boolean {
                if (node is Name && node.identifier == identifier) count++
                return true
            }
        })
        return count
    }

    private fun rejectTextGrowth(): Nothing = throw FormulaRejected(
        "Formula requests unsupported self-referential text growth.",
        FormulaFailureReason.UNSUPPORTED_OPERATION,
    )

    private fun outputs(value: Scriptable): List<ImportedCalculatorOutput> {
        val output = value as? NativeArray ?: throw FormulaRejected("Formula output is not a local result list.")
        val outputLength = output.length
        if (outputLength <= 0L) throw FormulaRejected("Formula produced no structured local results.")
        if (outputLength > MAX_OUTPUT_COMPONENTS) throw FormulaRejected("Formula produced too many local result components.")
        val componentCount = outputLength.toInt()
        return (0 until componentCount).map { index ->
            val item = ScriptableObject.getProperty(output, index) as? Scriptable
                ?: throw FormulaRejected("Formula contains an invalid local result item.")
            val name = boundedString(item, "name", MAX_NAME_CHARS)?.takeIf { it.isNotBlank() }
                ?: throw FormulaRejected("Formula result is missing a name.")
            val rawValue = ScriptableObject.getProperty(item, "value")
            if (rawValue == Scriptable.NOT_FOUND) {
                throw FormulaRejected("Formula result is missing a value.")
            }
            val result = when (rawValue) {
                null, Undefined.instance -> ""
                is Number -> {
                    if (!rawValue.toDouble().isFinite()) {
                        throw FormulaRejected("Formula result has a non-finite value.")
                    }
                    primitiveString(rawValue, MAX_VALUE_CHARS)
                }
                else -> primitiveString(rawValue, MAX_VALUE_CHARS)
            }
            if (result.equals("nan", ignoreCase = true) || result.equals("infinity", ignoreCase = true) || result.equals("-infinity", ignoreCase = true)) {
                throw FormulaRejected("Formula result has a non-finite value.")
            }
            ImportedCalculatorOutput(
                name,
                result,
                boundedString(item, "value_text", MAX_UNIT_CHARS),
                boundedString(item, "message", MAX_MESSAGE_CHARS)?.let(::sanitizeMessage),
            )
        }
    }

    private fun boundedString(value: Scriptable, key: String, maxChars: Int): String? {
        val property = ScriptableObject.getProperty(value, key)
        return property.takeUnless { it == Scriptable.NOT_FOUND || it == null || it === Undefined.instance }
            ?.let { primitiveString(it, maxChars) }
    }

    private fun primitiveString(value: Any, maxChars: Int): String {
        if (value !is String && value !is Number && value !is Boolean && value !is CharSequence) {
            throw FormulaRejected("Formula result contains a non-primitive value.")
        }
        val result = Context.toString(value)
        if (result.length > maxChars) throw FormulaRejected("Formula result text exceeds its local size limit.")
        return result
    }

    private fun sanitizeMessage(message: String): String =
        CalculatorText.toReadableText(message)?.replace('\n', ' ').orEmpty()

    private object SandboxContextFactory : ContextFactory() {
        private const val MAX_INSTRUCTIONS = 20_000_000
        private const val MAX_RUNTIME_NANOS = 4_000_000_000L
        private val deadlines = ThreadLocal<Long>()
        private val instructions = ThreadLocal<Int>()

        override fun makeContext(): Context = super.makeContext().apply {
            optimizationLevel = -1
            instructionObserverThreshold = 10_000
            setClassShutter(org.mozilla.javascript.ClassShutter { false })
        }

        override fun observeInstructionCount(context: Context, instructionCount: Int) {
            val deadline = deadlines.get() ?: throw FormulaRejected("Formula execution budget was not initialized.")
            val usedInstructions = (instructions.get() ?: 0) + instructionCount
            instructions.set(usedInstructions)
            if (usedInstructions >= MAX_INSTRUCTIONS || java.lang.System.nanoTime() > deadline || Thread.currentThread().isInterrupted) {
                throw FormulaRejected(
                    "Formula exceeded its fixed local execution budget.",
                    FormulaFailureReason.EXECUTION_BUDGET,
                )
            }
        }

        fun <T> call(block: (Context) -> T): T {
            deadlines.set(java.lang.System.nanoTime() + MAX_RUNTIME_NANOS)
            instructions.set(0)
            return try {
                super.call { context -> block(context) }
            } catch (error: FormulaRejected) {
                throw error
            } catch (error: Throwable) {
                throw FormulaRejected("The local formula could not be safely evaluated.", error)
            } finally {
                deadlines.remove()
                instructions.remove()
            }
        }
    }

    private val FORMULA_PRELUDE = """
        this.NaN = 0 / 0;
        this.Infinity = 1 / 0;
        this.undefined = void 0;
        this.UOMSYSTEM = true;
        this.console = {
            log: function () {},
            info: function () {},
            warn: function () {},
            error: function () {},
            debug: function () {},
            trace: function () {}
        };
    """.trimIndent()
}
