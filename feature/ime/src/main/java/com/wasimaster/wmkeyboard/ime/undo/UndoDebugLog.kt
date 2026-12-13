package com.wasimaster.wmkeyboard.ime.undo

/*
    SPDX-License-Identifier: MIT
*/

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * KLEB-DEBUG-LOG: the persistent swap-evidence log.
 *
 * Every swap commit, tracked swap, boundary state and verdict is appended,
 * line by line and flushed per line, to `filesDir/kleb-undo.log` so evidence
 * survives logcat rotation and process death. Debug builds only: release
 * builds write nothing and pay nothing.
 *
 * Removal: everything that writes here is marked `KLEB-DEBUG-LOG` inline.
 * Delete the call sites' log calls, this object, and the init hook in
 * [UndoBoot.onImeStart]; nothing else depends on it. Drew, 2026-12-12:
 * accumulate data on device, forever, debug builds only.
 */
object UndoDebugLog {

    private const val FILE_NAME = "kleb-undo.log"

    @Volatile
    private var file: File? = null

    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(context: Context) {
        // Debug builds only: the installed APK's debuggable flag, no build
        // config needed. Release processes never open the file.
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        file = File(context.filesDir, FILE_NAME)
    }

    fun log(tag: String, msg: String) {
        Log.i(tag, msg)
        val f = file ?: return
        synchronized(f) {
            runCatching { f.appendText(stamp.format(Date()) + " " + msg + "\n") }
        }
    }
}