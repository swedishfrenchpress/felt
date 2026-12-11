package com.swedishfrenchpress.felt.App

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.swedishfrenchpress.felt.Core.Notifications.PaymentWatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One background look for a waiting payment's block ([PaymentWatch]), run by
 * WorkManager in felt's own process, with the same wallet the app uses.
 */
class PaymentWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? FeltApplication ?: return Result.success()
        // The application makes the wallet's container as the process starts.
        val container = withTimeoutOrNull(CONTAINER_TIMEOUT_MS) { app.container.filterNotNull().first() }
            ?: return Result.success()
        withContext(Dispatchers.Main) { container.paymentWatch.look() }
        return Result.success()
    }

    /** WorkManager's side of [PaymentWatch.Schedule]: one look at a time, under one name. */
    class Schedule(context: Context) : PaymentWatch.Schedule {
        private val context = context.applicationContext
        private val work: WorkManager get() = WorkManager.getInstance(context)

        // One asked for already, waiting or running, stays as it is.
        override fun ask() {
            // The vault-only look felt asked for before this one.
            work.cancelUniqueWork(OLD_NAME)
            work.enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request())
        }

        // Runs once this look has ended; its wait starts then.
        override fun askAfterThisOne() {
            work.enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request())
        }

        override fun cancel() {
            work.cancelUniqueWork(NAME)
        }
    }

    companion object {
        /** The unique work's name: a look waiting, or running. */
        const val NAME = "payment-watch"

        private const val OLD_NAME = "vault-move-watch"

        /** The soonest a look is asked for, as on iOS. */
        const val DELAY_MINUTES = 5L

        private const val CONTAINER_TIMEOUT_MS = 30_000L

        /** A look five minutes on, once the phone has a network. */
        fun request(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<PaymentWatchWorker>()
                .setInitialDelay(DELAY_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
    }
}
