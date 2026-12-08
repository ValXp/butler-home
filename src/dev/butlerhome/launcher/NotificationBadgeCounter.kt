package dev.butlerhome.launcher

/** Normalized fields from an active Android notification used to compute app badge counts. */
internal data class BadgeNotification(
    val packageName: String,
    val isOngoing: Boolean = false,
    val isForegroundService: Boolean = false,
    val isGroupSummary: Boolean = false,
    val isTransport: Boolean = false,
    val canShowBadge: Boolean = true,
    val isSuspended: Boolean = false,
    val isMinImportance: Boolean = false,
    val number: Int = 0
)

/** Pure badge-counting and shortcut aggregation helpers. */
internal object NotificationBadgeCounter {
    fun count(
        notifications: Iterable<BadgeNotification>,
        excludedPackage: String = ""
    ): Map<String, Int> {
        val totals = LinkedHashMap<String, Int>()
        for (item in notifications) {
            if (item.packageName.isBlank() || item.packageName == excludedPackage) continue
            if (
                item.isOngoing ||
                item.isForegroundService ||
                item.isGroupSummary ||
                item.isTransport ||
                !item.canShowBadge ||
                item.isSuspended ||
                item.isMinImportance
            ) {
                continue
            }
            val add = if (item.number > 0) item.number else 1
            val current = totals[item.packageName] ?: 0
            val next = (current.toLong() + add.toLong()).coerceAtMost(Int.MAX_VALUE.toLong())
            totals[item.packageName] = next.toInt()
        }
        return totals
    }

    fun countForShortcut(
        key: String,
        folders: Map<String, HomeStore.Folder>,
        packageCounts: Map<String, Int>
    ): Int {
        val folder = folders[key]
        if (folder != null) {
            val seenPackages = HashSet<String>()
            var total = 0L
            for (member in folder.members) {
                val pkg = packageNameOf(member)
                if (pkg.isEmpty() || !seenPackages.add(pkg)) continue
                total += (packageCounts[pkg] ?: 0).toLong()
            }
            return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        val pkg = packageNameOf(key)
        return if (pkg.isEmpty()) 0 else packageCounts[pkg] ?: 0
    }

    fun packageNameOf(component: String): String = component.substringBefore('/')

    fun formatCount(count: Int): String = if (count <= 0) "" else count.toString()
}
