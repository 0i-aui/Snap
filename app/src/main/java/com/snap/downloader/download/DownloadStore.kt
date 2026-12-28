package com.snap.downloader.download

import java.io.File

/** Tiny JSON-backed store for the queue; the app keeps state in memory and mirrors it here. */
class DownloadStore(private val file: File) {

    fun file(): File = file

    fun load(): List<DownloadItem> {
        if (!file.exists()) return emptyList()
        val raw = runCatching { file.readText() }.getOrElse { "" }
        return DownloadItem.listFromJson(raw)
    }

    fun save(items: List<DownloadItem>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(DownloadItem.listToJson(items))
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }
}
