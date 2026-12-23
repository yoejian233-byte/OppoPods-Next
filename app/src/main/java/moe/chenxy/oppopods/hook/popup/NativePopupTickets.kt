package moe.chenxy.oppopods.hook.popup

import java.util.UUID

/** The launcher thread owns the slot. The UI process can query it via Binder during startup. */
internal class NativePopupTickets {
    data class Window(val id: String, val address: String)
    enum class Event { ATTACH, RELEASE, CLOSE_STALE, IGNORE }

    @Volatile
    var current: Window? = null
        private set

    fun start(address: String): String {
        val window = Window(UUID.randomUUID().toString(), address)
        current = window
        return window.id
    }

    fun isCurrent(id: String): Boolean = current?.id == id

    fun forClose(address: String?): String? = current?.takeIf {
        address == null || address.equals(it.address, ignoreCase = true)
    }?.id

    fun event(id: String, created: Boolean): Event = when {
        isCurrent(id) -> if (created) Event.ATTACH else Event.RELEASE
        created -> Event.CLOSE_STALE
        else -> Event.IGNORE
    }

    fun retire(id: String): Window? {
        val window = current?.takeIf { it.id == id } ?: return null
        current = null
        return window
    }
}

/** At most one launch can wait for Xiaomi's plugin. Only its own lid or disconnect may cancel it. */
internal class PendingPopup<T : Any> {
    private var pending: Pair<String, T>? = null

    @Synchronized fun defer(address: String, value: T) { pending = address to value }

    @Synchronized fun takeIfCurrent(value: T): T? = if (pending?.second === value) take() else null

    @Synchronized fun take(): T? = pending?.second.also { pending = null }

    @Synchronized fun cancel(address: String? = null) {
        if (address == null || address.equals(pending?.first, ignoreCase = true)) pending = null
    }
}

/** A callback belongs to a single native request, never to a device-wide timeout. */
internal class PopupFallback {
    private val consumed = java.util.concurrent.atomic.AtomicBoolean()

    fun accept(age: Long, current: Boolean, connected: Boolean, closed: Boolean, enabled: Boolean): Boolean =
        age in 0L..3000L && current && connected && !closed && enabled &&
            consumed.compareAndSet(false, true)
}
