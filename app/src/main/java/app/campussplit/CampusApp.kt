package app.campussplit

import android.app.Application
import app.campussplit.data.AppDatabase
import app.campussplit.data.SettingsStore
import app.campussplit.data.SplitRepository
import app.campussplit.vpn.NetworkProbe

class CampusApp : Application() {
    lateinit var repository: SplitRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = SplitRepository(AppDatabase.get(this), SettingsStore(this))
        NetworkProbe.start(this)
    }
}
