# QuickJS calls back into these classes from native code.
-keep class com.whl.quickjs.** { *; }
# kotlinx.serialization: keep the generated serializers of the app's models.
-keepclassmembers @kotlinx.serialization.Serializable class app.funlibs.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.funlibs.**$$serializer { *; }
# The ads SDK brings WorkManager 2.7 and Room 2.2, whose own rules keep these classes but not their constructors.
# R8 then strips the constructors, and the release app crashes at startup ("Failed to create an instance of WorkDatabase").
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.work.InputMerger { <init>(); }
