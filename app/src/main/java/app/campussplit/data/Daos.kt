package app.campussplit.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules")
    fun observe(): Flow<List<AppRuleEntity>>

    @Query("SELECT * FROM app_rules")
    suspend fun all(): List<AppRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: AppRuleEntity)

    @Query("DELETE FROM app_rules WHERE packageName = :packageName")
    suspend fun delete(packageName: String)
}

@Dao
interface DomainRuleDao {
    @Query("SELECT * FROM domain_rules ORDER BY id")
    fun observe(): Flow<List<DomainRuleEntity>>

    @Query("SELECT * FROM domain_rules ORDER BY id")
    suspend fun all(): List<DomainRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: DomainRuleEntity): Long

    @Query("DELETE FROM domain_rules WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM domain_rules WHERE raw = :raw AND policy = :policy LIMIT 1")
    suspend fun find(raw: String, policy: String): DomainRuleEntity?
}

@Dao
interface NodeDao {
    @Query("SELECT * FROM nodes ORDER BY id DESC")
    fun observe(): Flow<List<NodeEntity>>

    @Query("SELECT * FROM nodes WHERE selected = 1 LIMIT 1")
    suspend fun selected(): NodeEntity?

    @Insert
    suspend fun insert(node: NodeEntity): Long

    @Query("DELETE FROM nodes WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE nodes SET selected = 0")
    suspend fun clearSelected()

    @Query("UPDATE nodes SET selected = 1 WHERE id = :id")
    suspend fun markSelected(id: Long)

    @Query("SELECT COUNT(*) FROM nodes")
    suspend fun count(): Int
}

@Dao
interface CounterDao {
    @Query("SELECT * FROM daily_counters WHERE day = :day LIMIT 1")
    fun observe(day: String): Flow<DailyCounterEntity?>

    @Query("SELECT * FROM daily_counters WHERE day = :day LIMIT 1")
    suspend fun get(day: String): DailyCounterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: DailyCounterEntity)
}
