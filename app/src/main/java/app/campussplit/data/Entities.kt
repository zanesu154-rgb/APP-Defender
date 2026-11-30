package app.campussplit.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_rules")
data class AppRuleEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val policy: String,
)

@Entity(tableName = "domain_rules")
data class DomainRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val raw: String,
    val kind: String,
    val value: String,
    val policy: String,
)

@Entity(tableName = "nodes")
data class NodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val protocol: String,
    val server: String,
    val port: Int,
    val endpoint: Boolean,
    val configJson: String,
    val selected: Boolean,
)

@Entity(tableName = "daily_counters")
data class DailyCounterEntity(
    @PrimaryKey val day: String,
    val campusDirect: Int,
    val blockedFallback: Int,
)
