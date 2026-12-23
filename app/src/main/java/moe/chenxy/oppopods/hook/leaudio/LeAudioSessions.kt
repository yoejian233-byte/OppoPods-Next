package moe.chenxy.oppopods.hook.leaudio

/** Keys are canonical Classic control addresses. LE endpoints may disappear independently. */
internal class LeAudioSessions {
    private val owners = mutableMapOf<String, String>()
    private val pending = mutableMapOf<String, Long>()
    private var generation = 0L

    @Synchronized fun owner(endpoint: String) = owners[endpoint]
    @Synchronized fun online(control: String) = owners.containsValue(control)

    @Synchronized fun connected(endpoint: String, control: String): Long? {
        val first = !online(control)
        owners[endpoint] = control
        if (!first) return null
        return (++generation).also { pending[control] = it }
    }

    @Synchronized fun disconnected(endpoint: String): String? {
        val control = owners.remove(endpoint) ?: return null
        if (online(control)) return null
        pending.remove(control)
        return control
    }

    @Synchronized fun cancel(control: String) { pending.remove(control) }

    @Synchronized fun claim(control: String, token: Long): Boolean {
        if (pending[control] != token || !online(control)) return false
        pending.remove(control)
        return true
    }

    @Synchronized fun reset(): Set<String> {
        val previous = owners.values.toSet()
        owners.clear()
        pending.clear()
        return previous
    }

    companion object {
        const val SETTLE_MS = 1800L

        /** Live mappings always win. Do not guess from a shared product name or last paired headset. */
        fun fallbackMappings(
            groups: Collection<Set<String>>, selected: Set<String>,
            bondedControls: Set<String>, endpoints: Set<String>, mapped: Set<String>,
        ): List<String> = buildList {
            for (members in groups.distinct()) {
                if (members.none { it in selected }) continue
                val main = members.singleOrNull { it in bondedControls } ?: continue
                for (member in members) {
                    if (member != main && member in endpoints && member !in mapped) add("$member=$main")
                }
            }
        }
    }
}
