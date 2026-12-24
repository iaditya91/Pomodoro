package com.pomodoro

import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.ByteArrayContent
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.google.api.services.drive.model.File as DriveFile
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.pomodoro.ui.DailyGoal
import com.pomodoro.ui.JournalEntry
import com.pomodoro.ui.Mistake
import com.pomodoro.ui.PomoSystem
import com.pomodoro.ui.ReviewItem
import com.pomodoro.ui.Routine
import com.pomodoro.ui.SavedReviewNote
import com.pomodoro.ui.TodoTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

data class BackupSettings(
    val focusMinutes: Int = 25,
    val reviewMinutes: Int = 5,
    val breakMinutes: Int = 15,
    val breakBeforeReview: Boolean = false,
    val theme: String = "SYSTEM",
    val checklistMode: String = "CHECK",
    // Null in backups made before this was saved, which leaves the phone's choice alone.
    val timeboxOnTodo: Boolean? = null,
    val focusChecklist: List<BackupChecklistItem> = emptyList()
)

data class BackupChecklistItem(
    val text: String = "",
    // Older backups only held active items and have no flag, so it defaults to true.
    val isActive: Boolean = true
)

data class BackupPayload(
    val notes: List<SavedReviewNote> = emptyList(),
    val todoTasks: List<TodoTask> = emptyList(),
    val journalEntries: List<JournalEntry> = emptyList(),
    val settings: BackupSettings? = null,
    val dailyGoals: List<DailyGoal>? = null,
    val mistakes: List<Mistake>? = null,
    val systems: List<PomoSystem>? = null,
    val routines: List<Routine>? = null
)

object DriveBackupHelper {

    private const val BACKUP_FILENAME = "pomodoro_notes_backup.json"
    private const val BACKUP_MIME = "application/json"

    /**
     * Linked means this phone's data may replace the copy on Drive. A new install is not linked until it
     * restores or the user confirms a backup, so empty data cannot overwrite a good backup.
     * The markers live in noBackupFilesDir so Android's own backup does not carry them to another phone.
     */
    fun isLinked(ctx: Context): Boolean = File(ctx.noBackupFilesDir, "drive_linked").exists()

    fun setLinked(ctx: Context, linked: Boolean) {
        val marker = File(ctx.noBackupFilesDir, "drive_linked")
        if (linked) marker.createNewFile() else marker.delete()
    }

    /** Runs once: a phone that was already backing up before this rule existed stays linked. */
    fun adoptExistingInstall(ctx: Context) {
        val checked = File(ctx.noBackupFilesDir, "drive_link_checked")
        if (checked.exists()) return
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (info.firstInstallTime != info.lastUpdateTime && isSignedIn(ctx)) setLinked(ctx, true)
        checked.createNewFile()
    }

    suspend fun hasBackup(ctx: Context): Result<Boolean> {
        return withContext(Dispatchers.IO) {
            try {
                val drive = getDriveService(ctx) ?: return@withContext Result.failure(
                    Exception("Not signed in")
                )
                Result.success(findBackupFileId(drive) != null)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    fun getSignInClient(ctx: Context): GoogleSignInClient {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope(DriveScopes.DRIVE_APPDATA))
            .build()
        return GoogleSignIn.getClient(ctx, gso)
    }

    fun getSignInIntent(ctx: Context): Intent {
        return getSignInClient(ctx).signInIntent
    }

    fun isSignedIn(ctx: Context): Boolean {
        val account = GoogleSignIn.getLastSignedInAccount(ctx)
        return account != null && account.grantedScopes.contains(Scope(DriveScopes.DRIVE_APPDATA))
    }

    fun getAccountEmail(ctx: Context): String? {
        return GoogleSignIn.getLastSignedInAccount(ctx)?.email
    }

    suspend fun signOut(ctx: Context) {
        // The next account may hold a different backup.
        setLinked(ctx, false)
        withContext(Dispatchers.IO) {
            try {
                getSignInClient(ctx).signOut()
            } catch (_: Exception) {
            }
        }
    }

    private fun getDriveService(ctx: Context): Drive? {
        val account: GoogleSignInAccount = GoogleSignIn.getLastSignedInAccount(ctx) ?: return null
        val credential = GoogleAccountCredential.usingOAuth2(
            ctx, listOf(DriveScopes.DRIVE_APPDATA)
        )
        credential.selectedAccount = account.account
        return Drive.Builder(
            NetHttpTransport(),
            GsonFactory.getDefaultInstance(),
            credential
        )
            .setApplicationName("Pomodoro")
            .build()
    }

    suspend fun backup(ctx: Context, notes: List<SavedReviewNote>, todoTasks: List<TodoTask> = emptyList(), journalEntries: List<JournalEntry> = emptyList(), settings: BackupSettings? = null, dailyGoals: List<DailyGoal> = emptyList(), mistakes: List<Mistake> = emptyList(), systems: List<PomoSystem> = emptyList(), routines: List<Routine> = emptyList()): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val drive = getDriveService(ctx) ?: return@withContext Result.failure(
                    Exception("Not signed in")
                )
                val payload = BackupPayload(notes = notes, todoTasks = todoTasks, journalEntries = journalEntries, settings = settings, dailyGoals = dailyGoals, mistakes = mistakes, systems = systems, routines = routines)
                val json = Gson().toJson(payload)
                val content = ByteArrayContent.fromString(BACKUP_MIME, json)

                // Find existing backup file
                val existingId = findBackupFileId(drive)

                if (existingId != null) {
                    // Update existing file
                    drive.files().update(existingId, null, content).execute()
                } else {
                    // Create new file in appDataFolder
                    val metadata = DriveFile().apply {
                        name = BACKUP_FILENAME
                        parents = listOf("appDataFolder")
                    }
                    drive.files().create(metadata, content).execute()
                }
                setLinked(ctx, true)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun restore(ctx: Context): Result<BackupPayload> {
        return withContext(Dispatchers.IO) {
            try {
                val drive = getDriveService(ctx) ?: return@withContext Result.failure(
                    Exception("Not signed in")
                )

                val fileId = findBackupFileId(drive)
                    ?: return@withContext Result.failure(Exception("No backup found"))

                val outputStream = ByteArrayOutputStream()
                drive.files().get(fileId).executeMediaAndDownloadTo(outputStream)
                val json = outputStream.toString("UTF-8")

                // Try parsing as BackupPayload first, fall back to legacy format (List<SavedReviewNote>)
                try {
                    val payload: BackupPayload = Gson().fromJson(json, BackupPayload::class.java)
                    Result.success(payload)
                } catch (_: Exception) {
                    val type = object : TypeToken<List<SavedReviewNote>>() {}.type
                    val notes: List<SavedReviewNote> = Gson().fromJson(json, type)
                    Result.success(BackupPayload(notes = notes))
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private fun findBackupFileId(drive: Drive): String? {
        val result = drive.files().list()
            .setSpaces("appDataFolder")
            .setQ("name = '$BACKUP_FILENAME'")
            .setFields("files(id)")
            .setPageSize(1)
            .execute()
        return result.files?.firstOrNull()?.id
    }
}
