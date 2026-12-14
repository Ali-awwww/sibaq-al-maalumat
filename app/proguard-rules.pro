# R8 rules for the release build (minify + shrinkResources, حزمة E).
# Library consumer rules (Compose, Room, WorkManager, DataStore) ship with
# the libraries themselves; only app-specific reflection-by-name needs a
# keep here. The app has no Class.forName / serialization-by-reflection
# (JSON is parsed manually with org.json), so this stays deliberately small.

# Room generated database implementation is looked up by name
# (SibaqDatabase_Impl); room-runtime's consumer rules already keep it,
# this is belt-and-braces for our own database class.
-keep class com.sibaqalmaalumat.app.data.local.SibaqDatabase { *; }
-keep class com.sibaqalmaalumat.app.data.local.SibaqDatabase_Impl { *; }

# WorkManager instantiates workers by class name from its own database.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
