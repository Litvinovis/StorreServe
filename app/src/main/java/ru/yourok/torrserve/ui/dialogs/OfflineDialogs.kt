package ru.yourok.torrserve.ui.dialogs

import android.content.DialogInterface.BUTTON_NEGATIVE
import android.content.DialogInterface.BUTTON_POSITIVE
import android.content.Intent
import android.text.InputType
import android.text.format.Formatter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.yourok.torrserve.R
import ru.yourok.torrserve.server.api.Api
import ru.yourok.torrserve.server.api.OfflineApi
import ru.yourok.torrserve.server.models.torrent.FileStat
import ru.yourok.torrserve.server.models.torrent.Torrent
import ru.yourok.torrserve.ui.activities.play.PlayActivity
import ru.yourok.torrserve.utils.TorrentHelper

object OfflineDialogs {
    private val seasonPattern = Regex("""(?:\bS(\d+)E\d+|\bSeason[ ._-]+(\d+)|Сезон[ ._-]+(\d+))""", RegexOption.IGNORE_CASE)

    fun supported(version: String) = (OfflineApi.major(version) ?: 0) >= 5

    private fun <T> load(activity: FragmentActivity, work: () -> T, done: (T) -> Unit) {
        activity.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { work() }
                if (!activity.isFinishing) done(result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!activity.isFinishing) message(activity, R.string.offline, error.localizedMessage.orEmpty())
            }
        }
    }

    private fun message(activity: FragmentActivity, title: Int, text: String) {
        AlertDialog.Builder(activity).setTitle(title).setMessage(text)
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun options(activity: FragmentActivity, title: CharSequence, actions: List<Pair<CharSequence, () -> Unit>>) {
        AlertDialog.Builder(activity).setTitle(title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, item -> actions[item].second() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun confirm(activity: FragmentActivity, question: Int, action: () -> Unit) {
        AlertDialog.Builder(activity).setMessage(question)
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun play(activity: FragmentActivity, hash: String, title: String, index: Int) {
        activity.startActivity(Intent(Intent.ACTION_VIEW, null, activity, PlayActivity::class.java).apply {
            putExtra("hash", hash)
            putExtra("title", title)
            putExtra("fileindex", index)
            putExtra("action", "play")
        })
    }

    fun library(activity: FragmentActivity): Unit = load(activity, OfflineApi::library) { entries ->
        if (entries.isEmpty()) {
            message(activity, R.string.offline_library, activity.getString(R.string.offline_empty))
        } else {
            options(activity, activity.getString(R.string.offline_library), entries.sortedWith(compareBy({ it.title.lowercase() }, { it.index })).map { entry ->
                val name = entry.path.substringAfterLast('/')
                val size = Formatter.formatFileSize(activity, entry.size)
                val viewed = if (entry.viewed) " · ✓" else ""
                val label = "${entry.title}\n$name · $size$viewed"
                label to {
                    options(activity, name, listOf(
                        activity.getString(R.string.offline_play) to { play(activity, entry.hash, entry.title, entry.index) },
                        activity.getString(R.string.offline_delete) to {
                            confirm(activity, if (entry.whole) R.string.offline_delete_whole else R.string.offline_delete_file) {
                                val request = if (entry.whole) "offline" else "offline_file_remove"
                                load(activity, { OfflineApi.request(request, entry.hash, false, entry.index) }) { library(activity) }
                            }
                        }
                    ))
                }
            })
        }
    }

    fun torrent(activity: FragmentActivity, hash: String): Unit = load(activity, {
        require(supported(Api.echo())) { activity.getString(R.string.offline_unsupported) }
        val torrent = Api.getTorrent(hash)
        val statuses = OfflineApi.files(hash)
        val next = OfflineApi.request("offline_auto_next", hash).get("enabled").asBoolean
        val viewed = runCatching { Api.listViewed(hash).map { it.file_index }.toSet() }.getOrDefault(emptySet())
        val saved = if (torrent.file_stats.isNullOrEmpty() && statuses.values.any { it.state == "ready" }) {
            OfflineApi.library().filter { it.hash.equals(hash, ignoreCase = true) }
                .map { FileStat(it.index, it.path, it.size) }
        } else emptyList()
        TorrentOffline(torrent, statuses, next, viewed, saved)
    }) { (torrent, statuses, next, viewed, saved) ->
        val files = TorrentHelper.getPlayableFiles(torrent).ifEmpty {
            if (statuses.values.any { it.state == "ready" }) saved
            else emptyList()
        }
        val actions = mutableListOf<Pair<CharSequence, () -> Unit>>()
        fun add(label: Int, action: () -> Unit) { actions.add(activity.getString(label) to action) }
        fun change(action: String, enable: Boolean? = null) {
            load(activity, { OfflineApi.request(action, hash, enable) }) { torrent(activity, hash) }
        }

        when (torrent.offline_state) {
            "ready" -> {
                add(R.string.offline_delete) {
                    confirm(activity, R.string.offline_delete_whole) { change("offline", false) }
                }
            }
            "downloading" -> add(R.string.offline_pause) { change("offline_pause") }
            "paused", "error" -> add(R.string.offline_resume) { change("offline_resume") }
            else -> add(R.string.offline_download_whole) { change("offline", true) }
        }
        if (torrent.offline_state in setOf("downloading", "paused", "error")) {
            add(R.string.offline_cancel_download) {
                confirm(activity, R.string.offline_cancel_download) { change("offline", false) }
            }
        }
        if (!torrent.offline_state.isNullOrEmpty()) {
            add(if (torrent.offline_pinned) R.string.offline_unpin else R.string.offline_pin) {
                change("offline_pin", !torrent.offline_pinned)
            }
        }
        if (files.isEmpty() && torrent.offline_state != "ready") {
            add(R.string.offline_wait_files) {
                val progress = AlertDialog.Builder(activity).setMessage(R.string.offline_diag_metadata)
                    .setNegativeButton(android.R.string.cancel, null).show()
                val job = activity.lifecycleScope.launch {
                    val found = try {
                        withContext(Dispatchers.IO) { TorrentHelper.waitFiles(hash)?.file_stats?.isNotEmpty() == true }
                    } finally {
                        if (progress.isShowing) progress.dismiss()
                    }
                    if (!activity.isFinishing && found) torrent(activity, hash)
                    else if (!activity.isFinishing) message(activity, R.string.offline, activity.getString(R.string.offline_files_unavailable))
                }
                progress.setOnCancelListener { job.cancel() }
                progress.getButton(BUTTON_NEGATIVE).setOnClickListener { progress.cancel() }
            }
        }
        if (files.isNotEmpty()) {
            add(R.string.offline_files) { fileMenu(activity, hash, torrent.title, files, statuses, viewed, torrent.offline_state == "ready") }
            val available = files.filter { statuses[it.id]?.state !in setOf("ready", "downloading") }
            if (torrent.offline_state != "ready" && available.isNotEmpty()) {
                add(R.string.offline_select_files) { selectFiles(activity, hash, available) }
                available.groupBy { file ->
                    seasonPattern.find(file.path)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.toIntOrNull()
                }.filterKeys { it != null }.forEach { (season, episodes) ->
                    actions.add(activity.getString(R.string.offline_season, season) to {
                        confirm(activity, R.string.offline_download_season) { batch(activity, hash, episodes.map { it.id }) }
                    })
                }
            }
        }
        add(if (next) R.string.offline_next_off else R.string.offline_next_on) { change("offline_auto_next_set", !next) }
        add(R.string.offline_diagnostics) {
            val disk = Formatter.formatFileSize(activity, torrent.loaded_size.coerceAtLeast(0))
            val size = Formatter.formatFileSize(activity, torrent.torrent_size.coerceAtLeast(0))
            val speed = Formatter.formatFileSize(activity, torrent.download_speed.toLong().coerceAtLeast(0))
            val diagnostic = activity.getString(
                R.string.offline_diagnostics_details, disk, size, speed, torrent.active_peers,
                torrent.bit_rate ?: "—", torrent.duration_seconds?.toLong()?.toString() ?: "—"
            )
            val bitrate = torrent.bit_rate?.toDoubleOrNull()
                ?: torrent.duration_seconds?.takeIf { it > 0 }?.let { torrent.torrent_size * 8.0 / it }
                ?: 0.0
            val explanation = torrent.offline_error?.takeIf { it.isNotBlank() } ?: when {
                torrent.offline_state == "ready" -> null
                torrent.file_stats.isNullOrEmpty() && torrent.torrent_size <= 0 ->
                    activity.getString(R.string.offline_diag_metadata)
                torrent.active_peers == 0 && (torrent.offline_state == "downloading" || statuses.values.any { it.state == "downloading" }) ->
                    activity.getString(R.string.offline_diag_peers)
                torrent.active_peers > 0 && torrent.download_speed <= 0 ->
                    activity.getString(R.string.offline_diag_idle)
                torrent.download_speed > 0 && bitrate > torrent.download_speed * 8 ->
                    activity.getString(R.string.offline_diag_slow)
                else -> null
            }
            message(activity, R.string.offline_diagnostics, listOfNotNull(diagnostic, explanation).joinToString("\n"))
        }
        add(R.string.offline_refresh) { torrent(activity, hash) }
        options(activity, "${torrent.title} · ${state(activity, torrent.offline_state)}", actions)
    }

    private data class TorrentOffline(
        val torrent: Torrent,
        val statuses: Map<Int, OfflineApi.FileStatus>,
        val next: Boolean,
        val viewed: Set<Int>,
        val saved: List<FileStat>
    )

    private fun state(activity: FragmentActivity, value: String?): String = activity.getString(when (value) {
        "ready" -> R.string.offline_ready
        "downloading" -> R.string.offline_downloading
        "paused" -> R.string.offline_paused
        "error" -> R.string.offline_error
        else -> R.string.offline_stream
    })

    private fun fileMenu(
        activity: FragmentActivity, hash: String, title: String, files: List<FileStat>,
        statuses: Map<Int, OfflineApi.FileStatus>, viewed: Set<Int>, whole: Boolean
    ) {
        options(activity, activity.getString(R.string.offline_files), files.map { file ->
            val status = statuses[file.id]
            val current = if (whole) "ready" else status?.state
            val progress = if (!whole && status?.state == "downloading" && status.size > 0) {
                " ${(status.loaded.toDouble() / status.size * 100).toInt().coerceIn(0, 100)}%"
            } else ""
            val name = file.path.substringAfterLast('/')
            val mark = if (file.id in viewed) " · ✓" else ""
            "$name\n${state(activity, current)}$progress$mark" to {
                val actions = mutableListOf<Pair<CharSequence, () -> Unit>>(
                    activity.getString(R.string.offline_play) to { play(activity, hash, title, file.id) }
                )
                fun change(action: String) {
                    load(activity, { OfflineApi.request(action, hash, index = file.id) }) { torrent(activity, hash) }
                }
                if (!whole || status?.state == "ready") {
                    when (status?.state) {
                        "ready" -> actions.add(activity.getString(R.string.offline_delete) to {
                            confirm(activity, R.string.offline_delete_file) { change("offline_file_remove") }
                        })
                        "downloading" -> actions.add(activity.getString(R.string.offline_cancel_download) to {
                            change("offline_file_remove")
                        })
                        else -> actions.add(activity.getString(R.string.offline_download) to { change("offline_file") })
                    }
                }
                status?.error?.takeIf { it.isNotBlank() }?.let { error ->
                    actions.add(activity.getString(R.string.offline_error) to { message(activity, R.string.offline_error, error) })
                }
                options(activity, name, actions)
            }
        })
    }

    private fun selectFiles(activity: FragmentActivity, hash: String, files: List<FileStat>) {
        val selected = BooleanArray(files.size)
        val dialog = AlertDialog.Builder(activity).setTitle(R.string.offline_select_files)
            .setMultiChoiceItems(files.map { it.path.substringAfterLast('/') }.toTypedArray(), selected) { dialog, item, checked ->
                selected[item] = checked
                (dialog as AlertDialog).getButton(BUTTON_POSITIVE).isEnabled = selected.any { it }
            }
            .setPositiveButton(R.string.offline_download) { _, _ ->
                batch(activity, hash, files.filterIndexed { index, _ -> selected[index] }.map { it.id })
            }
            .setNegativeButton(android.R.string.cancel, null).show()
        dialog.getButton(BUTTON_POSITIVE).isEnabled = false
    }

    private fun batch(activity: FragmentActivity, hash: String, ids: List<Int>) {
        load(activity, { OfflineApi.request("offline_files_download", hash, indices = ids) }) { response ->
            val errors = response.getAsJsonObject("errors")?.entrySet().orEmpty()
            if (errors.isEmpty()) torrent(activity, hash)
            else AlertDialog.Builder(activity).setTitle(R.string.offline_error)
                .setMessage(errors.joinToString("\n") { (id, error) -> "$id · ${error.asString}" })
                .setPositiveButton(android.R.string.ok) { _, _ -> torrent(activity, hash) }.show()
        }
    }

    fun settings(activity: FragmentActivity) = load(activity, { OfflineApi.settings() to OfflineApi.quota() }) { (settings, quota) ->
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val inset = (24 * resources.displayMetrics.density).toInt()
            setPadding(inset, 0, inset, 0)
        }
        fun field(label: Int, value: String, type: Int): EditText {
            val input = EditText(activity).apply {
                inputType = type
                setSingleLine(true)
                setText(value)
            }
            layout.addView(TextView(activity).apply { setText(label) })
            layout.addView(input)
            return input
        }
        val used = Formatter.formatFileSize(activity, quota.used)
        val free = if (quota.free >= 0) Formatter.formatFileSize(activity, quota.free) else "—"
        layout.addView(TextView(activity).apply { text = activity.getString(R.string.offline_usage, quota.dir, used, free) })
        val oldPath = settings.get("OfflineSavePath")?.asString.orEmpty()
        val path = field(R.string.offline_path, oldPath, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val max = field(R.string.offline_max, settings.get("OfflineMaxSize")?.asString ?: "0", InputType.TYPE_CLASS_NUMBER)
        val reserve = field(R.string.offline_reserve, settings.get("OfflineMinFreeSpace")?.asString ?: "0", InputType.TYPE_CLASS_NUMBER)
        val rotation = CheckBox(activity).apply {
            setText(R.string.offline_rotation)
            isChecked = settings.get("OfflineRotation")?.asBoolean == true
        }
        layout.addView(rotation)
        val dialog = AlertDialog.Builder(activity).setTitle(R.string.offline_settings)
            .setView(ScrollView(activity).apply { addView(layout) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.offline_save, null).show()
        dialog.getButton(BUTTON_POSITIVE).setOnClickListener {
            val newPath = path.text.toString().trim()
            val maxBytes = max.text.toString().toLongOrNull()?.takeIf { it >= 0 }
            val reserveBytes = reserve.text.toString().toLongOrNull()?.takeIf { it >= 0 }
            if (maxBytes == null || reserveBytes == null) {
                if (maxBytes == null) max.error = activity.getString(R.string.offline_invalid_size)
                if (reserveBytes == null) reserve.error = activity.getString(R.string.offline_invalid_size)
                return@setOnClickListener
            }
            val values = JsonObject().apply {
                addProperty("OfflineSavePath", newPath)
                addProperty("OfflineMaxSize", maxBytes)
                addProperty("OfflineMinFreeSpace", reserveBytes)
                addProperty("OfflineRotation", rotation.isChecked)
            }
            fun save(move: Boolean) {
                dialog.dismiss()
                val progress = AlertDialog.Builder(activity).setMessage(R.string.offline_saving)
                    .setCancelable(false).show()
                activity.lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { OfflineApi.saveSettings(values, move) }
                        if (!activity.isFinishing) message(activity, R.string.offline_settings, activity.getString(R.string.offline_saved))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (!activity.isFinishing) message(activity, R.string.offline_error, error.localizedMessage.orEmpty())
                    } finally {
                        progress.dismiss()
                    }
                }
            }
            if (newPath == oldPath) save(false)
            else AlertDialog.Builder(activity).setTitle(R.string.offline_path).setMessage(R.string.offline_migrate)
                .setPositiveButton(R.string.offline_move) { _, _ -> save(true) }
                .setNeutralButton(R.string.offline_keep) { _, _ -> save(false) }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }
}
