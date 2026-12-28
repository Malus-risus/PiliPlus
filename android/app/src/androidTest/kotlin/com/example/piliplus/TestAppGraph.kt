package com.example.piliplus

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

internal fun awaitTestAppGraph(): AppGraph = runBlocking {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
    withTimeout(30_000) { app.graph.filterNotNull().first() }
}
