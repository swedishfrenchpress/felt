package com.swedishfrenchpress.felt.App

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WorkManager's side of the background look for a waiting payment's block:
 * one look at a time, under one name, five minutes on and only with a
 * network. What a look does is covered by the JVM tests (`PaymentWatchTest`).
 */
@RunWith(AndroidJUnit4::class)
class PaymentWatchWorkerScheduleTest {
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val schedule by lazy { PaymentWatchWorker.Schedule(context) }

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
    }

    private fun looks(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(PaymentWatchWorker.NAME).get()

    @Test
    fun leavingTheScreenTwiceAsksForOneLook() {
        schedule.ask()
        schedule.ask()

        val look = looks().single()
        assertEquals(WorkInfo.State.ENQUEUED, look.state)
        assertEquals(NetworkType.CONNECTED, look.constraints.requiredNetworkType)
        assertEquals(TimeUnit.MINUTES.toMillis(PaymentWatchWorker.DELAY_MINUTES), look.initialDelayMillis)
    }

    @Test
    fun theNextLookWaitsForTheOneAskedFirst() {
        schedule.ask()
        schedule.askAfterThisOne()

        val states = looks().map { it.state }.sorted()
        assertEquals(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED).sorted(), states)
    }

    @Test
    fun nothingOnItsWayLeavesNoLook() {
        schedule.ask()
        schedule.cancel()

        assertTrue(looks().all { it.state == WorkInfo.State.CANCELLED })
    }
}
