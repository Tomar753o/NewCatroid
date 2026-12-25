/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 */
package org.catrobat.catroid.test.compiler

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.actions.SequenceAction
import org.catrobat.catroid.ProjectManager
import org.catrobat.catroid.content.Project
import org.catrobat.catroid.content.Scene
import org.catrobat.catroid.content.Scope
import org.catrobat.catroid.content.Sprite
import org.catrobat.catroid.content.StartScript
import org.catrobat.catroid.content.actions.BytecodeVmAction
import org.catrobat.catroid.content.actions.ScriptSequenceAction
import org.catrobat.catroid.content.actions.SpawnThreadAction
import org.catrobat.catroid.content.actions.TrackedThreadAction
import org.catrobat.catroid.content.bricks.ChangeVariableBrick
import org.catrobat.catroid.content.bricks.ChangeXByNBrick
import org.catrobat.catroid.content.bricks.IfLogicBeginBrick
import org.catrobat.catroid.content.bricks.RepeatBrick
import org.catrobat.catroid.content.bricks.RepeatUntilBrick
import org.catrobat.catroid.content.bricks.SetVariableBrick
import org.catrobat.catroid.content.bricks.WaitBrick
import org.catrobat.catroid.formulaeditor.Formula
import org.catrobat.catroid.formulaeditor.FormulaElement
import org.catrobat.catroid.formulaeditor.InterpretationException
import org.catrobat.catroid.formulaeditor.Operators
import org.catrobat.catroid.formulaeditor.UserVariable
import org.catrobat.catroid.test.MockUtil
import org.catrobat.catroid.utils.ActionThreadRegistry
import org.catrobat.catroid.utils.compiler.CompilerSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class BytecodeVmActionTest {
    private lateinit var project: Project
    private lateinit var sprite: Sprite
    private lateinit var script: StartScript
    private lateinit var variable: UserVariable
    private var previousSetting = false

    @Before
    fun setUp() {
        previousSetting = CompilerSettings.bytecodeExecutionEnabled
        MockUtil.mockContextForProject()
        project = Project()
        val scene = Scene("scene", project)
        project.sceneList.add(scene)
        sprite = Sprite("testSprite")
        scene.addSprite(sprite)
        sprite.removeAllScripts()
        script = StartScript()
        sprite.addScript(script)
        variable = UserVariable("x", 0.0)
        project.addUserVariable(variable)
        ProjectManager.getInstance().currentProject = project
        ProjectManager.getInstance().currentSprite = sprite
        CompilerSettings.bytecodeExecutionEnabled = true
    }

    @After
    fun tearDown() {
        ActionThreadRegistry.clear()
        CompilerSettings.bytecodeExecutionEnabled = previousSetting
    }

    @Test
    fun repeatExecutesTheBodyTheRequestedNumberOfTimes() {
        script.addBrick(RepeatBrick(Formula(3)).apply {
            addBrick(ChangeVariableBrick(Formula(1.0), variable))
        })

        assertTrue(runToCompletion())
        assertEquals(3.0, variable.value as Double, 0.0)
    }

    @Test
    fun ifElseAndInterpretationErrorFollowClassicSemantics() {
        script.addBrick(IfLogicBeginBrick(Formula(0)).apply {
            addBrickToIfBranch(SetVariableBrick(Formula(1.0), variable))
            addBrickToElseBranch(SetVariableBrick(Formula(2.0), variable))
        })
        assertTrue(runToCompletion())
        assertEquals(2.0, variable.value as Double, 0.0)

        val secondSprite = Sprite("secondSprite")
        project.sceneList[0].addSprite(secondSprite)
        secondSprite.removeAllScripts()
        val secondScript = StartScript()
        secondSprite.addScript(secondScript)
        secondScript.addBrick(IfLogicBeginBrick(FailingFormula()).apply {
            addBrickToIfBranch(SetVariableBrick(Formula(1.0), variable))
            addBrickToElseBranch(SetVariableBrick(Formula(2.0), variable))
        })
        secondScript.addBrick(SetVariableBrick(Formula(5.0), variable))
        ProjectManager.getInstance().currentSprite = secondSprite
        CompilerSettings.bytecodeExecutionEnabled = true

        assertTrue(runToCompletion(secondSprite, secondScript))
        assertEquals(5.0, variable.value as Double, 0.0)
    }

    @Test
    fun repeatUntilChecksBeforeAndAfterEachIteration() {
        script.addBrick(RepeatUntilBrick(atLeast(variable, 3)).apply {
            addBrick(ChangeVariableBrick(Formula(1.0), variable))
        })

        assertTrue(runToCompletion())
        assertEquals(3.0, variable.value as Double, 0.0)
    }

    @Test
    fun restartResetsTheVmAndItsBrickSequences() {
        script.addBrick(RepeatBrick(Formula(2)).apply {
            addBrick(ChangeVariableBrick(Formula(1.0), variable))
        })
        val sequence = createSequence(script)

        assertTrue(runToCompletion(sequence))
        assertEquals(2.0, variable.value as Double, 0.0)
        sequence.restart()
        assertTrue(runToCompletion(sequence))
        assertEquals(4.0, variable.value as Double, 0.0)
    }

    @Test
    fun scriptRunUsesBytecodeOnlyWhenEnabled() {
        script.addBrick(SetVariableBrick(Formula(1.0), variable))
        CompilerSettings.bytecodeExecutionEnabled = false
        val classic = createSequence(script)
        assertFalse(classic.actions.any { it is BytecodeVmAction })

        CompilerSettings.bytecodeExecutionEnabled = true
        val bytecode = createSequence(script)
        assertTrue(bytecode.actions.any { it is BytecodeVmAction })
    }

    @Test
    fun emptyIfDoesNotConsumeAnExtraFrame() {
        script.addBrick(IfLogicBeginBrick(Formula(1)))

        assertTrue(runToCompletion(createSequence(script), maxFrames = 1))
    }

    @Test
    fun nestedRepeatDoesNotAddSchedulerFramesBetweenIterations() {
        script.addBrick(RepeatBrick(Formula(2)).apply {
            addBrick(RepeatBrick(Formula(3)).apply {
                addBrick(ChangeVariableBrick(Formula(1.0), variable))
            })
        })

        assertTrue(runToCompletion(createSequence(script), maxFrames = 6))
        assertEquals(6.0, variable.value as Double, 0.0)
    }

    @Test
    fun emptyIfAtLoopBoundaryDoesNotAddSchedulerFrames() {
        script.addBrick(RepeatBrick(Formula(2)).apply {
            addBrick(IfLogicBeginBrick(Formula(1)))
        })

        assertTrue(runToCompletion(createSequence(script), maxFrames = 2))
    }

    @Test
    fun repeatUntilConditionErrorDuringWaitStopsTheBody() {
        script.addBrick(RepeatUntilBrick(FailSecondFormula()).apply {
            addBrick(WaitBrick(Formula(0.05)))
        })
        script.addBrick(SetVariableBrick(Formula(5.0), variable))

        assertTrue(runToCompletion(createSequence(script), maxFrames = 3))
        assertEquals(5.0, variable.value as Double, 0.0)
    }

    @Test
    fun loopDelayIncludesTimeSpentInTheBody() {
        script.addBrick(RepeatBrick(Formula(2)).apply {
            addBrick(ChangeXByNBrick(Formula(1.0)))
            addBrick(ChangeVariableBrick(Formula(1.0), variable))
        })

        assertTrue(runToCompletion(createSequence(script), maxFrames = 4))
        assertEquals(2.0, variable.value as Double, 0.0)
    }

    @Test
    fun spawnThreadHonorsBytecodeSettingInBothDirections() {
        assertEquals(1.0, runSpawnedThread(false), 0.0)
        assertEquals(1.0, runSpawnedThread(true), 0.0)
    }

    private fun runSpawnedThread(bytecodeEnabled: Boolean): Double {
        CompilerSettings.bytecodeExecutionEnabled = bytecodeEnabled
        variable.value = 0.0
        ActionThreadRegistry.clear()

        val threadScript = StartScript()
        val actor = Actor()
        val action = SpawnThreadAction().apply {
            scope = Scope(project, sprite, ScriptSequenceAction(threadScript))
            threadBricks = listOf(ChangeVariableBrick(Formula(1.0), variable))
            script = threadScript
            setActor(actor)
        }

        assertTrue(action.act(0f))
        val trackedThread = actor.actions.single() as TrackedThreadAction
        repeat(100) {
            if (trackedThread.act(0.016f)) return variable.value as Double
        }
        fail("Spawned thread did not finish")
        return variable.value as Double
    }

    private fun createSequence(script: StartScript): ScriptSequenceAction {
        val sequence = sprite.createSequenceAction(script) as ScriptSequenceAction
        sequence.setActor(sprite.look)
        return sequence
    }

    private fun runToCompletion(
        targetSprite: Sprite = sprite,
        targetScript: StartScript = script
    ): Boolean {
        val sequence = if (targetSprite === sprite && targetScript === script) {
            createSequence(targetScript)
        } else {
            (targetSprite.createSequenceAction(targetScript) as ScriptSequenceAction).apply {
                setActor(targetSprite.look)
            }
        }
        return runToCompletion(sequence)
    }

    private fun runToCompletion(sequence: SequenceAction, maxFrames: Int = 100): Boolean {
        var finished = false
        repeat(maxFrames) {
            finished = sequence.act(0.016f)
            if (finished) return true
        }
        return finished
    }

    private class FailingFormula : Formula(0) {
        override fun interpretDouble(scope: Scope?): Double =
            throw InterpretationException("expected test failure")
    }

    private class FailSecondFormula : Formula(0) {
        private var calls = 0

        override fun interpretDouble(scope: Scope?): Double {
            calls++
            if (calls == 1) return 0.0
            throw InterpretationException("second evaluation failed")
        }
    }

    private companion object {
        fun atLeast(variable: UserVariable, value: Int): Formula {
            val result = Formula(1)
            result.root = FormulaElement(
                FormulaElement.ElementType.OPERATOR,
                Operators.GREATER_OR_EQUAL.name,
                null,
                FormulaElement(
                    FormulaElement.ElementType.USER_VARIABLE,
                    variable.name,
                    null
                ),
                FormulaElement(FormulaElement.ElementType.NUMBER, value.toString(), null)
            )
            return result
        }
    }
}
