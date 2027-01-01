// UniFile has no constructor for other packages, and strict reads only this folder
@file:Suppress("PackageDirectoryMismatch")

package com.hippo.unifile

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import neiro.downloads.FakeStorage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * What the app's Mihon parts see of a [FakeStorage]: the entry at [path] as a [UniFile]. A name is found in any case, as Android's providers do.
 */
internal class StoredFile(private val storage: FakeStorage, private var path: String, private val scheme: String) :
    UniFile(null) {

    private val parent get() = path.substringBeforeLast('/')
    private val entry get() = synchronized(storage) {
        if (path.isEmpty()) storage.dir("") else storage.dir(parent)?.children?.get(getName())
    }

    private fun child(name: String) = StoredFile(storage, "$path/$name", scheme)

    override fun getName() = path.substringAfterLast('/')
    override fun getUri(): Uri = uriOf(path, scheme)
    override fun exists() = entry != null
    override fun isDirectory() = entry is FakeStorage.Entry.Dir
    override fun isFile() = entry is FakeStorage.Entry.File
    override fun canRead() = exists()
    override fun canWrite() = exists()
    override fun getType(): String? = null
    override fun getFilePath(): String = path
    override fun lastModified() = 0L
    override fun length() = (entry as? FakeStorage.Entry.File)?.data?.size?.toLong() ?: 0L

    /** None when it can't be listed, as [FakeStorage.failList] has it. */
    override fun listFiles(): Array<UniFile>? = synchronized(storage) {
        storage.listings++
        if (storage.failList.containsKey(path)) return emptyArray()
        storage.dir(path)?.children?.keys?.map(::child)?.toTypedArray()
    }

    override fun listFiles(filter: FilenameFilter?) = listFiles()

    override fun findFile(name: String): UniFile? =
        storage.names(path).firstOrNull { it.equals(name, ignoreCase = true) }?.let(::child)

    override fun createDirectory(name: String): UniFile? =
        findFile(name)?.takeIf { it.isDirectory } ?: storage.createDirectory(path, name)?.let(::child)

    override fun createFile(name: String): UniFile? = storage.createFile(path, name)?.let(::child)

    override fun delete() = storage.delete(parent, name)

    override fun renameTo(name: String): Boolean {
        val landed = storage.rename(parent, getName(), name) ?: return false
        path = "$parent/$landed"
        return true
    }

    override fun openInputStream(): InputStream = storage.open(parent, name)!!
    override fun openOutputStream(): OutputStream = object : ByteArrayOutputStream() {
        override fun close() = storage.putFile(parent, getName(), toByteArray())
    }
    override fun openOutputStream(append: Boolean): OutputStream = throw UnsupportedOperationException()
    override fun createRandomAccessFile(mode: String?): UniRandomAccessFile = throw UnsupportedOperationException()

    companion object {
        private val uris = HashMap<Pair<String, String>, Uri>()

        /** One each, as the app compares them. */
        fun uriOf(path: String, scheme: String): Uri = synchronized(uris) {
            uris.getOrPut(path to scheme) {
                mockk {
                    every { this@mockk.toString() } returns path
                    every { this@mockk.path } returns path
                    every { this@mockk.scheme } returns scheme
                }
            }
        }
    }
}
