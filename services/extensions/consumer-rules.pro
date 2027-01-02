# Keep WorkManager workers instantiated reflectively in release builds
-keep class de.mm20.launcher2.services.extensions.reminders.ExtensionReminderWorker { *; }
-keep class de.mm20.launcher2.services.extensions.sync.KluzoFolderSyncWorker { *; }
