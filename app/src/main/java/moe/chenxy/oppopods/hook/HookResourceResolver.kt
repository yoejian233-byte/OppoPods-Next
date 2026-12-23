package moe.chenxy.oppopods.hook

import android.content.Context
import android.content.res.Resources
import android.graphics.drawable.Drawable
import moe.chenxy.oppopods.BuildConfig

/**
 * 动态资源定位工具：在宿主进程（`com.xiaomi.bluetooth` / `com.milink.service` 等）通过
 * `createPackageContext(BuildConfig.APPLICATION_ID)` 读取模块资源时，按资源名动态反查 ID。
 *
 * 这样可以避免模块升级覆盖安装后，未重启的宿主进程仍拿着旧 DEX 内联的编译期 `R.*` 整型常量
 * 去读取新 APK `resources.arsc`，导致文本或图标错位的问题。
 */
internal object HookResourceResolver {
    fun resolveByLookup(fallbackId: Int, lookup: () -> Int): Int {
        val resolved = runCatching(lookup).getOrDefault(0)
        return if (resolved != 0) resolved else fallbackId
    }

    fun resolveIdentifier(
        resources: Resources?,
        name: String,
        defType: String,
        packageName: String = BuildConfig.APPLICATION_ID,
        fallbackId: Int,
    ): Int = resolveByLookup(fallbackId) {
        resources?.getIdentifier(name, defType, packageName) ?: 0
    }

    fun getStringId(context: Context, name: String, fallbackId: Int): Int =
        resolveIdentifier(context.resources, name, "string", BuildConfig.APPLICATION_ID, fallbackId)

    fun getDrawableId(context: Context, name: String, fallbackId: Int): Int =
        resolveIdentifier(context.resources, name, "drawable", BuildConfig.APPLICATION_ID, fallbackId)

    fun getString(context: Context, name: String, fallbackId: Int): String =
        context.getString(getStringId(context, name, fallbackId))

    fun getDrawable(context: Context, name: String, fallbackId: Int): Drawable? =
        context.getDrawable(getDrawableId(context, name, fallbackId))
}
