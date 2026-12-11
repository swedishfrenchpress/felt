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
import com.swedishfrenchpress.felt.Core.Vault.VaultMoveWatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One background look at the vaults while a move is on its way
 * ([VaultMoveWatch]), run by WorkManager in felt's own process, with the
 * same wallet the app uses.
 */
class VaultMoveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? FeltApplication ?: return Result.success()
        // The application makes the wallet's container as the process starts.
        val container = withTimeoutOrNull(CONTAINER_TIMEOUT_MS) { app.container.filterNotNull().first() }
            ?: return Result.success()
        withContext(Dispatchers.Main) { container.vaultMoveWatch.look() }
        return Result.success()
    }

    /** WorkManager's side of [VaultMoveWatch.Schedule]: one look at a time, under one name. */
    class Schedule(context: Context) : VaultMoveWatch.Schedule {
        private val context = context.applicationContext
        private val work: WorkManager get() = WorkManager.getInstance(context)

        // One asked for already, waiting or running, stays as it is.
        override fun ask() {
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

    /** The Liquid vault's move on its way, in the phone's storage. */
    class Memory(context: Context) : VaultMoveWatch.Memory {
        private val context = context.applicationContext
        private val prefs by lazy { this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

        override var liquidMove: String?
            get() = prefs.getString(LIQUID_MOVE_KEY, null)
            set(value) {
                val edit = prefs.edit()
                if (value == null) edit.remove(LIQUID_MOVE_KEY) else edit.putString(LIQUID_MOVE_KEY, value)
                edit.apply()
            }
    }

    companion object {
        /** The unique work's name: a look waiting, or running. */
        const val NAME = "vault-move-watch"

        /** The soonest a look is asked for, as on iOS. */
        const val DELAY_MINUTES = 5L

        private const val CONTAINER_TIMEOUT_MS = 30_000L
        private const val PREFS = "vault-moves"
        private const val LIQUID_MOVE_KEY = "liquidMoveOnItsWay"

        /** A look five minutes on, once the phone has a network. */
        fun request(): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<VaultMoveWorker>()
                .setInitialDelay(DELAY_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
    }
}
