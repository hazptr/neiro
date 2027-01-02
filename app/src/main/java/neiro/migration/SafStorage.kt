package neiro.migration

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import logcat.LogPriority
import neiro.downloads.FolderAt
import neiro.downloads.FolderRef
import neiro.downloads.Listing
import neiro.downloads.Node
import neiro.downloads.RawStorage
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream

/** The device storage provider: its document ids are paths, so a name in a folder can be asked for directly. */
private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

/** How that provider's error for a missing document reads, behind whatever exception reaches the app. */
private const val MISSING_FILE = "java.io.FileNotFoundException: Missing file for "

/** New files are made without a type, so no provider adds an extension of its own. */
private const val ANY_TYPE = "application/octet-stream"

/**
 * [RawStorage] over the storage access framework's tree uris and file:// folders, as the downloads folder may be
 * either. [root]: the downloads folder's uri, null when it isn't set or can't be read; [localRoot]: Local source's folder,
 * where [FolderRef.isLocal] refs are.
 */
internal class SafStorage(
    private val context: Context,
    private val root: () -> String?,
    private val localRoot: () -> String? = { null },
) : RawStorage {

    private val resolver get() = context.contentResolver

    private fun isFile(uri: Uri) = uri.scheme == "file"

    private fun path(folder: String) = Uri.parse(folder).path

    override fun folder(ref: FolderRef): FolderAt {
        if (ref.isLocal) return childFolder(localRoot() ?: return FolderAt.Failed, ref.series)
        val root = root() ?: return FolderAt.Failed
        val source = when (val at = childFolder(root, ref.source)) {
            is FolderAt.At -> at.uri
            else -> return at
        }
        return childFolder(source, ref.series)
    }

    private fun childFolder(folder: String, name: String): FolderAt {
        val nodes = when (val listing = list(folder)) {
            is Listing.Listed -> listing.nodes
            Listing.Missing -> return FolderAt.Missing
            Listing.Failed -> return FolderAt.Failed
        }
        val node = nodes.firstOrNull { it.name == name && it.isDirectory }
            ?: nodes.filter { it.name.equals(name, ignoreCase = true) && it.isDirectory }.singleOrNull()
            ?: return FolderAt.Missing
        return child(folder, node.name)?.let { FolderAt.At(it) } ?: FolderAt.Failed
    }

    override fun list(folder: String): Listing {
        val uri = Uri.parse(folder)
        if (isFile(uri)) {
            val dir = File(uri.path ?: return Listing.Failed)
            val files = dir.listFiles() ?: return if (!dir.exists()) Listing.Missing else Listing.Failed
            return Listing.Listed(
                files.map { Node(it.name, it.isDirectory, if (it.isDirectory) -1 else it.length()) },
            )
        }
        return try {
            val parentId = DocumentsContract.getDocumentId(uri)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parentId)
            val columns = arrayOf(
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_SIZE,
                Document.COLUMN_FLAGS,
            )
            resolver.query(children, columns, null, null, null)?.use { cursor ->
                // Still loading: what it holds so far isn't the folder
                if (cursor.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true) return Listing.Failed
                val nodes = ArrayList<Node>(cursor.count)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0) ?: return Listing.Failed
                    val directory = cursor.getString(1) == Document.MIME_TYPE_DIR
                    if (!directory && cursor.isNull(2)) return Listing.Failed
                    val flags = if (cursor.isNull(3)) 0 else cursor.getInt(3)
                    nodes += Node(
                        name = name,
                        isDirectory = directory,
                        size = if (directory) -1 else cursor.getLong(2),
                        canRename = flags and Document.FLAG_SUPPORTS_RENAME != 0,
                        canDelete = flags and Document.FLAG_SUPPORTS_DELETE != 0,
                    )
                }
                Listing.Listed(nodes)
            } ?: Listing.Failed
        } catch (e: Exception) {
            if (missing(e, uri)) {
                Listing.Missing
            } else {
                logcat(LogPriority.WARN, e) { "Couldn't list $folder" }
                Listing.Failed
            }
        }
    }

    /** Whether [e] is the provider saying the document at [uri] itself doesn't exist. */
    private fun missing(e: Exception, uri: Uri): Boolean {
        val id = try {
            DocumentsContract.getDocumentId(uri)
        } catch (_: Exception) {
            return false
        }
        return generateSequence<Throwable>(e) { it.cause }.any { it.message?.contains("$MISSING_FILE$id at ") == true }
    }

    /** The document uri of [name] in [folder] (a tree document uri); null when it can't be found. */
    private fun document(folder: String, name: String): Uri? {
        val uri = Uri.parse(folder)
        if (isFile(uri)) return Uri.fromFile(File(uri.path ?: return null, name))
        return try {
            val parentId = DocumentsContract.getDocumentId(uri)
            if (uri.authority == EXTERNAL_STORAGE) {
                DocumentsContract.buildDocumentUriUsingTree(uri, "$parentId/$name")
            } else {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parentId)
                val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
                resolver.query(children, columns, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext()) {
                        if (cursor.getString(1) == name) {
                            return DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0))
                        }
                    }
                    null
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't find $name in $folder" }
            null
        }
    }

    override fun child(folder: String, name: String): String? = document(folder, name)?.toString()

    /** The free bytes where the file [name] of [folder] is; null when that can't be told. */
    fun freeSpace(folder: String, name: String): Long? = try {
        document(folder, name)?.let { uri ->
            resolver.openFileDescriptor(uri, "r")?.use {
                val stat = Os.fstatvfs(it.fileDescriptor)
                stat.f_bavail * stat.f_frsize
            }
        }
    } catch (_: Exception) {
        null
    }

    override fun probe(folder: String, name: String): Boolean? {
        val uri = Uri.parse(folder)
        if (name.isEmpty() || '/' in name) return null
        if (isFile(uri)) {
            return try {
                Os.lstat(File(uri.path ?: return null, name).path)
                true
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.ENOENT) false else null
            }
        }
        if (uri.authority != EXTERNAL_STORAGE) return null
        val childId = try {
            DocumentsContract.getDocumentId(uri) + "/" + name
        } catch (_: Exception) {
            return null
        }
        val child = DocumentsContract.buildDocumentUriUsingTree(uri, childId)
        return try {
            // No row isn't an answer the provider gives for a path: unclear
            resolver.query(child, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { it.moveToFirst() }
                ?.takeIf { it }
        } catch (e: Exception) {
            if (e.message?.contains("$MISSING_FILE$childId at ") == true) false else null
        }
    }

    override fun stat(folder: String, name: String): Node? {
        val uri = Uri.parse(folder)
        if (name.isEmpty() || '/' in name) return null
        if (isFile(uri)) {
            val file = File(uri.path ?: return null, name)
            if (!file.exists()) return null
            val directory = file.isDirectory
            return Node(name, directory, if (directory) -1 else file.length())
        }
        if (uri.authority != EXTERNAL_STORAGE) return null
        return try {
            val child = DocumentsContract.buildDocumentUriUsingTree(
                uri,
                DocumentsContract.getDocumentId(uri) + "/" + name,
            )
            val columns = arrayOf(Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_FLAGS)
            resolver.query(child, columns, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val directory = cursor.getString(0) == Document.MIME_TYPE_DIR
                if (!directory && cursor.isNull(1)) return null
                val flags = if (cursor.isNull(2)) 0 else cursor.getInt(2)
                Node(
                    name = name,
                    isDirectory = directory,
                    size = if (directory) -1 else cursor.getLong(1),
                    canRename = flags and Document.FLAG_SUPPORTS_RENAME != 0,
                    canDelete = flags and Document.FLAG_SUPPORTS_DELETE != 0,
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun sameFolder(a: String, b: String): Boolean {
        val ua = Uri.parse(a)
        val ub = Uri.parse(b)
        if (isFile(ua) || isFile(ub)) return isFile(ua) && isFile(ub) && ua.path == ub.path
        return try {
            ua.authority == ub.authority && DocumentsContract.getDocumentId(ua) == DocumentsContract.getDocumentId(ub)
        } catch (_: Exception) {
            a == b
        }
    }

    override fun movesByRename(from: String, to: String): Boolean {
        val a = Uri.parse(from)
        val b = Uri.parse(to)
        return try {
            when {
                isFile(a) && isFile(b) -> Os.stat(a.path).st_dev == Os.stat(b.path).st_dev

                a.authority == EXTERNAL_STORAGE && b.authority == EXTERNAL_STORAGE ->
                    DocumentsContract.getDocumentId(a).substringBefore(':') ==
                        DocumentsContract.getDocumentId(b).substringBefore(':')

                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun canCreate(folder: String): Boolean {
        val uri = Uri.parse(folder)
        if (isFile(uri)) return File(uri.path ?: return false).canWrite()
        return try {
            resolver.query(uri, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true
        } catch (_: Exception) {
            false
        }
    }

    /** The display name of the document at [uri]. */
    private fun nameOf(uri: Uri): String? {
        if (isFile(uri)) return uri.lastPathSegment
        return try {
            resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't read the name of $uri" }
            null
        }
    }

    override fun rename(folder: String, name: String, newName: String): String? {
        val from = document(folder, name) ?: return null
        if (isFile(from)) {
            val file = File(from.path ?: return null)
            return newName.takeIf { file.renameTo(File(file.parentFile, newName)) }
        }
        val renamed = DocumentsContract.renameDocument(resolver, from, newName) ?: return nameOf(from)
        // The external storage provider's document id is the path: the name it gave is in it, no query needed
        if (renamed.authority == EXTERNAL_STORAGE) {
            val id = DocumentsContract.getDocumentId(renamed)
            return if ('/' in id) id.substringAfterLast('/') else id.substringAfter(':')
        }
        return nameOf(renamed)
    }

    override fun moveInto(from: String, name: String, to: String): String? {
        val source = document(from, name) ?: return null
        if (isFile(source)) {
            val target = File(path(to) ?: return null, name)
            return name.takeIf { File(source.path ?: return null).renameTo(target) }
        }
        val moved = DocumentsContract.moveDocument(resolver, source, Uri.parse(from), Uri.parse(to)) ?: return null
        return nameOf(moved)
    }

    override fun createDirectory(folder: String, name: String): String? = create(folder, name, Document.MIME_TYPE_DIR)

    override fun createFile(folder: String, name: String): String? = create(folder, name, ANY_TYPE)

    private fun create(folder: String, name: String, type: String): String? {
        val uri = Uri.parse(folder)
        if (isFile(uri)) {
            val file = File(uri.path ?: return null, name)
            val made = if (type == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile()
            return name.takeIf { made }
        }
        val created = DocumentsContract.createDocument(resolver, uri, type, name) ?: return null
        return nameOf(created)
    }

    override fun writeSynced(folder: String, name: String, data: InputStream) {
        val uri = document(folder, name) ?: throw FileNotFoundException("$name in $folder")
        if (isFile(uri)) {
            FileOutputStream(File(uri.path!!)).use { out ->
                data.copyTo(out)
                out.flush()
                out.fd.sync()
            }
            return
        }
        val descriptor = resolver.openFileDescriptor(uri, "w") ?: throw FileNotFoundException("$name in $folder")
        descriptor.use { fd ->
            FileOutputStream(fd.fileDescriptor).use { out ->
                data.copyTo(out)
                out.flush()
                // Pipes from cloud providers can't be synced: such a provider can't take moves
                out.fd.sync()
            }
        }
    }

    override fun open(folder: String, name: String): InputStream? {
        val uri = document(folder, name) ?: return null
        return try {
            if (isFile(uri)) FileInputStream(File(uri.path!!)) else resolver.openInputStream(uri)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't open $name" }
            null
        }
    }

    override fun delete(folder: String, name: String): Boolean {
        val uri = document(folder, name) ?: return false
        return try {
            if (isFile(uri)) {
                val file = File(uri.path!!)
                file.deleteRecursively() && !file.exists()
            } else {
                DocumentsContract.deleteDocument(resolver, uri)
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't delete $name" }
            false
        }
    }
}
