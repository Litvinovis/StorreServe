package ru.yourok.torrserve.ui.activities.play

import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.yourok.torrserve.R
import ru.yourok.torrserve.app.App
import ru.yourok.torrserve.server.api.Api
import ru.yourok.torrserve.server.api.OfflineApi
import ru.yourok.torrserve.server.api.Viewed
import ru.yourok.torrserve.server.models.torrent.Torrent
import ru.yourok.torrserve.server.models.torrent.FileStat
import ru.yourok.torrserve.settings.Settings
import ru.yourok.torrserve.ui.activities.play.players.Players
import ru.yourok.torrserve.ui.dialogs.PlayersDialog
import ru.yourok.torrserve.ui.fragments.play.TorrentFilesFragment
import ru.yourok.torrserve.utils.TorrentHelper

object Play {

    var tmpPlayerPackage: String? = null

    fun PlayActivity.play(save: Boolean) {
        infoFragment.show(this, R.id.info_container)
        lifecycleScope.launch(Dispatchers.IO) {
            showProgress(-1)
            torrentSave = save

            val torrent: Torrent
            try {
                val torr = addTorrent(torrentHash, torrentLink, torrentTitle, torrentPoster, torrentCategory, torrentData, torrentSave)
                    ?: let {
                        error(ErrLoadTorrent)
                        return@launch
                    }
                val existing = if (isOfflineReady(torr, torrentFileIndex)) {
                    if (!torr.file_stats.isNullOrEmpty()) torr
                    else runCatching {
                        val saved = OfflineApi.library().filter { it.hash.equals(torr.hash, ignoreCase = true) }
                        torr.copy(file_stats = saved.map { FileStat(it.index, it.path, it.size) })
                            .takeIf { !it.file_stats.isNullOrEmpty() }
                    }.getOrNull()
                } else null
                infoFragment.startInfo(torr.hash)
                if (torrentHash.isEmpty() && torr.hash.isNotBlank()) // store hash for Api.dropTorrent on close
                    torrentHash = torr.hash
                torrent = existing ?: TorrentHelper.waitFiles(torr.hash) ?: let {
                    error(ErrLoadTorrentInfo)
                    return@launch
                }
            } catch (e: Exception) {
                e.message?.let { App.toast(it, true) }
                delay(App.LONG_TOAST_DURATION.toLong())
                return@launch
            }

            val viewed = try {
                Api.listViewed(torrent.hash)
            } catch (_: Exception) {
                emptyList()
            }
            val files = TorrentHelper.getPlayableFiles(torrent)

            if (intent.hasExtra("FileTemplate") && torrentFileIndex == -1) // For lostfilm app
                torrentFileIndex = SerialFilter.filter(intent, files)

            lifecycleScope.launch {
                when {
                    torrentFileIndex > 0 -> {
                        if (TorrentHelper.findFile(torrent, torrentFileIndex) == null) {
                            error(ErrLoadTorrentFiles)
                        } else {
                            lifecycleScope.launch { streamTorrent(torrent, torrentFileIndex) }
                        }
                    }

                    files.isEmpty() -> {
                        error(ErrLoadTorrentFiles)
                    }

                    files.size == 1 -> {
                        torrentFileIndex = 0
                        lifecycleScope.launch {
                            streamTorrent(torrent, files.first().id)
                        }
                    }

                    else -> {
                        hideProgress()
                        TorrentFilesFragment().showTorrent(this@play, torrent, viewed) { file ->
                            torrentFileIndex = TorrentHelper.findIndex(torrent, file)
                            lifecycleScope.launch {
                                streamTorrent(torrent, file.id)
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Playback result callback provided by the app that called TorrServe: the first [PendingIntent] extra,
     * whatever its key, so it can be forwarded to any player.
     */
    private fun playbackCallback(intent: Intent): PendingIntent? {
        val extras = intent.extras ?: return null
        return try {
            // untyped get: the typed getter logs a ClassCastException for every extra of another type
            @Suppress("DEPRECATION")
            extras.keySet().firstNotNullOfOrNull { extras.get(it) as? PendingIntent }
        } catch (e: Exception) { // extras with classes unknown to TorrServe can't be unparcelled
            Log.w("Play", "unable to read intent extras", e)
            null
        }
    }

    private fun isOfflineReady(torrent: Torrent, index: Int): Boolean {
        if (torrent.offline_state == "ready") return true
        return index > 0 && runCatching {
            (OfflineApi.major(Api.echo()) ?: 0) >= 5 &&
                OfflineApi.files(torrent.hash)[index]?.state == "ready"
        }.getOrDefault(false)
    }

    private suspend fun PlayActivity.streamTorrent(torrent: Torrent, index: Int) {
        var torr = torrent
        var viewed = emptyList<Viewed>()

        withContext(Dispatchers.IO) {
            if (!isOfflineReady(torr, index)) {
                TorrentHelper.preloadTorrent(torr, index)
                delay(200)
                torr = runCatching { Api.getTorrent(torr.hash) }.getOrDefault(torr)
                while (torr.stat == TorrentHelper.T_STATE_PRELOAD) {
                    delay(1000)
                    torr = runCatching { Api.getTorrent(torr.hash) }.getOrDefault(torr)
                }
            }
            // read before the player starts streaming: TorrServer resets the timecode on stream
            viewed = try {
                Api.listViewed(torr.hash)
            } catch (_: Exception) {
                emptyList()
            }
        }

        val callback = playbackCallback(intent)
        var playerIntent: Intent? = null
        try {
            if (tmpPlayerPackage != null) {
                playerIntent = Players.getIntent(torr, index, tmpPlayerPackage, callback, viewed)
                tmpPlayerPackage = null
            } else if (Settings.getPlayer().isEmpty()) {
                // show chooser
                PlayersDialog.show(this, torr, index) { player ->
                    playerIntent = Players.getIntent(torr, index, player, callback, viewed)
                    //if (BuildConfig.DEBUG) Log.d("*****", "Player intent: ${playerIntent?.toUri(0)}")
                    playerIntent?.let {
                        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        try {
                            App.context.startActivity(it)
                            successful(it)
                        } catch (e: Exception) {
                            error(ErrProcessIntent)
                        }
                    }
                }
            } else
                playerIntent = Players.getIntent(torr, index, null, callback, viewed)
        } catch (e: Exception) {
            e.message?.let { App.toast(it) }
        }
        //if (BuildConfig.DEBUG) Log.d("*****", "Player intent: ${playerIntent?.toUri(0)}")
        playerIntent?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                App.context.startActivity(it)
                successful(it)
            } catch (e: Exception) {
                error(ErrProcessIntent)
            }
        }
    }
}