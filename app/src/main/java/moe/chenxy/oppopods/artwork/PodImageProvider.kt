package moe.chenxy.oppopods.artwork

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import moe.chenxy.oppopods.config.ConfigManager
import java.io.File

private val imageHostPackages = setOf("com.xiaomi.bluetooth", "com.milink.service")

internal fun canReadPodImages(
    callerUid: Int,
    appUid: Int,
    callerPackage: String?,
    isSystemPackage: (String) -> Boolean,
): Boolean = callerUid == appUid ||
    (callerPackage != null && callerPackage in imageHostPackages && isSystemPackage(callerPackage))

class PodImageProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw SecurityException("Pod images are read-only")
        val context = context ?: return null
        val callerUid = Binder.getCallingUid()
        val appUid = Process.myUid()
        // ContentProvider verifies that callingPackage belongs to the Binder caller.
        val caller = if (callerUid == appUid) null else callingPackage
        val allowed = canReadPodImages(callerUid, appUid, caller) { packageName ->
            val appInfo = try {
                context.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            appInfo != null && appInfo.uid == callerUid && (appInfo.flags and systemFlags) != 0
        }
        if (!allowed) throw SecurityException("Caller cannot read pod images")

        val fileName = uri.pathSegments.singleOrNull() ?: return null
        val prefs = context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        val allowedNames = PodImagePrefs.allowedProviderFileNames(prefs)
        if (fileName !in allowedNames) return null
        val dir = PodImagePrefs.imageDir(context).canonicalFile
        val file = File(dir, fileName).canonicalFile
        if (file.parentFile != dir || file.name != fileName || !file.isFile) return null
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String =
        if (uri.lastPathSegment?.endsWith(".zip", ignoreCase = true) == true) {
            "application/zip"
        } else {
            "image/*"
        }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
