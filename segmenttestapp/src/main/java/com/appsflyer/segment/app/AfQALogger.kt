package com.appsflyer.segment.app

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/** Dual logcat + files/af_qa_logs.txt logger for the scenario runner. */
object AfQALogger {
    private const val TAG = "AF_QA"
    private const val FILE_NAME = "af_qa_logs.txt"

    private val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var logFile: File? = null

    fun reset(context: Context) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        logFile = file
        executor.submit {
            runCatching { file.writeText("") }
        }.get()
    }

    fun log(message: String) {
        Log.i(TAG, message)
        val file = logFile ?: return
        executor.execute {
            runCatching { file.appendText("$message\n") }
        }
    }
}
