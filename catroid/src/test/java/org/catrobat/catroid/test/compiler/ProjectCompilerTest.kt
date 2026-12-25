/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 */
package org.catrobat.catroid.test.compiler

import org.catrobat.catroid.content.Project
import org.catrobat.catroid.content.Scene
import org.catrobat.catroid.content.Sprite
import org.catrobat.catroid.content.StartScript
import org.catrobat.catroid.content.bricks.ChangeVariableBrick
import org.catrobat.catroid.content.bricks.ForeverBrick
import org.catrobat.catroid.content.bricks.IfLogicBeginBrick
import org.catrobat.catroid.content.bricks.RepeatBrick
import org.catrobat.catroid.content.bricks.RepeatUntilBrick
import org.catrobat.catroid.formulaeditor.Formula
import org.catrobat.catroid.formulaeditor.UserVariable
import org.catrobat.catroid.io.XstreamSerializer
import org.catrobat.catroid.utils.compiler.CompilerSettings
import org.catrobat.catroid.utils.compiler.OpCode
import org.catrobat.catroid.utils.compiler.ProjectCompiler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProjectCompilerTest {
    private var previousSetting = false

    @Before
    fun rememberSetting() {
        previousSetting = CompilerSettings.bytecodeExecutionEnabled
        CompilerSettings.bytecodeExecutionEnabled = false
    }

    @After
    fun restoreSetting() {
        CompilerSettings.bytecodeExecutionEnabled = previousSetting
    }

    @Test
    fun bytecodeExecutionIsOptIn() {
        assertFalse(CompilerSettings.isBytecodeExecutionEnabled())
        CompilerSettings.setBytecodeExecutionEnabled(true)
        assertTrue(CompilerSettings.getBytecodeExecutionEnabled())
    }

    @Test
    fun compilesNestedControlBricksAndDisassemblesThem() {
        val script = StartScript()
        val variable = UserVariable("x")
        val ifBrick = IfLogicBeginBrick(Formula(1)).apply {
            addBrickToIfBranch(ChangeVariableBrick(Formula(1.0), variable))
            addBrickToElseBranch(ChangeVariableBrick(Formula(2.0), variable))
        }
        script.addBrick(RepeatBrick(Formula(2)).apply { addBrick(ifBrick) })
        script.addBrick(RepeatUntilBrick(Formula(0)).apply {
            addBrick(ChangeVariableBrick(Formula(1.0), variable))
        })
        script.addBrick(ForeverBrick().apply {
            addBrick(ChangeVariableBrick(Formula(1.0), variable))
        })

        val program = ProjectCompiler().compile(script)
        val opcodes = program.instructions.map { it.opcode }

        assertEquals(OpCode.LOOP_BEGIN, opcodes.first())
        assertEquals(OpCode.HALT, opcodes.last())
        assertTrue(opcodes.contains(OpCode.BRANCH_IF))
        assertTrue(opcodes.contains(OpCode.BRANCH_UNTIL))
        assertTrue(opcodes.contains(OpCode.BRICK))
        assertEquals(3, opcodes.count { it == OpCode.LOOP_BEGIN })
        assertTrue(program.disassemble().contains("LOOP_BEGIN"))
        assertTrue(program.disassemble().contains("target"))
    }

    @Test
    fun explicitBrickListSkipsCommentedBricks() {
        val script = StartScript()
        val variable = UserVariable("x")
        val visible = ChangeVariableBrick(Formula(1.0), variable)
        val commented = ChangeVariableBrick(Formula(2.0), variable).apply {
            isCommentedOut = true
        }

        val program = ProjectCompiler().compile(script, listOf(visible, commented))

        assertEquals(2, program.instructions.size)
        assertSame(visible, program.instructions[0].brick)
        assertEquals(OpCode.HALT, program.instructions[1].opcode)
        assertSame(script, program.script)
    }

    @Test
    fun projectCompilationRetainsSpriteContext() {
        val project = Project()
        val scene = Scene("scene", project)
        val sprite = Sprite("sprite")
        val script = StartScript()
        script.addBrick(ChangeVariableBrick(Formula(1.0), UserVariable("x")))
        sprite.addScript(script)
        scene.spriteList.add(sprite)
        project.sceneList.add(scene)

        val programs = ProjectCompiler().compile(project)

        assertEquals(1, programs.size)
        assertSame(sprite, programs.single().sprite)
        assertSame(script, programs.single().script)
    }

    @Test
    fun scriptXmlCanBeCompiled() {
        val script = StartScript()
        script.addBrick(RepeatBrick(Formula(1)).apply {
            addBrick(ChangeVariableBrick(Formula(1.0), UserVariable("x")))
        })
        val xml = XstreamSerializer.getInstance().xstream.toXML(script)

        val program = ProjectCompiler().compileScriptXml(xml)

        assertTrue(program.instructions.any { it.opcode == OpCode.LOOP_BEGIN })
        assertEquals(OpCode.HALT, program.instructions.last().opcode)
    }
}
