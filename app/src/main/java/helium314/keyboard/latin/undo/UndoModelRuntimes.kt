package helium314.keyboard.latin.undo

/*
    SPDX-License-Identifier: GPL-3.0-only
*/

import android.content.Context
import java.io.File

/**
 * The code-level swap point for the decision model (issues 4/9): substituting
 * the model means building your own fork — change this factory, the weights
 * pipeline (tools/fetch_weights.py + the pinned constants), and the prompt
 * (CommitPrompt). There is no in-app picker by design; the model file is a
 * swappable unit at the code level.
 */
object UndoModelRuntimes {

    fun create(context: Context): UndoModelRuntime = LlamaUndoModelRuntime(
        bridge = JniUndoNativeBridge,
        weightsDir = File(context.filesDir, "models"),
        assetOpener = { name -> context.assets.open(name) },
    )
}