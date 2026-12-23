package moe.chenxy.oppopods.pods

/** A partial update carries no evidence that it is safe to transfer media to a speaker. */
internal object WearRoutePolicy {
    enum class Target { HEADSET, SPEAKER }

    private fun WearState?.outOfEar() = this == WearState.REMOVED || this == WearState.IN_CASE

    // The case can stop reporting the idle bud after the lid closes. Never replace
    // an explicit worn/removed report with a battery snapshot.
    fun withCharging(status: WearStatus, left: Boolean, right: Boolean): WearStatus {
        fun infer(value: WearState?, charging: Boolean) =
            if (charging && (value == null || value == WearState.DISCONNECTED)) WearState.IN_CASE else value
        return status.copy(left = infer(status.left, left), right = infer(status.right, right))
    }

    fun target(status: WearStatus): Target? = when {
        status.left == WearState.WEARING || status.right == WearState.WEARING -> Target.HEADSET
        status.left.outOfEar() && status.right.outOfEar() -> Target.SPEAKER
        else -> null
    }

    // Only undo our own transfer. If another output took over, even a later
    // fallback to the same speaker belongs to the user / system.
    class Restore {
        private var headset: String? = null
        private var speaker: String? = null
        private var reachedSpeaker = false

        @Synchronized fun remember(from: String, to: String) {
            headset = from
            speaker = to
            reachedSpeaker = false
        }

        @Synchronized fun clear() {
            headset = null
            speaker = null
        }

        @Synchronized fun observe(selected: String?): Boolean {
            // MediaRouter2 may publish the previous selection or no selection
            // while the transfer to speaker is still in progress.
            if (headset == null || selected == null) return false
            if (selected == speaker) {
                reachedSpeaker = true
                return false
            }
            if (!reachedSpeaker && selected == headset) return false
            clear()
            return true
        }

        @Synchronized fun consume(selected: String): String? {
            val original = headset.takeIf { speaker == selected }
            clear()
            return original
        }
    }

    // Keep the last conclusive report across separate left/right notifications.
    class Tracker {
        private var last: Target? = null

        private var leftDocked = false
        private var rightDocked = false
        @Volatile var revision = 0L
            private set

        @Synchronized fun reset() {
            last = null
            leftDocked = false
            rightDocked = false
            revision++
        }

        // On X3 the bud left in the case powers down about 4 s after the lid closes.
        // A disconnect alone cannot establish that it was in the case.
        @Synchronized fun current(status: WearStatus): Target? = target(status.copy(
            left = if (leftDocked && status.left == WearState.DISCONNECTED) WearState.IN_CASE else status.left,
            right = if (rightDocked && status.right == WearState.DISCONNECTED) WearState.IN_CASE else status.right,
        ))

        @Synchronized fun update(status: WearStatus): Target? {
            if (status.left != WearState.DISCONNECTED) leftDocked = status.left == WearState.IN_CASE
            if (status.right != WearState.DISCONNECTED) rightDocked = status.right == WearState.IN_CASE
            val next = current(status) ?: return null
            if (next != last) revision++
            val previous = last
            last = next
            return next.takeIf { previous != null && it != previous }
        }
    }
}
