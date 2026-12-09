package io.github.schnubbirunkel.boardshelf

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room.InvalidationTracker
import kotlinx.coroutines.launch
import io.github.schnubbirunkel.boardshelf.data.AppDatabase
import io.github.schnubbirunkel.boardshelf.data.Repository
import io.github.schnubbirunkel.boardshelf.data.SettingsStore
import io.github.schnubbirunkel.boardshelf.net.BggApi
import io.github.schnubbirunkel.boardshelf.net.WikiApi
import io.github.schnubbirunkel.boardshelf.net.createHttpClient
import io.github.schnubbirunkel.boardshelf.sync.DriveBackup
import io.github.schnubbirunkel.boardshelf.ui.box3d.TextureCache
import io.github.schnubbirunkel.boardshelf.update.AppUpdater
import io.github.schnubbirunkel.boardshelf.util.AppFiles

class BoardshelfApp : Application() {
    lateinit var repository: Repository
        private set
    lateinit var textures: TextureCache
        private set
    lateinit var updater: AppUpdater
        private set
    lateinit var drive: DriveBackup
        private set

    override fun onCreate() {
        super.onCreate()
        val settings = SettingsStore(this)
        val http = createHttpClient()
        val files = AppFiles(this)
        repository = Repository(
            context = this,
            db = AppDatabase.create(this),
            files = files,
            http = http,
            bgg = BggApi(http) { settings.current.bggToken.ifBlank { BuildConfig.BGG_TOKEN } },
            products = io.github.schnubbirunkel.boardshelf.net.ProductApi(http) { settings.current.gameUpcKey },
            ai = io.github.schnubbirunkel.boardshelf.net.AiVision(http) { settings.current },
            wiki = WikiApi(http),
            settings = settings,
        )
        textures = TextureCache(this, files)
        updater = AppUpdater(this, http)
        drive = DriveBackup(this, repository, http)

        // Google Drive backup: remember changes, upload them when the app is left, check for newer data on start.
        repository.db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(
            arrayOf("shelves", "games", "save_states", "save_state_photos", "manuals")
        ) {
            override fun onInvalidated(tables: Set<String>) = drive.markDirty()
        })
        // after a restore (e.g. from the tablet), spread the boxes over the boards of this screen
        if (settings.reflowPending) kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { drive.withoutUpload { repository.reflowAfterImportIfNeeded() } }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = drive.onForeground()
            override fun onStop(owner: LifecycleOwner) = drive.onBackground()
        })
    }
}
