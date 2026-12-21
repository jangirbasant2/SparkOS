package com.deskbot.app.memory

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Storage abstraction decoupling [SparkMemoryManager] from Android Scoped Storage
 * so core persistence, search, and Fresh Start isolation run fast under JVM unit tests.
 */
interface MemoryStorageBackend {
    val folderDisplayPath: String
    val mirrorDisplayPath: String

    fun ensureInitialized()
    fun readText(relativePath: String): String?
    fun writeText(relativePath: String, content: String, mimeType: String = "text/plain"): Boolean
    fun appendLine(relativePath: String, line: String, mimeType: String = "text/plain"): Boolean
    fun listFiles(subDirectory: String): List<String>
    fun deleteFile(relativePath: String): Boolean
}

/**
 * Dual-write Android backend:
 * 1. Reliable app-private external mirror (`getExternalFilesDir("SparkMemory")`) for atomic reads/writes.
 * 2. User-accessible `Documents/SparkMemory/` directory via Scoped Storage MediaStore (API 29+)
 *    or public Documents directory (API < 29) so the user can browse Spark's memory files directly.
 */
class AndroidSparkMemoryStorage(context: Context) : MemoryStorageBackend {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver

    private val mirrorRoot: File = run {
        val ext = runCatching { appContext.getExternalFilesDir("SparkMemory") }.getOrNull()
        ext ?: File(appContext.filesDir, "SparkMemory")
    }

    override val folderDisplayPath: String = "Documents/SparkMemory"
    override val mirrorDisplayPath: String = mirrorRoot.absolutePath

    private val ioLock = Any()

    override fun ensureInitialized() {
        synchronized(ioLock) {
            runCatching {
                if (!mirrorRoot.exists()) mirrorRoot.mkdirs()
                val sessionsDir = File(mirrorRoot, "sessions")
                if (!sessionsDir.exists()) sessionsDir.mkdirs()
            }.onFailure {
                Log.w(TAG, "Failed creating mirror directories: ${it.message}")
            }
        }
    }

    override fun readText(relativePath: String): String? {
        synchronized(ioLock) {
            val file = File(mirrorRoot, relativePath)
            if (file.exists() && file.isFile) {
                return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
            }
            return readFromPublicDocuments(relativePath)
        }
    }

    override fun writeText(relativePath: String, content: String, mimeType: String): Boolean {
        synchronized(ioLock) {
            ensureInitialized()
            val mirrorOk = runCatching {
                val target = File(mirrorRoot, relativePath)
                target.parentFile?.let { if (!it.exists()) it.mkdirs() }
                target.writeText(content, Charsets.UTF_8)
                true
            }.onFailure {
                Log.e(TAG, "Failed writing mirror file $relativePath", it)
            }.getOrDefault(false)

            syncToPublicDocuments(relativePath, content, mimeType)
            return mirrorOk
        }
    }

    override fun appendLine(relativePath: String, line: String, mimeType: String): Boolean {
        synchronized(ioLock) {
            ensureInitialized()
            val updatedContent = runCatching {
                val target = File(mirrorRoot, relativePath)
                target.parentFile?.let { if (!it.exists()) it.mkdirs() }
                target.appendText(line + "\n", Charsets.UTF_8)
                target.readText(Charsets.UTF_8)
            }.onFailure {
                Log.e(TAG, "Failed appending line to $relativePath", it)
            }.getOrNull() ?: return false

            syncToPublicDocuments(relativePath, updatedContent, mimeType)
            return true
        }
    }

    override fun listFiles(subDirectory: String): List<String> {
        synchronized(ioLock) {
            val dir = File(mirrorRoot, subDirectory)
            if (!dir.exists() || !dir.isDirectory) return emptyList()
            val prefix = if (subDirectory.isBlank()) "" else "${subDirectory.trimEnd('/')}/"
            return dir.listFiles()
                ?.filter { it.isFile }
                ?.map { prefix + it.name }
                ?.sorted()
                ?: emptyList()
        }
    }

    override fun deleteFile(relativePath: String): Boolean {
        synchronized(ioLock) {
            val deletedMirror = runCatching { File(mirrorRoot, relativePath).delete() }.getOrDefault(false)
            deleteFromPublicDocuments(relativePath)
            return deletedMirror
        }
    }

    private fun splitPath(relativePath: String): Pair<String, String> {
        val norm = relativePath.replace('\\', '/').trimStart('/')
        val slash = norm.lastIndexOf('/')
        return if (slash <= 0) {
            "" to norm
        } else {
            norm.substring(0, slash) to norm.substring(slash + 1)
        }
    }

    private fun publicRelativeDir(subDir: String): String {
        val base = "${Environment.DIRECTORY_DOCUMENTS}/SparkMemory"
        return if (subDir.isBlank()) "$base/" else "$base/${subDir.trim('/')}/"
    }

    private fun safeMediaStoreMime(relativePath: String, requestedMime: String): String {
        return when {
            relativePath.endsWith(".json", ignoreCase = true) -> "application/json"
            relativePath.endsWith(".md", ignoreCase = true) -> "text/markdown"
            relativePath.endsWith(".jsonl", ignoreCase = true) -> "application/octet-stream"
            else -> requestedMime
        }
    }

    private fun syncToPublicDocuments(relativePath: String, content: String, mimeType: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val (subDir, fileName) = splitPath(relativePath)
                val relDir = publicRelativeDir(subDir)
                val relDirNoSlash = relDir.trimEnd('/')
                val collection = MediaStore.Files.getContentUri("external")

                val existingUri = findMediaStoreUri(collection, relDir, relDirNoSlash, fileName)
                if (existingUri != null) {
                    val overwrote = runCatching {
                        resolver.openOutputStream(existingUri, "wt")?.use { out ->
                            out.write(content.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } != null
                    }.getOrDefault(false)
                    if (overwrote) return
                    runCatching { resolver.delete(existingUri, null, null) }
                }

                val safeMime = safeMediaStoreMime(relativePath, mimeType)
                val inserted = insertMediaStoreDocument(collection, relDir, fileName, safeMime, content)
                if (!inserted && safeMime != "application/octet-stream") {
                    insertMediaStoreDocument(collection, relDir, fileName, "application/octet-stream", content)
                }
            } else {
                @Suppress("DEPRECATION")
                val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val outFile = File(File(docsDir, "SparkMemory"), relativePath)
                outFile.parentFile?.let { if (!it.exists()) it.mkdirs() }
                outFile.writeText(content, Charsets.UTF_8)
            }
        }.onFailure {
            Log.w(TAG, "Public Documents/SparkMemory sync skipped for $relativePath: ${it.message}")
        }
    }

    private fun insertMediaStoreDocument(
        collection: Uri,
        relDir: String,
        fileName: String,
        mimeType: String,
        content: String
    ): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(collection, values) ?: return false
        return try {
            resolver.openOutputStream(uri, "w")?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "MediaStore insert write failed for $fileName: ${t.message}")
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }

    private fun findMediaStoreUri(
        collection: Uri,
        relDir: String,
        relDirNoSlash: String,
        fileName: String
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val args = arrayOf(fileName, relDir, relDirNoSlash)
        return runCatching {
            resolver.query(collection, projection, selection, args, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ContentUris.withAppendedId(collection, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun readFromPublicDocuments(relativePath: String): String? {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val (subDir, fileName) = splitPath(relativePath)
                val relDir = publicRelativeDir(subDir)
                val uri = findMediaStoreUri(
                    MediaStore.Files.getContentUri("external"),
                    relDir,
                    relDir.trimEnd('/'),
                    fileName
                ) ?: return@runCatching null
                resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            } else {
                @Suppress("DEPRECATION")
                val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                val file = File(File(docsDir, "SparkMemory"), relativePath)
                if (file.exists()) file.readText(Charsets.UTF_8) else null
            }
        }.getOrNull()
    }

    private fun deleteFromPublicDocuments(relativePath: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val (subDir, fileName) = splitPath(relativePath)
                val relDir = publicRelativeDir(subDir)
                val collection = MediaStore.Files.getContentUri("external")
                val uri = findMediaStoreUri(collection, relDir, relDir.trimEnd('/'), fileName)
                if (uri != null) {
                    resolver.delete(uri, null, null)
                }
            } else {
                @Suppress("DEPRECATION")
                val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                File(File(docsDir, "SparkMemory"), relativePath).delete()
            }
        }
    }

    companion object {
        private const val TAG = "SparkMemory"
    }
}

/**
 * Pure JVM in-memory backend for deterministic unit tests.
 */
class InMemoryStorageBackend(
    override val folderDisplayPath: String = "Documents/SparkMemory",
    override val mirrorDisplayPath: String = "test://SparkMemory"
) : MemoryStorageBackend {
    private val files = ConcurrentHashMap<String, String>()

    override fun ensureInitialized() = Unit

    override fun readText(relativePath: String): String? = files[relativePath]

    override fun writeText(relativePath: String, content: String, mimeType: String): Boolean {
        files[relativePath] = content
        return true
    }

    override fun appendLine(relativePath: String, line: String, mimeType: String): Boolean {
        files.compute(relativePath) { _, prev ->
            if (prev.isNullOrEmpty()) "$line\n" else "$prev$line\n"
        }
        return true
    }

    override fun listFiles(subDirectory: String): List<String> {
        val prefix = if (subDirectory.isBlank()) "" else "${subDirectory.trimEnd('/')}/"
        return files.keys.filter { it.startsWith(prefix) }.sorted()
    }

    override fun deleteFile(relativePath: String): Boolean = files.remove(relativePath) != null
}
