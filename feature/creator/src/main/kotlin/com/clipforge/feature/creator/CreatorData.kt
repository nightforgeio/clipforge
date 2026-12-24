package com.clipforge.feature.creator

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.JsonFileStore
import com.clipforge.core.ui.R
import com.clipforge.feature.editor.Clip
import com.clipforge.feature.editor.AspectMode
import com.clipforge.feature.editor.EditorRepository
import com.clipforge.feature.editor.Project
import com.clipforge.feature.editor.TimelineOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

object CreatorStores {
    val notes by lazy { AppGraph.store("notes", IdeaNote.serializer()) }
    val scripts by lazy { AppGraph.store("scripts", ScriptDoc.serializer()) }
    val checklists by lazy { AppGraph.store("checklists", ChecklistDoc.serializer()) }
    val calendar by lazy { AppGraph.store("calendar", CalendarItem.serializer()) }
    val designs by lazy { AppGraph.store("designs", Design.serializer()) }
}

/** Single view-model for the list-style creator tools (notes, scripts, checklists, calendar, designs). */
class CreatorViewModel(app: Application) : AndroidViewModel(app) {
    private val _notes = MutableStateFlow<List<IdeaNote>>(emptyList())
    val notes: StateFlow<List<IdeaNote>> = _notes.asStateFlow()
    private val _scripts = MutableStateFlow<List<ScriptDoc>>(emptyList())
    val scripts: StateFlow<List<ScriptDoc>> = _scripts.asStateFlow()
    private val _checklists = MutableStateFlow<List<ChecklistDoc>>(emptyList())
    val checklists: StateFlow<List<ChecklistDoc>> = _checklists.asStateFlow()
    private val _calendar = MutableStateFlow<List<CalendarItem>>(emptyList())
    val calendar: StateFlow<List<CalendarItem>> = _calendar.asStateFlow()
    private val _designs = MutableStateFlow<List<Design>>(emptyList())
    val designs: StateFlow<List<Design>> = _designs.asStateFlow()
    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()
    private val _error = MutableStateFlow(false)
    val saveError: StateFlow<Boolean> = _error.asStateFlow()

    private var loadGeneration = 0L
    private val writeMutex = Mutex()

    init {
        refresh()
        viewModelScope.launch {
            AppGraph.dataRevision.drop(1).collect { refresh() }
        }
    }
    fun clearError() { _error.value = false }

    fun refresh() {
        val gen = ++loadGeneration
        viewModelScope.launch {
            val data = withContext(Dispatchers.IO) {
                AppGraph.withDataReadLock {
                    val rev = AppGraph.dataRevision.value
                    val loaded = listOf(
                        CreatorStores.notes.readAll().sortedByDescending { it.updatedAt },
                        CreatorStores.scripts.readAll().sortedByDescending { it.updatedAt },
                        CreatorStores.checklists.readAll().sortedByDescending { it.updatedAt },
                        CreatorStores.calendar.readAll().sortedBy { it.dueAt },
                        CreatorStores.designs.readAll().sortedByDescending { it.updatedAt },
                        EditorRepository.list(),
                    )
                    rev to loaded
                }
            }
            if (gen != loadGeneration || data.first != AppGraph.dataRevision.value) return@launch
            val loaded = data.second
            _notes.value = loaded[0] as List<IdeaNote>
            _scripts.value = loaded[1] as List<ScriptDoc>
            _checklists.value = loaded[2] as List<ChecklistDoc>
            _calendar.value = loaded[3] as List<CalendarItem>
            _designs.value = loaded[4] as List<Design>
            _projects.value = loaded[5] as List<Project>
        }
    }

    /** Runs after [save] completes and before UI navigation that reads the saved object back from disk. */
    private fun <T> io(store: JsonFileStore<T>, id: String, value: T?, after: (() -> Unit)? = null): Job {
        val rev = AppGraph.dataRevision.value
        return viewModelScope.launch {
            writeMutex.withLock {
                var failed = false
                val applied = withContext(Dispatchers.IO) {
                    try {
                        AppGraph.withDataWrite(rev) {
                            if (value == null) store.delete(id) else store.write(id, value)
                            after?.invoke()
                            true
                        } ?: false
                    } catch (e: Exception) {
                        failed = true
                        false
                    }
                }
                if (failed) _error.value = true
                if (applied) refresh()
            }
        }
    }

    fun saveNote(n: IdeaNote) = io(CreatorStores.notes, n.id, n.copy(updatedAt = System.currentTimeMillis()))
    fun deleteNote(id: String) = io(CreatorStores.notes, id, null)
    fun saveScript(s: ScriptDoc) = io(CreatorStores.scripts, s.id, s.copy(updatedAt = System.currentTimeMillis()))
    fun deleteScript(id: String) = io(CreatorStores.scripts, id, null)
    fun saveChecklist(c: ChecklistDoc) = io(CreatorStores.checklists, c.id, c.copy(updatedAt = System.currentTimeMillis()))
    /** Optimistically applies a checklist mutation so rapid consecutive taps compose instead of overwriting each other. */
    fun mutateChecklist(id: String, transform: (ChecklistDoc) -> ChecklistDoc) {
        val cur = _checklists.value.firstOrNull { it.id == id } ?: return
        val next = transform(cur).copy(updatedAt = System.currentTimeMillis())
        _checklists.value = _checklists.value.map { if (it.id == id) next else it }.sortedByDescending { it.updatedAt }
        io(CreatorStores.checklists, next.id, next)
    }
    fun deleteChecklist(id: String) = io(CreatorStores.checklists, id, null)
    fun saveDesign(d: Design) = io(CreatorStores.designs, d.id, d.copy(updatedAt = System.currentTimeMillis()))
    fun deleteDesign(id: String) = io(CreatorStores.designs, id, null)

    fun saveCalendar(item: CalendarItem) = io(CreatorStores.calendar, item.id, item) { ReminderScheduler.schedule(getApplication(), item) }
    fun deleteCalendar(id: String) = io(CreatorStores.calendar, id, null) { ReminderScheduler.cancel(getApplication(), id) }

    /** Renders an intro/outro title card and adds it to a project (new or existing). Returns the project id. */
    fun buildIntro(design: Design, seconds: Int, aspect: AspectMode, targetProject: Project?, asOutro: Boolean, onDone: (String?) -> Unit) {
        val rev = AppGraph.dataRevision.value
        viewModelScope.launch {
            var card: File? = null
            val id = withContext(Dispatchers.IO) {
                try {
                    val bmp = DesignRenderer.render(design, design.width) { u, px -> DesignRenderer.loadBitmap(getApplication(), u, px) }
                    try {
                        val f = File(AppGraph.draftsMediaDir, "titlecard_${design.id}_${System.currentTimeMillis()}_${com.clipforge.feature.editor.newId().take(4)}.png")
                        card = f
                        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        val ms = seconds * 1000L
                        val clip = Clip(uri = Uri.fromFile(f).toString(), isImage = true, sourceDurationMs = ms, outMs = ms, width = bmp.width, height = bmp.height, fadeInMs = 500, fadeOutMs = 500)
                        val project = when {
                            targetProject == null -> Project(name = design.name, clips = listOf(clip), aspect = aspect)
                            asOutro -> TimelineOps.append(targetProject, listOf(clip))
                            else -> TimelineOps.prepend(targetProject, clip)
                        }
                        if (EditorRepository.save(project, rev)) { card = null; project.id } else null
                    } finally { runCatching { bmp.recycle() } }
                } catch (e: Exception) { null } finally { card?.delete() }
            }
            onDone(id)
        }
    }
}

/* ===================== Content calendar reminders ===================== */

object ReminderScheduler {
    const val CHANNEL = "cf_reminders"
    const val EXTRA_ID = "item_id"
    const val EXTRA_TITLE = "item_title"
    const val EXTRA_DUE = "item_due"

    private fun pending(ctx: Context, id: String, title: String = "", due: Long = 0): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, id.hashCode(),
            Intent(ctx, ReminderReceiver::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_DUE, due),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Uses an inexact-while-idle alarm, so no exact-alarm permission is needed (delivery can be a few minutes late). */
    fun schedule(ctx: Context, item: CalendarItem, now: Long = System.currentTimeMillis()) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!ReminderMath.shouldSchedule(item, now)) { am.cancel(pending(ctx, item.id)); return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ReminderMath.triggerAt(item), pending(ctx, item.id, item.title, item.dueAt))
    }

    fun cancel(ctx: Context, id: String) = (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending(ctx, id))

    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        CreatorStores.calendar.readAll().forEach { schedule(ctx, it, now) }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra(ReminderScheduler.EXTRA_TITLE).orEmpty().ifBlank { context.getString(R.string.cal_reminder_default_title) }
        val id = intent.getStringExtra(ReminderScheduler.EXTRA_ID) ?: return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(ReminderScheduler.CHANNEL, context.getString(R.string.cal_channel), NotificationManager.IMPORTANCE_HIGH))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val due = intent.getLongExtra(ReminderScheduler.EXTRA_DUE, 0L)
        val text = if (due > 0) java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(due)) else ""
        val n = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL)
            .setSmallIcon(R.drawable.cf_ic_stat_record).setContentTitle(title).setContentText(text)
            .setAutoCancel(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_HIGH).build()
        try { nm.notify(id.hashCode(), n) } catch (_: SecurityException) { /* notification permission refused */ }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try { ReminderScheduler.rescheduleAll(context) } finally { pending.finish() }
        }.start()
    }
}
