package dev.butlerhome.launcher

/** Verifies notification badge filtering, number summing, folder aggregation, and formatting. */
fun main() {
    val entries = listOf(
        BadgeNotification(packageName = "com.chat.app", number = 0),
        BadgeNotification(packageName = "com.chat.app", number = 3),
        BadgeNotification(packageName = "com.chat.app", isGroupSummary = true, number = 4),
        BadgeNotification(packageName = "com.chat.app", isOngoing = true, number = 1),
        BadgeNotification(packageName = "com.mail.app", number = 12),
        BadgeNotification(packageName = "com.mail.app", isForegroundService = true, number = 1),
        BadgeNotification(packageName = "com.music.app", isTransport = true, number = 1),
        BadgeNotification(packageName = "com.silent.app", canShowBadge = false, number = 5),
        BadgeNotification(packageName = "com.suspended.app", isSuspended = true, number = 2),
        BadgeNotification(packageName = "com.low.app", isMinImportance = true, number = 2),
        BadgeNotification(packageName = "dev.butlerhome.launcher", number = 7),
        BadgeNotification(packageName = "", number = 1)
    )
    val counts = NotificationBadgeCounter.count(
        entries,
        excludedPackage = "dev.butlerhome.launcher"
    )
    check(counts == mapOf("com.chat.app" to 4, "com.mail.app" to 12)) {
        "Unexpected counts: $counts"
    }

    val folders = mapOf(
        "folder:comms" to HomeStore.Folder(
            "Comms",
            mutableListOf(
                "com.chat.app/.Main",
                "com.chat.app/.Secondary",
                "com.mail.app/.Inbox",
                "com.none.app/.Main"
            )
        )
    )
    check(NotificationBadgeCounter.countForShortcut("com.chat.app/.Main", folders, counts) == 4)
    check(NotificationBadgeCounter.countForShortcut("com.mail.app/.Inbox", folders, counts) == 12)
    check(NotificationBadgeCounter.countForShortcut("com.none.app/.Main", folders, counts) == 0)
    // Distinct package summing avoids double-counting two activities from com.chat.app.
    check(NotificationBadgeCounter.countForShortcut("folder:comms", folders, counts) == 16)

    check(NotificationBadgeCounter.formatCount(0) == "")
    check(NotificationBadgeCounter.formatCount(-1) == "")
    check(NotificationBadgeCounter.formatCount(1) == "1")
    check(NotificationBadgeCounter.formatCount(42) == "42")
    check(NotificationBadgeCounter.formatCount(128) == "128")

    println("Passed notification badge filtering, folder summing, and formatting tests.")
}
