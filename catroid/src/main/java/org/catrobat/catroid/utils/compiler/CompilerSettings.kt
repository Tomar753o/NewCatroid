/*
 * Catroid: An on-device visual programming system for Android devices
 * Copyright (C) 2010-2026 The Catrobat Team
 * (<http://developer.catrobat.org/credits>)
 */
package org.catrobat.catroid.utils.compiler

/** Runtime switches for the experimental bytecode execution path. */
object CompilerSettings {
    /** Default shared-preferences key used by the settings UI. */
    const val BYTE_CODE_EXECUTION_PREFERENCE_KEY = "setting_bytecode_execution_enabled"

    /**
     * Bytecode execution is opt-in.  Keeping the default false is intentional: existing projects
     * and third-party bricks continue to use the established Action tree until this path has been
     * validated by the application.
     */
    @JvmField
    @Volatile
    var bytecodeExecutionEnabled: Boolean = false

    @JvmStatic
    fun isBytecodeExecutionEnabled(): Boolean = bytecodeExecutionEnabled

    @JvmStatic
    fun getBytecodeExecutionEnabled(): Boolean = bytecodeExecutionEnabled

    @JvmStatic
    fun setBytecodeExecutionEnabled(enabled: Boolean) {
        bytecodeExecutionEnabled = enabled
    }
}
