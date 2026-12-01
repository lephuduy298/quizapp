package com.example

import android.app.Application
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map

class QuizApplication : Application() {
    lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = AppContainerImpl(this)
        val restoreGeneration = container.sessionManager.generation
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try { container.authRepository.restore() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { container.sessionManager.signOut(restoreGeneration) }
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var previousRevision = -1L
            merge(container.sessionManager.revision.map { Unit }, container.userManager.settingsChanges()).collectLatest {
                if (container.sessionManager.generation != previousRevision) {
                    getSystemService(android.app.NotificationManager::class.java).apply { cancel(1001); cancel(1002) }
                    previousRevision = container.sessionManager.generation
                }
                com.example.reminder.StudyReminderHelper.cancelReminder(this@QuizApplication)
                try {
                    if (container.sessionManager.state.value != null) {
                        container.legacyImporter.recover()
                        if (container.userManager.isReminderEnabled()) com.example.reminder.StudyReminderHelper.scheduleReminder(this@QuizApplication, container.userManager.getReminderHour(), container.userManager.getReminderMinute())
                    }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                com.example.widget.StudyWidgetUpdates.requestRefresh()
                com.example.reminder.ReviewDueReminder.refresh(this@QuizApplication)
            }
        }
        com.example.widget.StudyWidgetUpdates.start(this)
        com.example.reminder.ReviewDueReminder.start(this)
    }
}
