/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package org.catrobat.catroid.utils.compiler

import org.catrobat.catroid.content.Script
import org.catrobat.catroid.content.Sprite
import org.catrobat.catroid.content.bricks.Brick
import org.catrobat.catroid.formulaeditor.Formula

/**
 * Instructions understood by [org.catrobat.catroid.content.actions.BytecodeVmAction].
 *
 * The instruction list is deliberately made of small, immutable values.  A brick is kept in a
 * BRICK instruction instead of being converted to an Action while compiling.  This is important:
 * Actions are stateful and a compiled program can be run again (for example, by restarting a
 * script thread).
 */
enum class OpCode {
    BRICK,
    JUMP,
    BRANCH_IF,
    BRANCH_UNTIL,
    LOOP_BEGIN,
    LOOP_END,
    HALT
}

/* Aliases make the model convenient for clients which use the more common spellings. */
typealias Opcode = OpCode
typealias BytecodeOpcode = OpCode

/** The kind of structured loop represented by LOOP_BEGIN/LOOP_END. */
enum class LoopType {
    REPEAT,
    FOREVER,
    REPEAT_UNTIL
}

/**
 * A single bytecode instruction.
 *
 * target/fallbackTarget/errorTarget are absolute instruction indexes.  -1 means "not present".
 * For BRANCH_IF, target is used for true, fallbackTarget for false and errorTarget for an
 * interpretation error.  For BRANCH_UNTIL, target is used for true (or an error), and
 * fallbackTarget for false.  LOOP_BEGIN uses target as its exit and fallbackTarget as its body;
 * LOOP_END uses target as its back edge and fallbackTarget as its exit.
 */
data class BytecodeInstruction(
    val opcode: OpCode,
    val brick: Brick? = null,
    val formula: Formula? = null,
    val target: Int = -1,
    val fallbackTarget: Int = -1,
    val errorTarget: Int = -1,
    val loopId: Int = -1,
    val loopType: LoopType? = null,
    val loopDelay: Boolean = false
) {
    /** Java/Kotlin clients often call the enum property opCode rather than opcode. */
    val opCode: OpCode
        get() = opcode

    /** Condition is an alias for formula, useful when reading a disassembly client. */
    val condition: Formula?
        get() = formula

    /** The payload associated with the instruction, when it has one. */
    val operand: Any?
        get() = brick ?: formula
}

typealias Instruction = BytecodeInstruction

/**
 * Immutable-in-spirit representation of a compiled script.
 *
 * The script is retained as context for fallback bricks and for clients which want to associate a
 * program with its source script.  It is nullable to keep the instruction model useful in small
 * standalone tests and tools.
 */
data class CompiledProgram(
    val instructions: List<BytecodeInstruction>,
    val script: Script? = null,
    /** Sprite context when the program was compiled as part of a sprite or project. */
    val sprite: Sprite? = null
) {
    val code: List<BytecodeInstruction>
        get() = instructions

    val size: Int
        get() = instructions.size

    fun isEmpty(): Boolean = instructions.isEmpty()

    /**
     * Returns a human-readable listing with absolute instruction indexes and jump targets.
     * Formula and brick names are included only as diagnostic information; disassembly never
     * interprets a formula or creates an Action.
     */
    fun disassemble(): String {
        if (instructions.isEmpty()) return "<empty>"

        return instructions.mapIndexed { index, instruction ->
            val operands = buildString {
                instruction.brick?.let { append(" brick=").append(it.javaClass.simpleName) }
                instruction.formula?.let { append(" formula=").append(it.toString()) }
                if (instruction.loopId >= 0) {
                    append(" loop=").append(instruction.loopId)
                    instruction.loopType?.let { append('(').append(it.name).append(')') }
                }
                if (instruction.loopDelay) append(" delay=true")
                when (instruction.opcode) {
                    OpCode.JUMP -> appendTarget(" target", instruction.target)
                    OpCode.BRANCH_IF -> {
                        appendTarget(" true", instruction.target)
                        appendTarget(" false", instruction.fallbackTarget)
                        appendTarget(" error", instruction.errorTarget)
                    }
                    OpCode.BRANCH_UNTIL -> {
                        appendTarget(" exit", instruction.target)
                        appendTarget(" next", instruction.fallbackTarget)
                    }
                    OpCode.LOOP_BEGIN -> {
                        appendTarget(" exit", instruction.target)
                        appendTarget(" body", instruction.fallbackTarget)
                    }
                    OpCode.LOOP_END -> {
                        appendTarget(" back", instruction.target)
                        appendTarget(" exit", instruction.fallbackTarget)
                    }
                    else -> Unit
                }
            }
            "${index.toString().padStart(4)}: ${instruction.opcode.name}$operands"
        }.joinToString(separator = "\n")
    }

    private fun StringBuilder.appendTarget(label: String, target: Int) {
        append(' ').append(label).append('=').append(target)
    }
}

/**
 * Namespace for clients which prefer Bytecode.BRICK over OpCode.BRICK.
 * The actual enum remains top-level so it is also straightforward to use from Java.
 */
object Bytecode {
    @JvmField val BRICK: OpCode = OpCode.BRICK
    @JvmField val JUMP: OpCode = OpCode.JUMP
    @JvmField val BRANCH_IF: OpCode = OpCode.BRANCH_IF
    @JvmField val BRANCH_UNTIL: OpCode = OpCode.BRANCH_UNTIL
    @JvmField val LOOP_BEGIN: OpCode = OpCode.LOOP_BEGIN
    @JvmField val LOOP_END: OpCode = OpCode.LOOP_END
    @JvmField val HALT: OpCode = OpCode.HALT
}
