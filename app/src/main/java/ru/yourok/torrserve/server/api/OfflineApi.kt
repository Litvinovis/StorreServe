package ru.yourok.torrserve.server.api

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import ru.yourok.torrserve.utils.Net

object OfflineApi {
    private val versionPattern = Regex("StorreServer(?:\\.| v\\.)([0-9]+)(?:\\.[0-9]+)*", RegexOption.IGNORE_CASE)

    fun major(version: String): Int? =
        versionPattern.matchEntire(version.trim())?.groupValues?.get(1)?.toIntOrNull()

    data class FileStatus(val state: String, val loaded: Long, val size: Long, val error: String?)
    data class LibraryEntry(
        val hash: String, val title: String, val index: Int, val path: String,
        val size: Long, val whole: Boolean, val viewed: Boolean
    )
    data class Quota(val used: Long, val free: Long, val dir: String)

    private val gson = Gson()

    fun request(
        action: String,
        hash: String? = null,
        enable: Boolean? = null,
        index: Int? = null,
        indices: List<Int>? = null
    ): JsonObject {
        val body = call("/torrents", action) {
            hash?.let { addProperty("hash", it) }
            enable?.let { addProperty("enable", it) }
            index?.let { addProperty("index", it) }
            indices?.let { add("indices", gson.toJsonTree(it)) }
        }
        return if (body.isBlank()) JsonObject() else JsonParser.parseString(body).asJsonObject
    }

    fun files(hash: String): Map<Int, FileStatus> =
        request("offline_files", hash).entrySet().associate { (id, value) ->
            id.toInt() to gson.fromJson(value, FileStatus::class.java)
        }

    fun library(): List<LibraryEntry> =
        gson.fromJson(call("/torrents", "offline_library"), Array<LibraryEntry>::class.java)
            ?.toList().orEmpty()

    fun quota(): Quota = gson.fromJson(request("offline_quota"), Quota::class.java)

    fun settings(): JsonObject = JsonParser.parseString(call("/settings", "get")).asJsonObject

    fun saveSettings(values: JsonObject, move: Boolean) {
        val merged = settings()
        values.entrySet().forEach { (key, value) -> merged.add(key, value) }
        call("/settings", "set", if (move) 1_800_000 else null) {
            add("sets", merged)
            addProperty("move_offline", move)
        }
    }

    private fun call(
        path: String, action: String, timeout: Int? = null, fields: JsonObject.() -> Unit = {}
    ): String {
        val request = JsonObject().apply {
            addProperty("action", action)
            fields()
        }
        return Net.postAuth(Net.getHostUrl(path), request.toString(), timeout, includeError = true)
    }
}
