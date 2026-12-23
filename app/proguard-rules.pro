-repackageclasses
-allowaccessmodification
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,LineNumberTable

# Loaded by class name from META-INF/xposed/java_init.list in each host process.
-keep class moe.chenxy.oppopods.hook.HookEntry { *; }

# Android parcels carry a class name and are read in a different process.
-keep,allowoptimization class moe.chenxy.oppopods.** implements android.os.Parcelable { *; }

# Generated kotlinx serializers use their own consumer rules. Keep wire model names stable.
-keepnames @kotlinx.serialization.Serializable class moe.chenxy.**
