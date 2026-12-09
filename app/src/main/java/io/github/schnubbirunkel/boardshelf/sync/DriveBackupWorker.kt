package io.github.schnubbirunkel.boardshelf.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.schnubbirunkel.boardshelf.BoardshelfApp

/** Uploads the collection to Google Drive in the background (after the app was left). */
class DriveBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val drive = (applicationContext as BoardshelfApp).drive
        val s = drive.state.value
        if (!s.enabled || !s.auto || !s.dirty) return Result.success()
        return try {
            drive.upload(force = false) // false = another device saved newer data; the app asks on next start
            Result.success()
        } catch (_: DriveConsentNeeded) {
            Result.failure()
        } catch (_: DriveSetupException) {
            Result.failure()
        } catch (_: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
