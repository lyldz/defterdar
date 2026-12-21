package com.example.defterdar.ui

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CycleRefreshLifecycleTest {
    @Test
    fun cycleChecksStopInBackgroundAndResumeWhenStarted() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            var checks = 0
            val job = backgroundScope.launch {
                repeatCycleCheckWhileStarted(owner.lifecycle) { checks++ }
            }
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            runCurrent()
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(1, checks)

            owner.lifecycle.currentState = Lifecycle.State.CREATED
            runCurrent()
            advanceTimeBy(180_000)
            runCurrent()
            assertEquals(1, checks)

            owner.lifecycle.currentState = Lifecycle.State.STARTED
            runCurrent()
            advanceTimeBy(60_000)
            runCurrent()
            assertEquals(2, checks)
            job.cancel()
            runCurrent()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
