package com.meh.ai.assistant.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.meh.ai.inference.local.LocalInferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException

class LocalModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.noBackupFilesDir, "local-inference")
    private val preferences = appContext.getSharedPreferences("local-inference", Context.MODE_PRIVATE)
    val file = File(directory, "model.gguf")

    fun displayName(): String? = if (file.isFile) {
        preferences.getString("display_name", null) ?: file.name
    } else {
        null
    }

    suspend fun import(uri: Uri): String = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val label = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.takeIf { it.isNotBlank() } ?: file.name

        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Could not create model directory")
        val pendingFile = File.createTempFile("import-", ".tmp", directory)
        try {
            val source = resolver.openInputStream(uri) ?: throw IOException("Could not open model")
            DataInputStream(source.buffered()).use { input ->
                val magic = ByteArray(4)
                try {
                    input.readFully(magic)
                } catch (_: EOFException) {
                    throw InvalidGgufException()
                }
                if (!magic.contentEquals("GGUF".encodeToByteArray())) throw InvalidGgufException()
                val importing = currentCoroutineContext()
                pendingFile.outputStream().buffered().use { output ->
                    output.write(magic)
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        importing.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            LocalInferenceEngine(pendingFile).use { it.prepare() }
            currentCoroutineContext().ensureActive()
            if (!pendingFile.renameTo(file)) throw IOException("Could not install model")
            preferences.edit().putString("display_name", label).apply()
            label
        } finally {
            pendingFile.delete()
        }
    }
}

internal class InvalidGgufException : IOException()
