package com.example.piliplus

import android.os.Bundle
import android.os.Process
import androidx.test.platform.app.InstrumentationRegistry

// A normal connected run also reports OK, so identify the actual phase and process explicitly.
internal fun reportRestartPhase(key: String, phase: String?) {
    if (phase == null) return
    require(phase == "write" || phase == "read")
    InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
        putString("${key}_phase", phase)
        putString("${key}_pid", Process.myPid().toString())
    })
}
