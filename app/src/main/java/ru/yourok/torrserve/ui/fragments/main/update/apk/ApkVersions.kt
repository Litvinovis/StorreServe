package ru.yourok.torrserve.ui.fragments.main.update.apk

class ApkVersions : ArrayList<ApkVersion>()

data class ApkVersion(
    val desc: String,
    val link: String,
    val version: String,
    val versionInt: Int
)

internal data class GithubRelease(
    val tag_name: String?,
    val body: String?,
    val assets: List<GithubReleaseAsset>?
)

internal data class GithubReleaseAsset(
    val name: String?,
    val browser_download_url: String?
)
