package com.snap.downloader

import android.app.Application
import com.snap.downloader.download.SnapDownloader

class SnapApp : Application() {
    override fun onCreate() {
        super.onCreate()
        SnapDownloader.attach(this)
    }
}
