package com.pluszone.gamecounter.data.database

import androidx.room.TypeConverter
import com.pluszone.gamecounter.core.domain.*

class RoomConverters {
    @TypeConverter fun fromActivityType(value: ActivityType): String = value.name
    @TypeConverter fun toActivityType(value: String): ActivityType = ActivityType.valueOf(value)

    @TypeConverter fun fromBillingMode(value: BillingMode): String = value.name
    @TypeConverter fun toBillingMode(value: String): BillingMode = BillingMode.valueOf(value)

    @TypeConverter fun fromActiveBillingMode(value: ActiveBillingMode): String = value.name
    @TypeConverter fun toActiveBillingMode(value: String): ActiveBillingMode = ActiveBillingMode.valueOf(value)

    @TypeConverter fun fromSessionStatus(value: SessionStatus): String = value.name
    @TypeConverter fun toSessionStatus(value: String): SessionStatus = SessionStatus.valueOf(value)

    @TypeConverter fun fromRoundingPolicy(value: RoundingPolicy): String = value.name
    @TypeConverter fun toRoundingPolicy(value: String): RoundingPolicy = RoundingPolicy.valueOf(value)

    @TypeConverter fun fromPlayerMode(value: PlayerMode): String = value.name
    @TypeConverter fun toPlayerMode(value: String): PlayerMode = PlayerMode.valueOf(value)

    @TypeConverter fun fromLoserPaysTarget(value: LoserPaysTarget): String = value.name
    @TypeConverter fun toLoserPaysTarget(value: String): LoserPaysTarget = LoserPaysTarget.valueOf(value)

    @TypeConverter fun fromExtraCategory(value: ExtraCategory): String = value.name
    @TypeConverter fun toExtraCategory(value: String): ExtraCategory = ExtraCategory.valueOf(value)

    @TypeConverter fun fromErpSyncStatus(value: ErpSyncStatus): String = value.name
    @TypeConverter fun toErpSyncStatus(value: String): ErpSyncStatus = ErpSyncStatus.valueOf(value)

    @TypeConverter fun fromErpConflictPolicy(value: ErpConflictPolicy): String = value.name
    @TypeConverter fun toErpConflictPolicy(value: String): ErpConflictPolicy = ErpConflictPolicy.valueOf(value)
}
