/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 */
package org.catrobat.catroid.content.actions

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Action
import org.catrobat.catroid.ProjectManager
import org.catrobat.catroid.content.Scope
import org.catrobat.catroid.content.Sprite
import org.catrobat.catroid.content.StartScript
import org.catrobat.catroid.formulaeditor.Formula
import org.catrobat.catroid.utils.LoopUtil
import org.catrobat.catroid.utils.compiler.BytecodeInstruction
import org.catrobat.catroid.utils.compiler.CompiledProgram
import org.catrobat.catroid.utils.compiler.LoopType
import org.catrobat.catroid.utils.compiler.OpCode
import org.catrobat.catroid.utils.compiler.ProjectCompiler

/**
 * Executes a [CompiledProgram] as one libGDX Action.
 *
 * A BRICK instruction owns a small ScriptSequenceAction.  The sequence is created lazily and is
 * restarted after it completes, so repeating a loop does not recreate Actions or lose their state.
 * The sequence must receive the actor both before and after brick.addActionToSequence: several
 * NewCatroid bricks add more than one Action, and libGDX's ParallelAction only propagates an actor
 * to children which are present at the time setActor is called.
 */
class BytecodeVmAction @JvmOverloads constructor(
    val program: CompiledProgram,
    val sprite: Sprite,
    val sequence: ScriptSequenceAction? = null
) : Action() {

    constructor(sprite: Sprite, sequence: ScriptSequenceAction, program: CompiledProgram) :
        this(program, sprite, sequence)

    constructor(sprite: Sprite, sequence: ScriptSequenceAction) :
        this(ProjectCompiler().compile(sequence.script), sprite, sequence)

    var programCounter: Int = 0
        private set

    val pc: Int
        get() = programCounter

    val isFinished: Boolean
        get() = finished

    private val brickSequences = mutableMapOf<Int, ScriptSequenceAction>()
    private val loopStates = mutableMapOf<Int, LoopState>()
    private var finished = false
    private var fallbackActor: Actor? = null

    private val scope: Scope by lazy(LazyThreadSafetyMode.NONE) {
        Scope(ProjectManager.getInstance()?.currentProject, sprite, sequence)
    }

    override fun act(delta: Float): Boolean {
        if (finished) return true
        if (program.instructions.isEmpty()) {
            finished = true
            return true
        }

        when (prepareFrame(delta)) {
            null, StepResult.CONTINUE -> Unit
            StepResult.YIELD -> return false
            StepResult.FINISH -> {
                finished = true
                return true
            }
        }

        var steps = 0
        var executedBrick = false
        while (programCounter in program.instructions.indices) {
            // A malformed program must not be able to spin forever inside one frame.  Normal
            // compiled loops yield at LOOP_END, well before reaching this guard.
            if (++steps > MAX_STEPS_PER_FRAME) return false

            val index = programCounter
            val instruction = program.instructions[index]
            if (executedBrick && instruction.opcode in OPENING_INSTRUCTIONS) {
                // A newly opened loop/branch is the next child action.  SequenceAction gives it
                // the next frame rather than invoking it immediately after its sibling finishes.
                return false
            }
            when (instruction.opcode) {
                OpCode.HALT -> {
                    finished = true
                    return true
                }

                OpCode.BRICK -> {
                    // SequenceAction advances to its next child on the following frame.  Do not
                    // collapse two BRICK instructions into one frame while executing a program.
                    if (executedBrick) return false
                    if (!executeBrick(index, instruction, delta)) return false
                    executedBrick = true
                    programCounter++
                }

                OpCode.JUMP -> {
                    programCounter = targetOr(instruction.target, index + 1)
                    if (programCounter !in program.instructions.indices) {
                        finished = true
                        return true
                    }
                }

                OpCode.BRANCH_IF -> {
                    val condition = evaluateIf(instruction.formula)
                    val requestedTarget = when {
                        condition == null -> instruction.errorTarget.takeIf { it >= 0 }
                            ?: instruction.fallbackTarget
                        condition -> instruction.target
                        else -> instruction.fallbackTarget
                    }
                    programCounter = targetOr(requestedTarget, index + 1)
                    if (programCounter !in program.instructions.indices) {
                        finished = true
                        return true
                    }
                    if (!executedBrick && branchFinishedWithoutBody(instruction, condition, requestedTarget)) {
                        // An empty branch (or an interpretation error) completes the IfLogicAction
                        // now.  Its parent sequence advances on the next frame unless the exit
                        // leads directly into an enclosing loop boundary.
                        when (exitResult(programCounter)) {
                            StepResult.FINISH -> {
                                finished = true
                                return true
                            }
                            StepResult.YIELD -> return false
                            StepResult.CONTINUE -> Unit
                        }
                    }
                }

                OpCode.BRANCH_UNTIL -> {
                    val condition = evaluateUntil(instruction.formula)
                    val state = loopStates[instruction.loopId]
                    // A condition is evaluated on every classic RepeatUntilAction delegate call.
                    // A true value only exits immediately while the loop is being initialized;
                    // during an already running body it is used again after the body completes.
                    val exit = condition == null ||
                        (condition == true && state?.awaitingIterationStart != false)
                    if (exit) {
                        if (state != null) {
                            when (exitLoop(state)) {
                                StepResult.FINISH -> {
                                    finished = true
                                    return true
                                }
                                StepResult.YIELD -> return false
                                StepResult.CONTINUE -> Unit
                            }
                        } else {
                            programCounter = targetOr(instruction.target, index + 1)
                            if (!executedBrick) {
                                when (exitResult(programCounter)) {
                                    StepResult.FINISH -> {
                                        finished = true
                                        return true
                                    }
                                    StepResult.YIELD -> return false
                                    StepResult.CONTINUE -> Unit
                                }
                            }
                        }
                    } else {
                        if (state?.awaitingIterationStart == true) {
                            initializeIteration(state, delta)
                        }
                        programCounter = targetOr(instruction.fallbackTarget, index + 1)
                    }
                    if (programCounter !in program.instructions.indices) {
                        finished = true
                        return true
                    }
                }

                OpCode.LOOP_BEGIN -> when (beginLoop(index, instruction, executedBrick, delta)) {
                    StepResult.FINISH -> {
                        finished = true
                        return true
                    }
                    StepResult.YIELD -> return false
                    StepResult.CONTINUE -> Unit
                }

                OpCode.LOOP_END -> {
                    when (endLoop(index, instruction)) {
                        StepResult.FINISH -> {
                            finished = true
                            return true
                        }
                        StepResult.YIELD -> return false
                        StepResult.CONTINUE -> Unit
                    }
                }
            }
        }

        finished = true
        return true
    }

    override fun restart() {
        super.restart()
        programCounter = 0
        finished = false
        loopStates.clear()
        brickSequences.values.forEach { it.restart() }
    }

    override fun setActor(actor: Actor?) {
        super.setActor(actor)
        if (actor == null) {
            brickSequences.values.forEach { it.setActor(null) }
        } else {
            fallbackActor = null
            brickSequences.values.forEach { it.setActor(actor) }
        }
    }

    private fun executeBrick(index: Int, instruction: BytecodeInstruction, delta: Float): Boolean {
        val brick = instruction.brick ?: return true
        if (brick.isCommentedOut) return true

        val brickSequence = brickSequences.getOrPut(index) {
            createBrickSequence(instruction)
        }
        val done = brickSequence.act(delta)
        if (done) {
            // Keep the sequence and its Actions for the next iteration, but reset both the
            // SequenceAction index and all child Actions.
            brickSequence.restart()
        }
        return done
    }

    private fun createBrickSequence(instruction: BytecodeInstruction): ScriptSequenceAction {
        // A hand-built CompiledProgram may not carry its source Script.  An empty StartScript is
        // sufficient for fallback bricks which only need a sequence owner; compiled programs always
        // use their real script here.
        val script = sequence?.script ?: program.script ?: StartScript()
        val brickSequence = ScriptSequenceAction(script)
        val executionActor = executionActor()
        brickSequence.setActor(executionActor)
        instruction.brick?.addActionToSequence(sprite, brickSequence)
        // Also propagate after adding children.  This covers custom SequenceAction implementations
        // and bricks which replace their child list while being constructed.
        brickSequence.setActor(executionActor)
        return brickSequence
    }

    private fun executionActor(): Actor {
        getActor()?.let { return it }
        sprite.look?.let { return it }
        if (fallbackActor == null) fallbackActor = Actor()
        return fallbackActor!!
    }

    private fun beginLoop(
        index: Int,
        instruction: BytecodeInstruction,
        executedBrick: Boolean,
        delta: Float
    ): StepResult {
        val type = instruction.loopType
            ?: if (instruction.formula == null) LoopType.FOREVER else LoopType.REPEAT
        val hasTopCheck = type == LoopType.REPEAT_UNTIL &&
            program.instructions.getOrNull(index + 1)?.let {
                it.opcode == OpCode.BRANCH_UNTIL && it.loopId == instruction.loopId
            } == true
        val exitTarget = targetOr(instruction.target, index + 1)
        val endIndex = (index + 1 until program.instructions.size).firstOrNull {
            val candidate = program.instructions[it]
            candidate.opcode == OpCode.LOOP_END && candidate.loopId == instruction.loopId
        } ?: (exitTarget - 1).coerceAtLeast(index)
        val state = LoopState(
            id = instruction.loopId,
            type = type,
            formula = instruction.formula,
            exitTarget = exitTarget,
            bodyTarget = targetOr(instruction.fallbackTarget, index + 1),
            beginIndex = index,
            endIndex = endIndex,
            conditionTarget = if (hasTopCheck) index + 1 else -1,
            loopDelay = instruction.loopDelay,
            awaitingIterationStart = type == LoopType.REPEAT_UNTIL
        )
        loopStates[state.id] = state

        when (type) {
            LoopType.REPEAT -> {
                state.repeatCount = interpretRepeatCount(state.formula)
                if (state.repeatCount <= 0) {
                    removeLoop(state)
                    programCounter = state.exitTarget
                    return if (executedBrick) StepResult.CONTINUE else exitResult(state.exitTarget)
                }
                initializeIteration(state, delta)
            }

            LoopType.FOREVER -> {
                state.repeatCount = -1
                initializeIteration(state, delta)
            }

            LoopType.REPEAT_UNTIL -> {
                /*
                 * The compiler emits a BRANCH_UNTIL immediately after LOOP_BEGIN. If a client
                 * supplies a hand-written program without that instruction, perform the top check
                 * here as well. The branch performs it for compiled programs.
                 */
                if (!hasTopCheck) {
                    val condition = evaluateUntil(state.formula)
                    if (condition == null || condition) {
                        removeLoop(state)
                        programCounter = state.exitTarget
                        return if (executedBrick) StepResult.CONTINUE else exitResult(state.exitTarget)
                    }
                    initializeIteration(state, delta)
                }
            }
        }
        programCounter = state.bodyTarget
        return StepResult.CONTINUE
    }

    private fun branchFinishedWithoutBody(
        instruction: BytecodeInstruction,
        condition: Boolean?,
        requestedTarget: Int
    ): Boolean {
        if (condition == null) return true
        if (!condition) return requestedTarget == instruction.errorTarget

        // The compiler emits a JUMP immediately after every then branch.  If that is the first
        // instruction, the branch contained no executable bricks.
        return program.instructions.getOrNull(requestedTarget)?.opcode == OpCode.JUMP
    }

    /**
     * Determines what happens when an empty construct or a nested loop finishes.
     *
     * A parent sequence yields before its next sibling, but an enclosing loop delegates to its
     * body in the same call.  Consequently a jump to an enclosing LOOP_END is a CONTINUE, while a
     * jump to another brick/branch is a YIELD.  Jumps are followed because an if/else then-branch
     * ends with a jump over the else branch.
     */
    private fun exitResult(target: Int): StepResult {
        var next = target
        val visited = mutableSetOf<Int>()
        while (next in program.instructions.indices &&
            program.instructions[next].opcode == OpCode.JUMP && visited.add(next)
        ) {
            next = targetOr(program.instructions[next].target, next + 1)
        }
        if (next !in program.instructions.indices) return StepResult.FINISH
        return when {
            next == program.instructions.lastIndex &&
                program.instructions[next].opcode == OpCode.HALT -> StepResult.FINISH
            program.instructions[next].opcode == OpCode.LOOP_END -> StepResult.CONTINUE
            else -> StepResult.YIELD
        }
    }

    /** Returns FINISH only when the loop exits directly into HALT or past the program. */
    private fun endLoop(index: Int, instruction: BytecodeInstruction): StepResult {
        val state = loopStates[instruction.loopId]
            ?: run {
                // Be liberal with hand-written instruction lists: an orphaned LOOP_END is a
                // back edge, but still yields so a malformed cycle cannot block a frame.
                programCounter = targetOr(instruction.target, index + 1)
                return if (programCounter !in program.instructions.indices) StepResult.FINISH
                else StepResult.YIELD
            }

        // RepeatAction increments currentTime on every delegate call, including calls which only
        // advance a multi-frame body. The delay is therefore measured from iteration start, not
        // from the end of the body.
        if (shouldDelay(state) && state.currentTime < LOOP_DELAY) return StepResult.YIELD

        var exit = false
        when (state.type) {
            LoopType.REPEAT -> {
                state.executedCount++
                exit = state.executedCount >= state.repeatCount
            }
            LoopType.FOREVER -> {
                state.executedCount++
            }
            LoopType.REPEAT_UNTIL -> {
                state.executedCount++
                val condition = evaluateUntil(state.formula)
                exit = condition == null || condition
            }
        }

        if (exit) {
            return exitLoop(state)
        }

        // The next classic delegate call initializes a new iteration before advancing its body.
        state.awaitingIterationStart = true
        programCounter = state.bodyTarget
        return StepResult.YIELD
    }

    /** Exit a loop and discard any nested loops which were still active in its body. */
    private fun exitLoop(state: LoopState): StepResult {
        removeLoop(state)
        programCounter = state.exitTarget
        if (programCounter !in program.instructions.indices) return StepResult.FINISH
        return exitResult(programCounter)
    }

    private fun removeLoop(state: LoopState) {
        val nestedIds = loopStates.values.filter {
            it.beginIndex > state.beginIndex && it.beginIndex < state.endIndex
        }.map { it.id }
        loopStates.remove(state.id)
        nestedIds.forEach { loopStates.remove(it) }
    }

    private fun initializeIteration(state: LoopState, delta: Float) {
        state.currentTime = delta
        state.awaitingIterationStart = false
    }

    /**
     * Performs the part of each active loop delegate which happens before its body action.
     * States are visited outermost first, matching nested Action delegation. In particular, an
     * interpretation error in an outer until condition must prevent inner conditions from running.
     */
    private fun prepareFrame(delta: Float): StepResult? {
        if (programCounter !in program.instructions.indices) return null
        val activeStates = loopStates.values.filter {
            programCounter >= it.bodyTarget && programCounter < it.exitTarget
        }.toList()

        for (state in activeStates) {
            if (loopStates[state.id] !== state) continue
            if (programCounter < state.bodyTarget || programCounter >= state.exitTarget) continue

            if (state.awaitingIterationStart) {
                when (state.type) {
                    LoopType.REPEAT, LoopType.FOREVER -> initializeIteration(state, delta)
                    LoopType.REPEAT_UNTIL -> {
                        // The compiled top-check instruction evaluates this condition and performs
                        // initialization if the condition is false.
                        if (programCounter == state.conditionTarget) continue
                        val condition = evaluateUntil(state.formula)
                        if (condition == null || condition) return exitLoop(state)
                        initializeIteration(state, delta)
                    }
                }
            } else {
                if (state.type == LoopType.REPEAT_UNTIL) {
                    // During a running body classic ignores a true top-check result, but an error
                    // still terminates the loop immediately.
                    if (evaluateUntil(state.formula) == null) return exitLoop(state)
                }
                state.currentTime += delta
            }
        }
        return null
    }

    private fun shouldDelay(state: LoopState): Boolean =
        state.loopDelay && !isAnyStitchRunning()

    private fun isAnyStitchRunning(): Boolean = try {
        LoopUtil.isAnyStitchRunning()
    } catch (_: Exception) {
        false
    } catch (_: LinkageError) {
        // Stitch support is optional in local JVM tests and in stripped runtime images.
        false
    }

    private fun interpretRepeatCount(formula: Formula?): Int {
        if (formula == null) return 0
        return try {
            formula.interpretDouble(scope).toInt().coerceAtLeast(0)
        } catch (_: Exception) {
            0
        }
    }

    private fun evaluateIf(formula: Formula?): Boolean? {
        if (formula == null) return null
        return try {
            formula.interpretDouble(scope).toInt() != 0
        } catch (_: Exception) {
            null
        }
    }

    private fun evaluateUntil(formula: Formula?): Boolean? {
        if (formula == null) return null
        return try {
            formula.interpretDouble(scope) != 0.0
        } catch (_: Exception) {
            null
        }
    }

    private fun targetOr(target: Int, default: Int): Int {
        val candidate = if (target >= 0) target else default
        return if (candidate >= 0) candidate else program.instructions.size
    }

    private enum class StepResult {
        CONTINUE,
        YIELD,
        FINISH
    }

    private data class LoopState(
        val id: Int,
        val type: LoopType,
        val formula: Formula?,
        val exitTarget: Int,
        val bodyTarget: Int,
        val beginIndex: Int,
        val endIndex: Int,
        val conditionTarget: Int,
        val loopDelay: Boolean,
        var repeatCount: Int = 0,
        var executedCount: Int = 0,
        var currentTime: Float = 0f,
        var awaitingIterationStart: Boolean = false
    )

    companion object {
        private const val LOOP_DELAY = 0.02f
        private const val MAX_STEPS_PER_FRAME = 10_000
        private val OPENING_INSTRUCTIONS = setOf(
            OpCode.LOOP_BEGIN,
            OpCode.BRANCH_IF,
            OpCode.BRANCH_UNTIL
        )
    }
}
