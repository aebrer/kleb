package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import android.content.Context
import java.io.File

/**
 * The code-level swap point for the decision model: substituting the model
 * means building your own fork — change this factory, the weights pipeline
 * (tools/fetch_weights.py + the pinned constants), and the judgment contract
 * (the CommitPrompt template plus the native single-token candidates and
 * calibrated margin bar in kleb_undo_runtime.cpp). There is no in-app picker by
 * design.
 */
object UndoModelRuntimes {

    fun create(context: Context): UndoModelRuntime = LlamaUndoModelRuntime(
        bridge = JniUndoNativeBridge,
        weightsDir = File(context.filesDir, "models"),
        assetOpener = { name -> context.assets.open(name) },
    )
}