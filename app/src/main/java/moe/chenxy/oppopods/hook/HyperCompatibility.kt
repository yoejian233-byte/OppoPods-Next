package moe.chenxy.oppopods.hook

import android.os.Build
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object HyperCompatibility {
    private val osVersion = Regex("""^(?:Hyper)?OS(\d+)(?:[.\-_].*)?$""", RegexOption.IGNORE_CASE)

    fun supportedMajor(maker: String, sdk: Int, vararg versions: String): Int? {
        if (sdk < 35 || maker.trim().lowercase() !in setOf("xiaomi", "redmi", "poco")) return null
        return versions.mapNotNull { value ->
            osVersion.matchEntire(value.trim())?.groupValues?.get(1)?.toIntOrNull()
        }.distinct().singleOrNull()?.takeIf { it == 3 || it == 4 }
    }

    val currentMajor: Int? by lazy {
        fun prop(key: String) = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, key) as String
        }.getOrDefault("")
        supportedMajor(Build.MANUFACTURER, Build.VERSION.SDK_INT, Build.VERSION.INCREMENTAL,
            prop("ro.mi.os.version.name"), prop("ro.mi.os.version.incremental"))
    }

    fun bleBind(name: String, types: List<String>): Boolean {
        if (types.size != 6 || types.take(4) != listOf("com.miui.circulate.api.service.CirculateDeviceInfo",
                "java.lang.String", "java.lang.String", "boolean")) return false
        val ring = types[5] == "com.miui.circulate.world.ringfind.RingFindDeviceManager"
        return when (name) {
            "b" -> ring && types[4] == "com.miui.circulate.world.base.g"
            "e" -> ring && types[4] in setOf("com.miui.circulate.world.base.g", "com.miui.circulate.world.base.h")
            "d" -> ring && types[4] == "M4.e"
            "h" -> types[4] == "com.miui.circulate.world.base.h" && types[5] == "rf.g"
            else -> false
        }
    }

    fun liteBind(name: String, types: List<String>): Boolean =
        bleBind(name, types) && (name == "d" || name == "e" && types[4] == "com.miui.circulate.world.base.g")

    fun needsLegacyControls(ids: Set<String>): Boolean {
        if ("mi_audio_ring_card" in ids || "mi_audio_effect_card" in ids) return false
        val generic = setOf("audio_ring_card", "audio_ringing_view", "audio_effect_card", "audio_effect_view")
        return ids.none { it in generic } || ids.containsAll(generic)
    }

    // A vendor can change a return type without changing the parameter list.
    fun acceptsResult(type: Class<*>, value: Any?): Boolean = when (type) {
        Void.TYPE -> value == null
        java.lang.Boolean.TYPE -> value is Boolean
        Integer.TYPE -> value is Int
        java.lang.Long.TYPE -> value is Long
        java.lang.Float.TYPE -> value is Float
        java.lang.Double.TYPE -> value is Double
        java.lang.Byte.TYPE -> value is Byte
        java.lang.Short.TYPE -> value is Short
        Character.TYPE -> value is Char
        else -> value == null || type.isInstance(value)
    }

    val profileClasses = listOf(
        "com.android.bluetooth.profile.ProfileService",
        "com.android.bluetooth.btservice.ProfileService",
    )

    fun exactInstance(owner: Class<*>, name: String, result: Class<*>, vararg args: Class<*>): Method =
        owner.getDeclaredMethod(name, *args).also {
            require(!Modifier.isStatic(it.modifiers) && it.returnType == result) { "Unexpected $name signature" }
            it.isAccessible = true
        }

    fun profileCallback(owner: Class<*>): Method = owner.declaredMethods.single {
        it.name == "onProfileServiceStateChanged" && !Modifier.isStatic(it.modifiers) &&
            it.returnType == Void.TYPE && it.parameterCount == 2 &&
            it.parameterTypes[0].name in profileClasses && it.parameterTypes[1] == Integer.TYPE
    }.apply { isAccessible = true }
}

/** Only guard the module's code. Never catch or retry the host's original call. */
internal class HookGuard(private val report: (Throwable, Boolean) -> Unit) {
    private val consecutive = AtomicInteger()
    val paused get() = consecutive.get() >= LIMIT

    fun <T> run(fallback: T, action: () -> T): T {
        if (paused) return fallback
        return try {
            action().also { consecutive.updateAndGet { if (it >= LIMIT) it else 0 } }
        } catch (error: Throwable) {
            if (error is VirtualMachineError || error is ThreadDeath) throw error
            val count = consecutive.incrementAndGet()
            if (count <= LIMIT) report(error, count == LIMIT)
            fallback
        }
    }

    private companion object { const val LIMIT = 3 }
}

/** Counts and labels stay separate from the bounded diagnostic journal. */
internal object HookHealth {
    private val installed = ConcurrentHashMap<String, AtomicInteger>()
    private val notes = ConcurrentHashMap<String, String>()

    fun installed(feature: String) {
        installed.computeIfAbsent(feature) { AtomicInteger() }.incrementAndGet()
    }

    fun note(key: String, value: String) { notes[key] = value }

    fun guard(feature: String) = HookGuard { error, paused ->
        note(feature, (if (paused) "已暂停 " else "已跳过 ") + error.javaClass.simpleName)
        val operation = when {
            paused -> "hook_paused"
            feature.endsWith(" 初始化") -> "hook_install"
            else -> "hook"
        }
        moe.chenxy.oppopods.runtime.FeedbackFaults.record("hook_error", operation, error)
        runCatching { Log.w("OppoPods-Compat", "$feature failed, paused=$paused", error) }
    }

    fun install(name: String, block: () -> Unit) {
        installed.putIfAbsent(name, AtomicInteger())
        guard("$name 初始化").run(Unit, block)
    }

    fun summary(): String = (installed.map { (key, value) -> "$key ×" + value.get() }.sorted() +
        notes.toSortedMap().map { (key, value) -> "$key · $value" }).joinToString("\n").take(4096)
}
