package com.example.myapplication.data

import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.Parser
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Token
import org.mozilla.javascript.ast.Assignment
import org.mozilla.javascript.ast.AstNode
import org.mozilla.javascript.ast.AstRoot
import org.mozilla.javascript.ast.Block
import org.mozilla.javascript.ast.ConditionalExpression
import org.mozilla.javascript.ast.EmptyStatement
import org.mozilla.javascript.ast.ExpressionStatement
import org.mozilla.javascript.ast.FunctionCall
import org.mozilla.javascript.ast.IfStatement
import org.mozilla.javascript.ast.InfixExpression
import org.mozilla.javascript.ast.KeywordLiteral
import org.mozilla.javascript.ast.Name
import org.mozilla.javascript.ast.NumberLiteral
import org.mozilla.javascript.ast.ObjectLiteral
import org.mozilla.javascript.ast.ObjectProperty
import org.mozilla.javascript.ast.ParenthesizedExpression
import org.mozilla.javascript.ast.PropertyGet
import org.mozilla.javascript.ast.Scope
import org.mozilla.javascript.ast.StringLiteral
import org.mozilla.javascript.ast.UnaryExpression
import org.mozilla.javascript.ast.VariableDeclaration
import org.mozilla.javascript.ast.VariableInitializer
import java.util.ArrayDeque

class FormulaRejected(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/**
 * Executes bundled formula snippets only. A fresh Rhino safe scope is created for every
 * calculation; Java package/class bridging and network-like access are rejected before eval.
 */
object MdCalcFormulaEngine {
    private const val MAX_SOURCE_CHARS = 32_768
    private const val MAX_INPUTS = 128
    private const val MAX_OUTPUT_COMPONENTS = 64L
    private const val MAX_NAME_CHARS = 256
    private const val MAX_VALUE_CHARS = 1_024
    private const val MAX_UNIT_CHARS = 256
    private const val MAX_MESSAGE_CHARS = 2_048
    private val suspiciousAccess = Regex(
        """(?i)\b(java|javax|android|packages|importclass|importpackage|javaadapter|classloader|runtime|processbuilder|url|httpurlconnection|socket|fetch|xmlhttprequest|websocket|webview)\b"""
    )
    private val suspiciousAllocation = Regex(
        """(?i)(\bnew\s+|\b(array|function|eval|regexp|date|xml|json)\s*\(|\.\s*(repeat|join)\s*\(|\bfromcharcode\s*\()"""
    )

    fun evaluate(formula: String, inputs: Map<String, Double>): List<ImportedCalculatorOutput> {
        validate(formula, inputs)
        return SandboxContextFactory.call { context ->
            val scope = context.initSafeStandardObjects()
            val output = context.newArray(scope, 0) as? NativeArray
                ?: throw FormulaRejected("The local formula output channel could not be initialized.")
            hardenRuntime(scope, output)
            inputs.forEach { (name, value) -> ScriptableObject.putProperty(scope, name, value) }
            ScriptableObject.putProperty(scope, "calc_output", output)
            try {
                context.evaluateString(scope, formula, "bundled-mdcalc-formula", 1, null)
            } catch (error: FormulaRejected) {
                throw error
            } catch (error: Throwable) {
                throw FormulaRejected("The local formula could not be safely evaluated.", error)
            }
            outputs(output)
        }
    }

    /**
     * Retains only Math from Rhino's standard global surface. Literals still need their hidden
     * standard prototypes, so every standard prototype is emptied and sealed before its public
     * constructor is removed. calc_output receives its one engine-owned push function as an own,
     * immutable property after Array.prototype has been stripped.
     */
    private fun hardenRuntime(scope: ScriptableObject, output: NativeArray) {
        val globalIds = scope.allIds
        val math = ScriptableObject.getProperty(scope, "Math")
        val outputPush = ScriptableObject.getProperty(output, "push")
        if (outputPush == Scriptable.NOT_FOUND) {
            throw FormulaRejected("The local formula output channel could not be initialized.")
        }

        val prototypes = mutableListOf<ScriptableObject>()
        globalIds.forEach { id ->
            val global = property(scope, id) as? Scriptable ?: return@forEach
            val prototype = ScriptableObject.getProperty(global, "prototype") as? ScriptableObject
                ?: return@forEach
            if (prototypes.none { it === prototype }) prototypes += prototype
        }
        (output.prototype as? ScriptableObject)?.let { prototype ->
            if (prototypes.none { it === prototype }) prototypes += prototype
        }

        prototypes.forEach { prototype ->
            prototype.allIds.forEach { id -> deleteProperty(prototype, id) }
            prototype.sealObject()
        }
        globalIds.forEach { id -> deleteProperty(scope, id) }
        listOf("Packages", "java", "javax", "org", "com", "android", "JavaAdapter").forEach {
            ScriptableObject.deleteProperty(scope, it)
        }

        if (math != Scriptable.NOT_FOUND) {
            (math as? ScriptableObject)?.sealObject()
            ScriptableObject.putProperty(scope, "Math", math)
        }
        output.defineProperty(
            "push",
            outputPush,
            ScriptableObject.READONLY or ScriptableObject.PERMANENT or ScriptableObject.DONTENUM,
        )
    }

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

    private fun validate(formula: String, inputs: Map<String, Double>) {
        if (formula.isBlank() || formula.length > MAX_SOURCE_CHARS) throw FormulaRejected("Invalid local formula.")
        if (suspiciousAccess.containsMatchIn(formula)) throw FormulaRejected("Formula requests blocked class or network access.")
        if (suspiciousAllocation.containsMatchIn(formula)) throw FormulaRejected("Formula requests a blocked native allocation primitive.")
        if (inputs.size > MAX_INPUTS || inputs.any { (name, value) -> !name.matches(Regex("[A-Za-z_$][A-Za-z0-9_$]*")) || !value.isFinite() }) {
            throw FormulaRejected("Formula inputs must be finite named numbers.")
        }
        StaticFormulaValidator(inputs.keys).validate(formula)
    }

    /**
     * Conservative capability/type validator. Runtime hardening stays in place as defense in depth,
     * but unsupported formulas are rejected before Rhino can allocate mutable intermediate strings.
     */
    private class StaticFormulaValidator(inputNames: Set<String>) {
        private companion object {
            const val MAX_AST_NODES = 4_096
            const val MAX_AST_DEPTH = 256
        }

        private enum class ValueKind { NUMBER, BOOLEAN, UNIT }

        private val symbols = inputNames.associateWith { ValueKind.NUMBER }.toMutableMap()
        private val mathFunctions = setOf(
            "abs", "acos", "asin", "atan", "atan2", "ceil", "cos", "exp", "floor", "log",
            "max", "min", "pow", "round", "sin", "sqrt", "tan",
        )
        private val mathConstants = setOf("E", "LN2", "LN10", "LOG2E", "LOG10E", "PI", "SQRT1_2", "SQRT2")
        private var inferenceVisits = 0
        private var inferenceDepth = 0

        fun validate(source: String) {
            try {
                val root = Parser().parse(source, "bundled-mdcalc-formula", 1)
                enforceAstBounds(root)
                checkContainer(root)
            } catch (error: FormulaRejected) {
                throw error
            } catch (error: StackOverflowError) {
                throw FormulaRejected("Formula failed conservative static validation.", error)
            } catch (error: OutOfMemoryError) {
                throw FormulaRejected("Formula failed conservative static validation.", error)
            } catch (error: Throwable) {
                throw FormulaRejected("Formula failed conservative static validation.", error)
            }
        }

        private fun enforceAstBounds(root: AstNode) {
            val pending = ArrayDeque<Pair<AstNode, Int>>()
            pending.addLast(root to 1)
            var nodeCount = 0
            while (pending.isNotEmpty()) {
                val (node, depth) = pending.removeLast()
                if (++nodeCount > MAX_AST_NODES || depth > MAX_AST_DEPTH) reject()
                addChildren(node, depth, pending)
            }
        }

        private fun addChildren(
            node: AstNode,
            depth: Int,
            pending: ArrayDeque<Pair<AstNode, Int>>,
        ) {
            fun add(child: AstNode?) {
                child?.let { pending.addLast(it to depth + 1) }
            }

            when (node) {
                is AstRoot, is Block, is Scope -> node.forEach { add(it as? AstNode ?: reject()) }
                is EmptyStatement, is NumberLiteral, is KeywordLiteral, is Name, is StringLiteral -> Unit
                is VariableDeclaration -> node.variables.forEach(::add)
                is VariableInitializer -> {
                    add(node.target)
                    add(node.initializer)
                }
                is ExpressionStatement -> add(node.expression)
                is IfStatement -> {
                    add(node.condition)
                    add(node.thenPart)
                    add(node.elsePart)
                }
                is ParenthesizedExpression -> add(node.expression)
                is ConditionalExpression -> {
                    add(node.testExpression)
                    add(node.trueExpression)
                    add(node.falseExpression)
                }
                is Assignment -> {
                    add(node.left)
                    add(node.right)
                }
                is FunctionCall -> {
                    add(node.target)
                    node.arguments.forEach(::add)
                }
                is PropertyGet -> {
                    add(node.target)
                    add(node.property)
                }
                is UnaryExpression -> add(node.operand)
                is ObjectLiteral -> node.elements.forEach(::add)
                is ObjectProperty -> {
                    add(node.key)
                    add(node.value)
                }
                is InfixExpression -> {
                    add(node.left)
                    add(node.right)
                }
                else -> reject(node.javaClass.simpleName)
            }
        }

        private fun checkContainer(container: AstNode) {
            container.forEach { child ->
                checkStatement(child as? AstNode
                    ?: throw FormulaRejected("Formula failed conservative static validation."))
            }
        }

        private fun checkStatement(node: AstNode) {
            when (node) {
                is AstRoot, is Block, is Scope -> checkContainer(node)
                is EmptyStatement -> Unit
                is VariableDeclaration -> node.variables.forEach { variable ->
                    val target = variable.target as? Name
                        ?: reject()
                    if (target.identifier in symbols || target.identifier in setOf("Math", "calc_output")) reject()
                    val initializer = variable.initializer ?: reject()
                    val kind = infer(initializer)
                    if (kind == ValueKind.UNIT) reject()
                    symbols[target.identifier] = kind
                }
                is ExpressionStatement -> infer(node.expression)
                is IfStatement -> {
                    requireKind(infer(node.condition), ValueKind.BOOLEAN)
                    checkStatement(node.thenPart)
                    node.elsePart?.let(::checkStatement)
                }
                else -> reject(node.javaClass.simpleName)
            }
        }

        private fun infer(node: AstNode): ValueKind {
            if (inferenceVisits >= MAX_AST_NODES || inferenceDepth >= MAX_AST_DEPTH) reject()
            inferenceVisits++
            inferenceDepth++
            return try {
                inferBounded(node)
            } finally {
                inferenceDepth--
            }
        }

        private fun inferBounded(node: AstNode): ValueKind = when (node) {
            is NumberLiteral -> ValueKind.NUMBER
            is KeywordLiteral -> if (node.isBooleanLiteral) ValueKind.BOOLEAN else reject()
            is Name -> symbols[node.identifier] ?: reject()
            is ParenthesizedExpression -> infer(node.expression)
            is ConditionalExpression -> {
                requireKind(infer(node.testExpression), ValueKind.BOOLEAN)
                val whenTrue = infer(node.trueExpression)
                val whenFalse = infer(node.falseExpression)
                if (whenTrue != whenFalse || whenTrue == ValueKind.UNIT) reject()
                whenTrue
            }
            is Assignment -> assignment(node)
            is FunctionCall -> call(node)
            is PropertyGet -> mathConstant(node)
            is UnaryExpression -> unary(node)
            is InfixExpression -> infix(node)
            else -> reject()
        }

        private fun assignment(node: Assignment): ValueKind {
            val target = node.left as? Name ?: reject()
            val previous = symbols[target.identifier] ?: reject()
            if (target.identifier in setOf("Math", "calc_output")) reject()
            val next = infer(node.right)
            return when (node.operator) {
                Token.ASSIGN -> {
                    if (previous != next || next == ValueKind.UNIT) reject()
                    next
                }
                Token.ASSIGN_ADD, Token.ASSIGN_SUB, Token.ASSIGN_MUL, Token.ASSIGN_DIV,
                Token.ASSIGN_MOD, Token.ASSIGN_BITOR, Token.ASSIGN_BITXOR, Token.ASSIGN_BITAND,
                Token.ASSIGN_LSH, Token.ASSIGN_RSH, Token.ASSIGN_URSH -> {
                    requireKind(previous, ValueKind.NUMBER)
                    requireKind(next, ValueKind.NUMBER)
                    ValueKind.NUMBER
                }
                else -> reject()
            }
        }

        private fun call(node: FunctionCall): ValueKind {
            val target = node.target as? PropertyGet ?: reject()
            val owner = target.target as? Name ?: reject()
            val property = target.property.identifier
            return when {
                owner.identifier == "Math" && property in mathFunctions -> {
                    node.arguments.forEach { requireKind(infer(it), ValueKind.NUMBER) }
                    ValueKind.NUMBER
                }
                owner.identifier == "calc_output" && property == "push" -> {
                    if (node.arguments.size != 1) reject()
                    validateOutput(node.arguments.single() as? ObjectLiteral ?: reject())
                    ValueKind.UNIT
                }
                else -> reject()
            }
        }

        private fun mathConstant(node: PropertyGet): ValueKind {
            val owner = node.target as? Name ?: reject()
            if (owner.identifier != "Math" || node.property.identifier !in mathConstants) reject()
            return ValueKind.NUMBER
        }

        private fun unary(node: UnaryExpression): ValueKind = when (node.operator) {
            Token.POS, Token.NEG, Token.BITNOT -> {
                requireKind(infer(node.operand), ValueKind.NUMBER)
                ValueKind.NUMBER
            }
            Token.NOT -> {
                requireKind(infer(node.operand), ValueKind.BOOLEAN)
                ValueKind.BOOLEAN
            }
            else -> reject()
        }

        private fun infix(node: InfixExpression): ValueKind = when (node.operator) {
            Token.ADD, Token.SUB, Token.MUL, Token.DIV, Token.MOD,
            Token.BITOR, Token.BITXOR, Token.BITAND, Token.LSH, Token.RSH, Token.URSH -> {
                requireKind(infer(node.left), ValueKind.NUMBER)
                requireKind(infer(node.right), ValueKind.NUMBER)
                ValueKind.NUMBER
            }
            Token.LT, Token.LE, Token.GT, Token.GE -> {
                requireKind(infer(node.left), ValueKind.NUMBER)
                requireKind(infer(node.right), ValueKind.NUMBER)
                ValueKind.BOOLEAN
            }
            Token.EQ, Token.NE, Token.SHEQ, Token.SHNE -> {
                val left = infer(node.left)
                val right = infer(node.right)
                if (left != right || left == ValueKind.UNIT) reject()
                ValueKind.BOOLEAN
            }
            Token.AND, Token.OR -> {
                requireKind(infer(node.left), ValueKind.BOOLEAN)
                requireKind(infer(node.right), ValueKind.BOOLEAN)
                ValueKind.BOOLEAN
            }
            else -> reject()
        }

        private fun validateOutput(output: ObjectLiteral) {
            val seen = mutableSetOf<String>()
            output.elements.forEach { element ->
                val property = element as? ObjectProperty ?: reject()
                if (property.isGetterMethod || property.isSetterMethod || property.isMethod) reject()
                val key = when (val rawKey = property.key) {
                    is Name -> rawKey.identifier
                    is StringLiteral -> rawKey.value
                    else -> reject()
                }
                if (!seen.add(key) || key !in setOf("name", "value", "value_text", "message")) reject()
                when (key) {
                    "name" -> requireBoundedLiteral(property.value, MAX_NAME_CHARS)
                    "value_text" -> requireBoundedLiteral(property.value, MAX_UNIT_CHARS)
                    "message" -> requireBoundedLiteral(property.value, MAX_MESSAGE_CHARS)
                    "value" -> if (infer(property.value) == ValueKind.UNIT) reject()
                }
            }
        }

        private fun requireBoundedLiteral(node: AstNode, maxChars: Int) {
            val literal = node as? StringLiteral ?: reject()
            if (literal.value.length > maxChars) reject()
        }

        private fun requireKind(actual: ValueKind, expected: ValueKind) {
            if (actual != expected) reject()
        }

        private fun reject(capability: String? = null): Nothing {
            val detail = capability?.let { " Unsupported capability: $it." }.orEmpty()
            throw FormulaRejected("Formula failed conservative static validation.$detail")
        }
    }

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
            if (rawValue == Scriptable.NOT_FOUND || rawValue == null) {
                throw FormulaRejected("Formula result is missing a value.")
            }
            if (rawValue is Number && !rawValue.toDouble().isFinite()) {
                throw FormulaRejected("Formula result has a non-finite value.")
            }
            val result = primitiveString(rawValue, MAX_VALUE_CHARS).takeIf { it.isNotBlank() }
                ?: throw FormulaRejected("Formula result has an invalid value.")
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
        return property.takeUnless { it == Scriptable.NOT_FOUND || it == null }?.let { primitiveString(it, maxChars) }
    }

    private fun primitiveString(value: Any, maxChars: Int): String {
        if (value !is String && value !is Number && value !is Boolean && value !is CharSequence) {
            throw FormulaRejected("Formula result contains a non-primitive value.")
        }
        val result = Context.toString(value)
        if (result.length > maxChars) throw FormulaRejected("Formula result text exceeds its local size limit.")
        return result
    }

    private fun sanitizeMessage(message: String): String = message
        .replace(Regex("(?is)<script[^>]*>.*?</script>"), "")
        .replace(Regex("<[^>]*>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()

    private object SandboxContextFactory : ContextFactory() {
        private const val MAX_INSTRUCTIONS = 10_000
        private const val MAX_RUNTIME_NANOS = 250_000_000L
        private val deadlines = ThreadLocal<Long>()
        private val instructions = ThreadLocal<Int>()

        override fun makeContext(): Context = super.makeContext().apply {
            optimizationLevel = -1
            instructionObserverThreshold = 1_000
            setClassShutter(org.mozilla.javascript.ClassShutter { false })
        }

        override fun observeInstructionCount(context: Context, instructionCount: Int) {
            val deadline = deadlines.get() ?: throw FormulaRejected("Formula execution budget was not initialized.")
            val usedInstructions = (instructions.get() ?: 0) + instructionCount
            instructions.set(usedInstructions)
            if (usedInstructions >= MAX_INSTRUCTIONS || java.lang.System.nanoTime() > deadline || Thread.currentThread().isInterrupted) {
                throw FormulaRejected("Formula exceeded its fixed local execution budget.")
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
}
