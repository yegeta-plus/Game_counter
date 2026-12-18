package com.pluszone.gamecounter.core.domain

enum class ActivityType(val label: String) {
    FC("FC"),
    GTA("GTA"),
    CAR("Car"),
    VR("VR"),
    CUSTOM("Custom")
}

enum class BillingMode(val label: String) {
    GAME("Per Game"),
    TIME("Timed"),
    BOTH("Game & Time")
}

enum class ActiveBillingMode(val label: String) {
    GAME("Per Game"),
    TIME("Timed")
}

enum class SessionStatus(val label: String, val isActive: Boolean) {
    IDLE("Idle", false),
    RUNNING("Running", true),
    PAUSED("Paused", true),
    ALARM_DUE("Alarm Due", true),
    FINISHED("Finished", false),
    PAID("Paid", false),
    PARTIALLY_PAID("Partially Paid", false),
    UNPAID("Unpaid", false)
}

enum class RoundingPolicy(val label: String, val description: String) {
    ROUND_UP("Round Up Interval", "Any started interval charges a full interval (e.g. 11m = 2 intervals)."),
    ROUND_NEAREST("Nearest Interval", "Rounds to the nearest configured billing interval."),
    FLOOR("Completed Intervals Only", "Charges only fully completed intervals."),
    EXACT_PRO_RATA("Exact Pro-Rata", "Calculates exact proportional charge down to the second.")
}

enum class PlayerMode(val label: String) {
    SINGLE_PLAYER("Single Player"),
    MULTIPLAYER("Multiplayer")
}

enum class LoserPaysTarget(val label: String) {
    NONE("Standard"),
    PLAYER_A("Player A Pays"),
    PLAYER_B("Player B Pays"),
    ALL_PLAYERS("All Players Split")
}

enum class ExtraCategory(val label: String) {
    SNACK("Snack"),
    DRINK("Drink"),
    EXTRA_FEE("Extra Fee"),
    CUSTOM("Custom")
}

enum class ErpSyncStatus(val label: String) {
    DISCONNECTED("Disconnected"),
    IDLE("Connected"),
    PENDING("Pending Sync"),
    SYNCED("Synced"),
    FAILED("Sync Failed")
}

enum class ErpConflictPolicy(val label: String) {
    LOCAL_AUTHORITATIVE("Local Room DB Authoritative")
}

enum class ReportRange(val label: String) {
    TODAY("Today"),
    CUSTOM("Custom Range"),
    ALL_TIME("All Time")
}
