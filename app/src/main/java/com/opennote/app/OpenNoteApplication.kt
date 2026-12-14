package com.opennote.app

import android.app.Application

class OpenNoteApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        if (openNoteProcessName(this) == packageName) PdfImportClient.cleanAbandoned(cacheDir)
    }
}

internal fun openNoteProcessName(context: android.content.Context): String =
    if (android.os.Build.VERSION.SDK_INT >= 28) Application.getProcessName()
    else context.getSystemService(android.app.ActivityManager::class.java).runningAppProcesses.orEmpty()
        .firstOrNull { it.pid == android.os.Process.myPid() }?.processName.orEmpty()
