/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 */
package org.catrobat.catroid.utils.compiler

import org.catrobat.catroid.content.Project
import org.catrobat.catroid.content.Script
import org.catrobat.catroid.content.Sprite
import org.catrobat.catroid.content.bricks.Brick
import org.catrobat.catroid.content.bricks.ElseIfBranch
import org.catrobat.catroid.content.bricks.ForeverBrick
import org.catrobat.catroid.content.bricks.IfLogicBeginBrick
import org.catrobat.catroid.content.bricks.IfThenLogicBeginBrick
import org.catrobat.catroid.content.bricks.RepeatBrick
import org.catrobat.catroid.content.bricks.RepeatUntilBrick
import org.catrobat.catroid.formulaeditor.Formula
import org.catrobat.catroid.io.XstreamSerializer
import org.catrobat.catroid.utils.LoopUtil

/**
 * Compiles the structured brick tree of a [Script] into a flat instruction list.
 *
 * Only control bricks whose semantics are implemented by the bytecode VM are flattened.  Every
 * other brick is emitted as a BRICK instruction.  In particular, an unfamiliar CompositeBrick is
 * not recursively discarded: its addActionToSequence method remains the fallback and therefore
 * retains support for all brick types in the project.
 */
class ProjectCompiler {
    private val instructions = mutableListOf<BytecodeInstruction>()
    private var nextLoopId = 0

    /** Compiles [script], including nested if/repeat/forever/repeat-until structures. */
    fun compile(script: Script): CompiledProgram = compile(script, script.brickList)

    /**
     * Compiles an explicit brick list while retaining [script] as the formula/sequence context.
     * This is used by actions which run a nested brick list without creating a new Script object.
     */
    fun compile(script: Script, bricks: List<Brick>?): CompiledProgram {
        instructions.clear()
        nextLoopId = 0

        compileBricks(bricks, script)
        emit(BytecodeInstruction(OpCode.HALT))
        return CompiledProgram(instructions.toList(), script)
    }

    /** Compiles every script belonging to [sprite], retaining the sprite execution context. */
    fun compile(sprite: Sprite): List<CompiledProgram> = sprite.scriptList.orEmpty().mapNotNull { script ->
        script?.let { compile(it).copy(sprite = sprite) }
    }

    /** Compiles all scripts in all scenes of [project]. */
    fun compile(project: Project): List<CompiledProgram> = project.sceneList.orEmpty().flatMap { scene ->
        scene.spriteList.orEmpty().flatMap { sprite -> compile(sprite) }
    }

    /**
     * Deserializes NewCatroid XML with the application's configured XStream and compiles it.
     * A project XML produces one program per script; script and sprite XML are accepted as well.
     */
    fun compileXml(xml: String): List<CompiledProgram> {
        val parsed = XstreamSerializer.getInstance().xstream.fromXML(xml)
        return when (parsed) {
            is Project -> {
                parsed.sceneList.orEmpty().forEach { it.project = parsed }
                compile(parsed)
            }
            is Sprite -> compile(parsed)
            is Script -> listOf(compile(parsed))
            else -> throw IllegalArgumentException(
                "Expected NewCatroid project, sprite, or script XML, got ${parsed?.javaClass?.name}"
            )
        }
    }

    /** Compiles XML which contains exactly one script (or one sprite with one script). */
    fun compileScriptXml(xml: String): CompiledProgram {
        val programs = compileXml(xml)
        require(programs.size == 1) { "Expected exactly one script, got ${programs.size}" }
        return programs.single()
    }

    companion object {
        /** Kotlin-friendly static-style entry point. */
        fun compile(script: Script): CompiledProgram = ProjectCompiler().compile(script)

        /** Java-friendly entry point without a JVM signature clash with the instance method. */
        @JvmStatic
        fun compileScript(script: Script): CompiledProgram = ProjectCompiler().compile(script)

        @JvmStatic
        fun compileScript(script: Script, bricks: List<Brick>?): CompiledProgram =
            ProjectCompiler().compile(script, bricks)
    }

    private fun compileBricks(bricks: List<Brick>?, script: Script) {
        if (bricks == null) return
        for (brick in bricks) {
            if (brick == null || brick.isCommentedOut) continue
            when (brick) {
                is RepeatBrick -> compileRepeat(brick, script)
                is ForeverBrick -> compileForever(brick, script)
                is RepeatUntilBrick -> compileRepeatUntil(brick, script)
                is IfLogicBeginBrick -> compileIfLogic(brick, script)
                is IfThenLogicBeginBrick -> compileIfThen(brick, script)
                else -> emit(BytecodeInstruction(OpCode.BRICK, brick = brick))
            }
        }
    }

    private fun compileRepeat(brick: RepeatBrick, script: Script) {
        val loopId = allocateLoopId()
        val formula = formula(brick, Brick.BrickField.TIMES_TO_REPEAT)
        val delay = loopDelay(brick, script)
        val begin = emit(
            BytecodeInstruction(
                OpCode.LOOP_BEGIN,
                formula = formula,
                loopId = loopId,
                loopType = LoopType.REPEAT,
                loopDelay = delay
            )
        )
        val bodyStart = instructions.size
        compileBricks(brick.nestedBricks, script)
        val end = emit(
            BytecodeInstruction(
                OpCode.LOOP_END,
                loopId = loopId,
                loopType = LoopType.REPEAT,
                loopDelay = delay
            )
        )
        val exit = instructions.size
        patch(
            begin,
            target = exit,
            fallbackTarget = bodyStart
        )
        patch(
            end,
            target = bodyStart,
            fallbackTarget = exit
        )
    }

    private fun compileForever(brick: ForeverBrick, script: Script) {
        val loopId = allocateLoopId()
        val delay = loopDelay(brick, script)
        val begin = emit(
            BytecodeInstruction(
                OpCode.LOOP_BEGIN,
                loopId = loopId,
                loopType = LoopType.FOREVER,
                loopDelay = delay
            )
        )
        val bodyStart = instructions.size
        compileBricks(brick.nestedBricks, script)
        val end = emit(
            BytecodeInstruction(
                OpCode.LOOP_END,
                loopId = loopId,
                loopType = LoopType.FOREVER,
                loopDelay = delay
            )
        )
        val exit = instructions.size
        patch(begin, target = exit, fallbackTarget = bodyStart)
        patch(end, target = bodyStart, fallbackTarget = exit)
    }

    private fun compileRepeatUntil(brick: RepeatUntilBrick, script: Script) {
        val loopId = allocateLoopId()
        val formula = formula(brick, Brick.BrickField.REPEAT_UNTIL_CONDITION)
        val delay = loopDelay(brick, script)
        val begin = emit(
            BytecodeInstruction(
                OpCode.LOOP_BEGIN,
                formula = formula,
                loopId = loopId,
                loopType = LoopType.REPEAT_UNTIL,
                loopDelay = delay
            )
        )

        /*
         * The condition is checked at the top of every iteration and again at LOOP_END.  Keeping
         * the top check as an instruction also makes the back edge explicit in a disassembly.
         */
        val topCheck = emit(
            BytecodeInstruction(
                OpCode.BRANCH_UNTIL,
                formula = formula,
                loopId = loopId,
                loopType = LoopType.REPEAT_UNTIL
            )
        )
        compileBricks(brick.nestedBricks, script)
        val end = emit(
            BytecodeInstruction(
                OpCode.LOOP_END,
                loopId = loopId,
                loopType = LoopType.REPEAT_UNTIL,
                loopDelay = delay
            )
        )
        val exit = instructions.size
        patch(begin, target = exit, fallbackTarget = topCheck)
        patch(
            topCheck,
            target = exit,
            fallbackTarget = topCheck + 1,
            errorTarget = exit
        )
        patch(end, target = topCheck, fallbackTarget = exit)
    }

    private fun compileIfLogic(brick: IfLogicBeginBrick, script: Script) {
        val conditions = mutableListOf<Formula?>()
        val branches = mutableListOf<List<Brick>?>()

        conditions += formula(brick, Brick.BrickField.IF_CONDITION)
        branches += brick.nestedBricks

        val elseIfBranches: List<ElseIfBranch> = brick.elseIfBranches
        for (branch in elseIfBranches) {
            conditions += branch.condition
            branches += branch.branchBricks
        }
        compileIfChain(conditions, branches, brick.secondaryNestedBricks, script)
    }

    private fun compileIfThen(brick: IfThenLogicBeginBrick, script: Script) {
        compileIfChain(
            listOf(formula(brick, Brick.BrickField.IF_CONDITION)),
            listOf(brick.nestedBricks),
            null,
            script
        )
    }

    /**
     * Emits a chain of BRANCH_IF instructions.  A true branch runs its body and then jumps over
     * all remaining branches; a false branch falls through to the next condition.  An
     * interpretation error skips the complete if/else-if/else construct, matching IfLogicAction.
     */
    private fun compileIfChain(
        conditions: List<Formula?>,
        branches: List<List<Brick>?>,
        elseBricks: List<Brick>?,
        script: Script
    ) {
        data class BranchTargets(
            val branch: Int,
            val thenStart: Int,
            val thenJump: Int,
            val falseTarget: Int
        )

        val targets = mutableListOf<BranchTargets>()
        for (index in conditions.indices) {
            val branch = emit(BytecodeInstruction(OpCode.BRANCH_IF, formula = conditions[index]))
            val thenStart = instructions.size
            compileBricks(branches.getOrNull(index), script)
            val thenJump = emit(BytecodeInstruction(OpCode.JUMP))
            val falseTarget = instructions.size
            targets += BranchTargets(branch, thenStart, thenJump, falseTarget)
        }

        compileBricks(elseBricks, script)
        val end = instructions.size
        for (branchTargets in targets) {
            patch(
                branchTargets.branch,
                target = branchTargets.thenStart,
                fallbackTarget = branchTargets.falseTarget,
                errorTarget = end
            )
            patch(branchTargets.thenJump, target = end)
        }
    }

    private fun formula(brick: Brick, field: Brick.BrickField): Formula? = try {
        (brick as org.catrobat.catroid.content.bricks.FormulaBrick)
            .getFormulaWithBrickField(field)
    } catch (_: Exception) {
        null
    }

    private fun loopDelay(brick: Brick, script: Script): Boolean = try {
        LoopUtil.checkLoopBrickForLoopDelay(brick as org.catrobat.catroid.content.bricks.CompositeBrick, script)
    } catch (_: Exception) {
        false
    }

    private fun allocateLoopId(): Int = nextLoopId++

    private fun emit(instruction: BytecodeInstruction): Int {
        instructions += instruction
        return instructions.lastIndex
    }

    private fun patch(
        index: Int,
        target: Int? = null,
        fallbackTarget: Int? = null,
        errorTarget: Int? = null
    ) {
        val old = instructions[index]
        instructions[index] = old.copy(
            target = target ?: old.target,
            fallbackTarget = fallbackTarget ?: old.fallbackTarget,
            errorTarget = errorTarget ?: old.errorTarget
        )
    }
}
