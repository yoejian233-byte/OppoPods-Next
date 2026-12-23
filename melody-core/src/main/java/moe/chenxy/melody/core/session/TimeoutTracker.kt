package moe.chenxy.melody.core.session

import moe.chenxy.melody.core.protocol.OpoPacket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 请求超时跟踪器（默认 5000ms）。
 *
 * 按 `MAC -> requestKey` 独立索引；若请求在超时期内未收到回复，
 * 自动构造 `cmd = baseCmd or 0x8000`、`seq = 原 seq`、`payload = [0x06]` 的伪造超时响应并触发回调。
 */
class TimeoutTracker(
    private val defaultTimeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val scheduler: ScheduledExecutorService = defaultScheduler(),
    private val ownsScheduler: Boolean = true,
) {
    private val pendingByMac = ConcurrentHashMap<String, ConcurrentHashMap<Int, PendingEntry>>()

    /**
     * 登记一个待响应请求。
     */
    fun track(
        mac: String,
        request: OpoPacket,
        timeoutMs: Long = defaultTimeoutMs,
        onTimeout: (OpoPacket) -> Unit,
    ) {
        val normalizedMac = MacAddressKey.normalize(mac)
        val reqKey = request.requestKey
        val map = pendingByMac.computeIfAbsent(normalizedMac) { ConcurrentHashMap() }

        val entry = PendingEntry(request = request, future = null)
        // 若恰好存在相同 requestKey，先取消旧定时器
        map.put(reqKey, entry)?.future?.cancel(false)

        val scheduled = scheduler.schedule(
            {
                if (map.remove(reqKey, entry)) {
                    val timeoutResponse = OpoPacket(
                        cmd = request.baseCmd or OpoPacket.RESPONSE_MASK,
                        seq = request.seq and 0xFF,
                        payload = byteArrayOf(STATUS_TIMEOUT),
                    )
                    onTimeout(timeoutResponse)
                }
            },
            timeoutMs.coerceAtLeast(1L),
            TimeUnit.MILLISECONDS,
        )
        entry.future = scheduled

        // 若调度前已被 resolve 或 clear 移除，立即取消刚创建的 future
        if (map[reqKey] !== entry) {
            scheduled.cancel(false)
        }
    }

    /**
     * 当收到固件响应包时调用，按 `MAC + requestKey` 匹配并取消超时任务。
     *
     * @return 若成功匹配到未超时的挂起请求返回 `true`，否则返回 `false`
     */
    fun resolve(mac: String, response: OpoPacket): Boolean {
        val normalizedMac = MacAddressKey.normalizeOrNull(mac) ?: return false
        val map = pendingByMac[normalizedMac] ?: return false
        val entry = map.remove(response.requestKey) ?: return false
        entry.future?.cancel(false)
        return true
    }

    /**
     * 返回指定 MAC 当前仍在等待响应的请求数量。
     */
    fun pendingCount(mac: String): Int {
        val normalizedMac = MacAddressKey.normalizeOrNull(mac) ?: return 0
        return pendingByMac[normalizedMac]?.size ?: 0
    }

    /**
     * 取消并清理指定 MAC 的全部超时跟踪任务（不影响其它 MAC）。
     */
    fun clear(mac: String) {
        val normalizedMac = MacAddressKey.normalizeOrNull(mac) ?: return
        val map = pendingByMac.remove(normalizedMac) ?: return
        map.values.forEach { it.future?.cancel(false) }
        map.clear()
    }

    /**
     * 清理全部设备的跟踪任务。
     */
    fun clearAll() {
        val keys = pendingByMac.keys.toList()
        keys.forEach(::clear)
    }

    /**
     * 关闭内部调度线程池（仅当内部持有调度器时关闭）。
     */
    fun shutdown() {
        clearAll()
        if (ownsScheduler) {
            scheduler.shutdownNow()
        }
    }

    private class PendingEntry(
        val request: OpoPacket,
        @Volatile var future: ScheduledFuture<*>?,
    )

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5_000L
        const val STATUS_TIMEOUT: Byte = 0x06

        private val threadIndex = AtomicInteger(1)

        private fun defaultScheduler(): ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "Melody-Timeout-${threadIndex.getAndIncrement()}").apply {
                    isDaemon = true
                }
            }
    }
}
