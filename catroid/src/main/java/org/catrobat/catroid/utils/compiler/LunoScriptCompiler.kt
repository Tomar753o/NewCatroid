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

import com.badlogic.gdx.scenes.scene2d.Action
import org.catrobat.catroid.ProjectManager
import org.catrobat.catroid.content.Scope
import org.catrobat.catroid.content.Script
import org.catrobat.catroid.content.Sprite
import org.catrobat.catroid.content.StartScript
import org.catrobat.catroid.content.actions.ScriptSequenceAction
import org.catrobat.catroid.content.bricks.BrickBaseType
import org.catrobat.catroid.utils.lunoscript.BreakSignal
import org.catrobat.catroid.utils.lunoscript.ContinueSignal
import org.catrobat.catroid.utils.lunoscript.Interpreter
import org.catrobat.catroid.utils.lunoscript.Lexer
import org.catrobat.catroid.utils.lunoscript.LunoException
import org.catrobat.catroid.utils.lunoscript.Parser
import org.catrobat.catroid.utils.lunoscript.ProgramNode
import org.catrobat.catroid.utils.lunoscript.ReturnSignal

/**
 * Compiles LunoScript source into the bytecode program model.
 *
 * LunoScript already has a complete parser and interpreter.  This compiler deliberately reuses
 * those components: it parses once, retains the resulting AST in a compiled brick, and lets the
 * bytecode VM execute that brick as one atomic instruction.  Consequently Luno's native functions,
 * classes, closures, and runtime error behavior stay in one implementation instead of being
 * partially reimplemented by the brick VM.
 */
class LunoScriptCompiler {
    fun compile(source: String): CompiledProgram = compile(source, StartScript())

    fun compile(source: String, script: Script): CompiledProgram {
        val program = parse(source)
        val instructions = listOf(
            BytecodeInstruction(OpCode.BRICK, brick = LunoProgramBrick(program)),
            BytecodeInstruction(OpCode.HALT)
        )
        return CompiledProgram(instructions, script)
    }

    /** Creates a regular script which can be run through either execution path. */
    fun createScript(source: String): StartScript {
        val script = StartScript()
        script.addBrick(LunoProgramBrick(parse(source)))
        return script
    }

    private fun parse(source: String): ProgramNode = Parser(Lexer(source).scanTokens()).parse()

    companion object {
        @JvmStatic
        fun compileSource(source: String): CompiledProgram = LunoScriptCompiler().compile(source)
    }
}

/** A non-visual brick used only as the bytecode boundary for a compiled Luno AST. */
private class LunoProgramBrick(
    private val program: ProgramNode
) : BrickBaseType() {
    override fun getViewResource(): Int = 0

    override fun addActionToSequence(sprite: Sprite, sequence: ScriptSequenceAction) {
        val scope = Scope(ProjectManager.getInstance()?.currentProject, sprite, sequence)
        sequence.addAction(LunoProgramAction(program, scope))
    }
}

/** Executes a parsed Luno program synchronously as one bytecode brick action. */
private class LunoProgramAction(
    private val program: ProgramNode,
    private val scope: Scope?
) : Action() {
    private var interpreter: Interpreter? = null

    override fun act(delta: Float): Boolean {
        if (interpreter == null) {
            interpreter = Interpreter(null, scope)
        }
        try {
            interpreter!!.interpret(program)
        } catch (error: LunoException) {
            System.err.println("Compiled LunoScript failed: ${error.message}")
        } catch (_: ReturnSignal) {
            System.err.println("Compiled LunoScript contains a return outside a function")
        } catch (_: BreakSignal) {
            System.err.println("Compiled LunoScript contains a break outside a loop")
        } catch (_: ContinueSignal) {
            System.err.println("Compiled LunoScript contains a continue outside a loop")
        }
        return true
    }

    override fun restart() {
        interpreter = null
        super.restart()
    }

}
