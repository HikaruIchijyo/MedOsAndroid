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
import org.mozilla.javascript.ast.DoLoop
import org.mozilla.javascript.ast.EmptyStatement
import org.mozilla.javascript.ast.ExpressionStatement
import org.mozilla.javascript.ast.ForLoop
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
import org.mozilla.javascript.ast.UpdateExpression
import org.mozilla.javascript.ast.VariableDeclaration
import org.mozilla.javascript.ast.VariableInitializer
import org.mozilla.javascript.ast.WhileLoop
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
        val normalized = normalizeFormula(formula)
        validateNormalized(normalized, inputs)
        return SandboxContextFactory.call { context ->
            val scope = context.initSafeStandardObjects()
            val output = context.newArray(scope, 0) as? NativeArray
                ?: throw FormulaRejected(
                    "The local formula output channel could not be initialized.",
                    FormulaFailureReason.RUNTIME,
                )
            hardenRuntime(scope, output)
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

    private fun normalizeFormula(formula: String): String =
        calcOutputReinit.replace(formula, ";")

    /**
     * Retains only Math from Rhino's standard global surface. Literals still need their hidden
     * standard prototypes, so every standard prototype is emptied and sealed before its public
     * constructor is removed. calc_output receives its one engine-owned push function as an own,
     * immutable property after Array.prototype has been stripped.
     */
    private fun hardenRuntime(scope: ScriptableObject, output: NativeArray) {
        val globalIds = scope.allIds
        val math = ScriptableObject.getProperty(scope, "Math")
        val parseFloatFn = ScriptableObject.getProperty(scope, "parseFloat")
        val parseIntFn = ScriptableObject.getProperty(scope, "parseInt")
        val numberFn = ScriptableObject.getProperty(scope, "Number")
        val stringFn = ScriptableObject.getProperty(scope, "String")
        val isNaNFn = ScriptableObject.getProperty(scope, "isNaN")
        val isFiniteFn = ScriptableObject.getProperty(scope, "isFinite")
        val outputPush = ScriptableObject.getProperty(output, "push")
        if (outputPush == Scriptable.NOT_FOUND) {
            throw FormulaRejected(
                "The local formula output channel could not be initialized.",
                FormulaFailureReason.RUNTIME,
            )
        }

        val numberPrototype = (numberFn as? Scriptable)
            ?.let { ScriptableObject.getProperty(it, "prototype") as? ScriptableObject }
        val stringPrototype = (ScriptableObject.getProperty(scope, "String") as? Scriptable)
            ?.let { ScriptableObject.getProperty(it, "prototype") as? ScriptableObject }
        val booleanPrototype = (ScriptableObject.getProperty(scope, "Boolean") as? Scriptable)
            ?.let { ScriptableObject.getProperty(it, "prototype") as? ScriptableObject }
        val allowedPrototypeMethods = mapOf(
            numberPrototype to setOf("toFixed", "toPrecision", "toExponential", "toString", "valueOf"),
            stringPrototype to setOf("toString", "valueOf"),
            booleanPrototype to setOf("toString", "valueOf"),
        ).filterKeys { it != null }.mapKeys { it.key!! }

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
            val allowed = allowedPrototypeMethods[prototype].orEmpty()
            val preserved = allowed.associateWith { id -> ScriptableObject.getProperty(prototype, id) }
                .filterValues { it != Scriptable.NOT_FOUND }
            prototype.allIds.forEach { id -> deleteProperty(prototype, id) }
            preserved.forEach { (id, value) ->
                ScriptableObject.putProperty(prototype, id, value)
            }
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
        if (parseFloatFn != Scriptable.NOT_FOUND) {
            ScriptableObject.putProperty(scope, "parseFloat", parseFloatFn)
        }
        if (parseIntFn != Scriptable.NOT_FOUND) {
            ScriptableObject.putProperty(scope, "parseInt", parseIntFn)
        }
        if (numberFn != Scriptable.NOT_FOUND) {
            ScriptableObject.putProperty(scope, "Number", numberFn)
        }
        if (isNaNFn != Scriptable.NOT_FOUND) {
            ScriptableObject.putProperty(scope, "isNaN", isNaNFn)
        }
        if (isFiniteFn != Scriptable.NOT_FOUND) {
            ScriptableObject.putProperty(scope, "isFinite", isFiniteFn)
        }
        if (stringFn != Scriptable.NOT_FOUND) {
            ScriptableObject.putProperty(scope, "String", stringFn)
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
        validateNormalized(normalizeFormula(formula), inputs)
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
            if (!name.matches(Regex("[A-Za-z_$][A-Za-z0-9_$]*"))) {
                throw FormulaRejected("Formula has an invalid local input name.", FormulaFailureReason.STATIC_VALIDATION)
            }
            if (!value.isFinite()) {
                throw FormulaRejected("One or more local inputs are not finite numbers.", FormulaFailureReason.INVALID_INPUT)
            }
        }
        StaticFormulaValidator(inputs.keys).validate(formula)
    }

    /**
     * Conservative capability/type validator. Runtime hardening stays in place as defense in depth,
     * but unsupported formulas are rejected before Rhino can allocate mutable intermediate strings.
     */
    private class StaticFormulaValidator(private val inputNames: Set<String>) {
        private companion object {
            const val MAX_AST_NODES = 4_096
            const val MAX_AST_DEPTH = 256
            const val MAX_LOOP_ITERATIONS = 5_000
        }

        private enum class ValueKind { NUMBER, BOOLEAN, STRING, UNIT }

        private data class LoopBound(val counter: String, val direction: Int, val limit: Double)

        private val symbols = inputNames.associateWith { ValueKind.NUMBER }.toMutableMap()
        private val constants = mutableMapOf<String, Double>()
        private val mathFunctions = setOf(
            "abs", "acos", "asin", "atan", "atan2", "cbrt", "ceil", "cos", "exp", "floor", "log",
            "log10", "log2", "max", "min", "pow", "round", "sign", "sin", "sqrt", "tan", "trunc",
        )
        private val mathConstants = setOf("E", "LN2", "LN10", "LOG2E", "LOG10E", "PI", "SQRT1_2", "SQRT2")
        private var inferenceVisits = 0
        private var inferenceDepth = 0
        private var loopDepth = 0

        private inline fun <T> withLoopScope(block: () -> T): T {
            if (loopDepth > 0) reject("nested loop")
            loopDepth++
            return try {
                block()
            } finally {
                loopDepth--
            }
        }

        fun validate(source: String) {
            try {
                val root = Parser().parse(source, "bundled-mdcalc-formula", 1)
                enforceAstBounds(root)
                checkContainer(root)
            } catch (error: FormulaRejected) {
                java.lang.System.err.println("DEBUG StaticFormulaValidator.validate caught FormulaRejected: reason=${error.reason} message='${error.message}'")
                if (error.reason == FormulaFailureReason.EXECUTION_BUDGET) throw error
                val newMsg = error.message?.takeIf { it.isNotBlank() }
                    ?: "Formula uses unsupported local operations; static validation rejected this formula."
                java.lang.System.err.println("DEBUG StaticFormulaValidator.validate rethrowing: reason=UNSUPPORTED_OPERATION message='$newMsg'")
                throw FormulaRejected(
                    newMsg,
                    FormulaFailureReason.UNSUPPORTED_OPERATION,
                    error,
                )
            } catch (error: StackOverflowError) {
                java.lang.System.err.println("DEBUG StaticFormulaValidator.validate caught StackOverflowError")
                throw FormulaRejected(
                    "Formula uses unsupported local operations; static validation rejected this formula. [StackOverflowError]",
                    FormulaFailureReason.UNSUPPORTED_OPERATION,
                    error,
                )
            } catch (error: OutOfMemoryError) {
                java.lang.System.err.println("DEBUG StaticFormulaValidator.validate caught OutOfMemoryError")
                throw FormulaRejected(
                    "Formula uses unsupported local operations; static validation rejected this formula. [OutOfMemoryError]",
                    FormulaFailureReason.UNSUPPORTED_OPERATION,
                    error,
                )
            } catch (error: Throwable) {
                java.lang.System.err.println("DEBUG StaticFormulaValidator.validate caught Throwable: ${error.javaClass.name} message='${error.message}'")
                var cause: Throwable? = error
                while (cause != null) {
                    if (cause is FormulaRejected) {
                        if (cause.reason == FormulaFailureReason.EXECUTION_BUDGET) throw cause
                        val newMsg = cause.message?.takeIf { it.isNotBlank() }
                            ?: "Formula uses unsupported local operations; static validation rejected this formula."
                        java.lang.System.err.println("DEBUG StaticFormulaValidator.validate rethrowing from cause: reason=UNSUPPORTED_OPERATION message='$newMsg'")
                        throw FormulaRejected(
                            newMsg,
                            FormulaFailureReason.UNSUPPORTED_OPERATION,
                            cause,
                        )
                    }
                    cause = cause.cause
                }
                val detail = error.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
                val newMsg = "Formula uses unsupported local operations; static validation rejected this formula. [${error.javaClass.simpleName}$detail]"
                java.lang.System.err.println("DEBUG StaticFormulaValidator.validate rethrowing unexpected: reason=UNSUPPORTED_OPERATION message='$newMsg'")
                throw FormulaRejected(
                    newMsg,
                    FormulaFailureReason.UNSUPPORTED_OPERATION,
                    error,
                )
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
                is ForLoop -> {
                    add(node.initializer)
                    add(node.condition)
                    add(node.increment)
                    add(node.body)
                }
                is WhileLoop -> {
                    add(node.condition)
                    add(node.body)
                }
                is DoLoop -> {
                    add(node.body)
                    add(node.condition)
                }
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
                is UpdateExpression -> add(node.operand)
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
                checkStatement(child as? AstNode ?: reject())
            }
        }

        private fun checkStatement(node: AstNode) {
            when (node) {
                is ForLoop -> {
                    if (loopDepth > 0) reject("nested loop")
                    checkForLoop(node)
                }
                is WhileLoop -> {
                    if (loopDepth > 0) reject("nested loop")
                    checkWhileLoop(node)
                }
                is DoLoop -> {
                    if (loopDepth > 0) reject("nested loop")
                    checkDoLoop(node)
                }
                is AstRoot, is Block, is Scope -> checkContainer(node)
                is EmptyStatement -> Unit
                is VariableDeclaration -> node.variables.forEach { variable ->
                    val target = variable.target as? Name ?: reject()
                    if (target.identifier in setOf("Math", "calc_output")) reject()
                    val initializer = variable.initializer
                    if (target.identifier in symbols) {
                        if (target.identifier !in inputNames) reject()
                        val init = initializer ?: reject()
                        val kind = infer(init)
                        if (kind != symbols[target.identifier] || kind == ValueKind.UNIT) reject()
                        recordConstant(target.identifier, init)
                    } else if (initializer == null) {
                        symbols[target.identifier] = ValueKind.UNIT
                        constants.remove(target.identifier)
                    } else {
                        val kind = infer(initializer)
                        if (kind == ValueKind.UNIT) reject()
                        if (kind == ValueKind.STRING && containsStringConcat(initializer)) reject("string growth")
                        symbols[target.identifier] = kind
                        recordConstant(target.identifier, initializer)
                    }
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

        private fun checkForLoop(node: ForLoop) {
            withLoopScope {
                val (counter, start) = when (val initializer = node.initializer) {
                    is VariableDeclaration -> {
                        checkStatement(initializer)
                        val variable = initializer.variables.singleOrNull() ?: reject("loop initializer")
                        val name = (variable.target as? Name)?.identifier ?: reject("loop initializer")
                        val value = numericConstant(variable.initializer) ?: reject("unbounded loop")
                        name to value
                    }
                    is ExpressionStatement -> {
                        checkStatement(initializer)
                        val assignment = initializer.expression as? Assignment ?: reject("loop initializer")
                        if (assignment.operator != Token.ASSIGN) reject("unbounded loop")
                        val name = (assignment.left as? Name)?.identifier ?: reject("loop initializer")
                        val value = numericConstant(assignment.right) ?: reject("unbounded loop")
                        name to value
                    }
                    else -> reject("loop initializer")
                }
                val bound = loopBound(node.condition, counter) ?: reject("unbounded loop")
                val step = stepOf(node.increment, counter) ?: reject("unbounded loop")
                requireBoundedLoop(start, bound, step)
                requireKind(infer(node.condition), ValueKind.BOOLEAN)
                infer(node.increment)
                checkStatement(node.body)
                constants.remove(counter)
                Unit
            }
        }

        private fun checkWhileLoop(node: WhileLoop) {
            withLoopScope {
                rejectInfiniteCondition(node.condition)
                val bound = loopBound(node.condition, null) ?: reject("unbounded loop")
                val counter = bound.counter
                if (counter in inputNames) reject("unbounded loop")
                val start = constants[counter] ?: reject("unbounded loop")
                val step = findLoopStep(node.body, counter) ?: reject("unbounded loop")
                requireBoundedLoop(start, bound, step)
                requireKind(infer(node.condition), ValueKind.BOOLEAN)
                checkStatement(node.body)
                constants.remove(counter)
                Unit
            }
        }

        private fun checkDoLoop(node: DoLoop) {
            withLoopScope {
                rejectInfiniteCondition(node.condition)
                val bound = loopBound(node.condition, null) ?: reject("unbounded loop")
                val counter = bound.counter
                if (counter in inputNames) reject("unbounded loop")
                val start = constants[counter] ?: reject("unbounded loop")
                val step = findLoopStep(node.body, counter) ?: reject("unbounded loop")
                requireBoundedLoop(start, bound, step)
                checkStatement(node.body)
                requireKind(infer(node.condition), ValueKind.BOOLEAN)
                constants.remove(counter)
                Unit
            }
        }

        private fun rejectInfiniteCondition(condition: AstNode?) {
            if (condition is KeywordLiteral && condition.type == Token.TRUE) {
                throw FormulaRejected(
                    "Formula exceeded its fixed local execution budget.",
                    FormulaFailureReason.EXECUTION_BUDGET,
                )
            }
        }

        private fun loopBound(condition: AstNode?, expectedCounter: String? = null): LoopBound? {
            val comparison = condition as? InfixExpression ?: return null
            val direction = when (comparison.operator) {
                Token.LT, Token.LE -> 1
                Token.GT, Token.GE -> -1
                else -> return null
            }
            val counter = when (val left = comparison.left) {
                is Name -> left.identifier
                is ParenthesizedExpression -> (left.expression as? Name)?.identifier ?: return null
                else -> return null
            }
            if (expectedCounter != null && counter != expectedCounter) return null
            val limit = numericConstant(comparison.right) ?: return null
            return LoopBound(counter, direction, limit)
        }

        private fun numericConstant(node: AstNode?): Double? = when (node) {
            is NumberLiteral -> node.number.takeIf { it.isFinite() }
            is ParenthesizedExpression -> numericConstant(node.expression)
            is UnaryExpression -> when (node.operator) {
                Token.POS -> numericConstant(node.operand)
                Token.NEG -> numericConstant(node.operand)?.let { -it }?.takeIf { it.isFinite() }
                else -> null
            }
            else -> null
        }

        private fun stepOf(expression: AstNode?, counter: String): Double? {
            return when (expression) {
                is UpdateExpression -> {
                    val name = expression.operand as? Name ?: return null
                    if (name.identifier != counter) return null
                    when (expression.operator) {
                        Token.INC -> 1.0
                        Token.DEC -> -1.0
                        else -> null
                    }
                }
                is Assignment -> {
                    val name = expression.left as? Name ?: return null
                    if (name.identifier != counter) return null
                    val amount = numericConstant(expression.right) ?: return null
                    when (expression.operator) {
                        Token.ASSIGN_ADD -> amount
                        Token.ASSIGN_SUB -> -amount
                        else -> null
                    }
                }
                else -> null
            }
        }

        private fun findLoopStep(node: AstNode?, counter: String): Double? {
            when (node) {
                is AstRoot, is Block, is Scope -> for (child in node) {
                    findLoopStep(child as? AstNode, counter)?.let { return it }
                }
                is ExpressionStatement -> return stepOf(node.expression, counter)
            }
            return null
        }

        private fun requireBoundedLoop(start: Double, bound: LoopBound, step: Double) {
            if (!start.isFinite() || !bound.limit.isFinite() || !step.isFinite() || step == 0.0) {
                reject("unbounded loop")
            }
            val stepDirection = if (step > 0) 1 else -1
            if (stepDirection != bound.direction) reject("unbounded loop")
            val distance = if (bound.direction > 0) bound.limit - start else start - bound.limit
            val iterations = Math.ceil(Math.abs(distance) / Math.abs(step))
            if (!iterations.isFinite() || iterations > MAX_LOOP_ITERATIONS) reject("unbounded loop")
        }

        private fun recordConstant(name: String, initializer: AstNode) {
            numericConstant(initializer)?.let { constants[name] = it } ?: constants.remove(name)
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
            is StringLiteral -> ValueKind.STRING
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
            is UpdateExpression -> update(node)
            is InfixExpression -> infix(node)
            else -> reject()
        }

        private fun update(node: UpdateExpression): ValueKind {
            val target = node.operand as? Name ?: reject()
            requireKind(symbols[target.identifier] ?: reject(), ValueKind.NUMBER)
            val delta = when (node.operator) {
                Token.INC -> 1.0
                Token.DEC -> -1.0
                else -> reject()
            }
            constants[target.identifier]?.let { current ->
                val next = current + delta
                constants[target.identifier] = next.takeIf { it.isFinite() } ?: reject()
            }
            return ValueKind.NUMBER
        }

        private fun assignment(node: Assignment): ValueKind {
            val target = node.left as? Name ?: reject()
            val previous = symbols[target.identifier] ?: reject()
            if (target.identifier in setOf("Math", "calc_output")) reject()
            val next = infer(node.right)
            return when (node.operator) {
                Token.ASSIGN -> {
                    if (next == ValueKind.UNIT) reject()
                    if (next == ValueKind.STRING && containsStringConcat(node.right)) reject("string growth")
                    if (previous == ValueKind.UNIT) {
                        symbols[target.identifier] = next
                    } else if (previous != next) {
                        reject()
                    }
                    recordConstant(target.identifier, node.right)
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

        private fun call(node: FunctionCall): ValueKind = when (val target = node.target) {
            is PropertyGet -> {
                val property = target.property.identifier
                when {
                    target.target is Name && (target.target as Name).identifier == "Math" && property in mathFunctions -> {
                        node.arguments.forEach { requireKind(infer(it), ValueKind.NUMBER) }
                        ValueKind.NUMBER
                    }
                    target.target is Name && (target.target as Name).identifier == "calc_output" && property == "push" -> {
                        if (node.arguments.size != 1) reject()
                        validateOutput(node.arguments.single() as? ObjectLiteral ?: reject())
                        ValueKind.UNIT
                    }
                    property in numberStringMethods -> {
                        requireKind(infer(target.target), ValueKind.NUMBER)
                        if (property == "toString") {
                            if (node.arguments.isNotEmpty()) reject()
                        } else {
                            if (node.arguments.size > 1) reject()
                            node.arguments.forEach { requireKind(infer(it), ValueKind.NUMBER) }
                        }
                        ValueKind.STRING
                    }
                    else -> reject()
                }
            }
            is Name -> when (target.identifier) {
                "parseFloat", "Number" -> {
                    if (node.arguments.size != 1) reject()
                    requireKind(infer(node.arguments.single()), ValueKind.NUMBER)
                    ValueKind.NUMBER
                }
                "parseInt" -> {
                    if (node.arguments.isEmpty() || node.arguments.size > 2) reject()
                    node.arguments.forEach { requireKind(infer(it), ValueKind.NUMBER) }
                    ValueKind.NUMBER
                }
                "isNaN", "isFinite" -> {
                    if (node.arguments.size != 1) reject()
                    requireKind(infer(node.arguments.single()), ValueKind.NUMBER)
                    ValueKind.BOOLEAN
                }
                "String" -> {
                    if (node.arguments.size != 1) reject()
                    val kind = infer(node.arguments.single())
                    if (kind != ValueKind.NUMBER && kind != ValueKind.BOOLEAN && kind != ValueKind.STRING) reject()
                    ValueKind.STRING
                }
                else -> reject()
            }
            else -> reject()
        }

        private val numberStringMethods = setOf("toFixed", "toPrecision", "toString")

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
            Token.ADD -> {
                val left = infer(node.left)
                val right = infer(node.right)
                if (left == ValueKind.NUMBER && right == ValueKind.NUMBER) {
                    ValueKind.NUMBER
                } else if (
                    (left == ValueKind.STRING || left == ValueKind.NUMBER) &&
                    (right == ValueKind.STRING || right == ValueKind.NUMBER) &&
                    (left == ValueKind.STRING || right == ValueKind.STRING)
                ) {
                    ValueKind.STRING
                } else reject()
            }
            Token.SUB, Token.MUL, Token.DIV, Token.MOD,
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
                    "value_text" -> requireBoundedString(property.value, MAX_UNIT_CHARS)
                    "message" -> requireBoundedString(property.value, MAX_MESSAGE_CHARS)
                    "value" -> {
                        val kind = infer(property.value)
                        if (kind == ValueKind.STRING) {
                            if (containsStringConcat(property.value)) reject("string growth")
                            requireBoundedString(property.value, MAX_VALUE_CHARS)
                        } else {
                            requireKind(kind, ValueKind.NUMBER)
                        }
                    }
                }
            }
        }

        private fun requireBoundedLiteral(node: AstNode, maxChars: Int) {
            val literal = node as? StringLiteral ?: reject()
            if (literal.value.length > maxChars) reject()
        }

        private fun requireBoundedString(node: AstNode, maxChars: Int) {
            val literal = node as? StringLiteral
            if (literal != null) {
                if (literal.value.length > maxChars) reject()
                return
            }
            val kind = infer(node)
            if (kind != ValueKind.STRING && kind != ValueKind.NUMBER) reject()
        }

        private fun isStringVarReference(node: AstNode): Boolean = when (node) {
            is Name -> symbols[node.identifier] == ValueKind.STRING
            is ParenthesizedExpression -> isStringVarReference(node.expression)
            else -> false
        }

        private fun containsStringConcat(node: AstNode): Boolean = when (node) {
            is InfixExpression -> if (node.operator == Token.ADD) {
                val leftStringy = node.left is StringLiteral || isStringVarReference(node.left) || containsStringConcat(node.left)
                val rightStringy = node.right is StringLiteral || isStringVarReference(node.right) || containsStringConcat(node.right)
                leftStringy || rightStringy
            } else {
                containsStringConcat(node.left) || containsStringConcat(node.right)
            }
            is ParenthesizedExpression -> containsStringConcat(node.expression)
            is ConditionalExpression ->
                containsStringConcat(node.testExpression) ||
                    containsStringConcat(node.trueExpression) ||
                    containsStringConcat(node.falseExpression)
            else -> false
        }

        private fun requireKind(actual: ValueKind, expected: ValueKind) {
            if (actual != expected) reject()
        }

        private fun reject(capability: String? = null): Nothing {
            val detail = capability?.let { " Unsupported capability: $it." }.orEmpty()
            val msg = "Formula uses unsupported local operations; static validation rejected this formula.$detail"
            java.lang.System.err.println("DEBUG StaticFormulaValidator.reject: capability='$capability' msg='$msg'")
            throw FormulaRejected(
                msg,
                FormulaFailureReason.UNSUPPORTED_OPERATION,
            )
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

    private fun sanitizeMessage(message: String): String =
        CalculatorText.toReadableText(message)?.replace('\n', ' ').orEmpty()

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
}
