/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 */
package org.catrobat.catroid.test.compiler

import org.catrobat.catroid.utils.compiler.LunoScriptCompiler
import org.catrobat.catroid.utils.compiler.OpCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LunoScriptCompilerTest {
    @Test
    fun compilesSourceIntoAnExecutableBrickProgram() {
        val program = LunoScriptCompiler().compile("var x = 1; x = x + 2;")

        assertEquals(2, program.instructions.size)
        assertEquals(OpCode.BRICK, program.instructions[0].opcode)
        assertEquals(OpCode.HALT, program.instructions[1].opcode)
        assertTrue(program.disassemble().contains("LunoProgramBrick"))
    }

    @Test
    fun createsARegularScriptForEitherExecutionPath() {
        val script = LunoScriptCompiler().createScript("var x = 1;")

        assertEquals(1, script.brickList.size)
        assertEquals("LunoProgramBrick", script.brickList.single().javaClass.simpleName)
    }
}
