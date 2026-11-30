package app.campussplit.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        AppRuleEntity::class,
        DomainRuleEntity::class,
        NodeEntity::class,
        DailyCounterEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun appRules(): AppRuleDao
    abstract fun domainRules(): DomainRuleDao
    abstract fun nodes(): NodeDao
    abstract fun counters(): CounterDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "campussplit.db",
                ).build().also { instance = it }
            }
        }
    }
}
