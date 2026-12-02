package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.IOException
import java.io.InputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.DELETE_ON_CLOSE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.AclEntryFlag.FILE_INHERIT
import java.nio.file.attribute.AclEntryType.ALLOW
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/** A provisioned owner-only directory, dedicated to one live transport. */
internal class ImportSessionListSpool(root: Path) : AutoCloseable {
    private val directory = root.toAbsolutePath().normalize()
    private val posix = Files.getFileAttributeView(directory, PosixFileAttributeView::class.java, NOFOLLOW_LINKS)
    private val ownerLock: FileChannel

    init {
        require(Files.isDirectory(directory, NOFOLLOW_LINKS) && directory.toRealPath() == directory)
        if (posix != null) {
            require(posix.readAttributes().permissions() == directoryPermissions)
        } else {
            val view = requireNotNull(Files.getFileAttributeView(directory, AclFileAttributeView::class.java, NOFOLLOW_LINKS))
            val allow = view.acl.filter { it.type() == ALLOW }
            require(allow.isNotEmpty() && allow.all { it.principal() == view.owner } &&
                allow.any { FILE_INHERIT in it.flags() })
        }

        val lockFile = directory.resolve(".import-session-list.lock")
        val channel = FileChannel.open(lockFile, CREATE, WRITE, NOFOLLOW_LINKS)
        try {
            requireNotNull(channel.tryLock()) { "ImportSession list spool is in use" }
            require(Files.list(directory).use { entries -> entries.allMatch { it == lockFile } }) {
                "ImportSession list spool contains pending files"
            }
            ownerLock = channel
        } catch (failure: Exception) {
            channel.close()
            throw failure
        }
    }

    fun create(): StagedPage {
        val file = directory.resolve("page-${UUID.randomUUID()}.tmp")
        val options = setOf(READ, WRITE, CREATE_NEW, DELETE_ON_CLOSE, NOFOLLOW_LINKS)
        val channel = try {
            if (posix != null) {
                FileChannel.open(file, options, PosixFilePermissions.asFileAttribute(filePermissions))
            } else {
                FileChannel.open(file, options)
            }
        } catch (failure: IOException) {
            throw ImportSessionListSpoolFailure(failure)
        }
        return StagedPage(file, channel)
    }

    override fun close() = ownerLock.close()

    private companion object {
        val directoryPermissions = PosixFilePermissions.fromString("rwx------")
        val filePermissions = PosixFilePermissions.fromString("rw-------")
    }
}

internal class StagedPage(private val file: Path, private val channel: FileChannel) : AutoCloseable {
    fun receive(upstream: InputStream, limit: Int, checkActive: () -> Unit): Long {
        val buffer = ByteArray(64 shl 10)
        val output = Channels.newOutputStream(channel)
        var total = 0L
        while (true) {
            checkActive()
            val count = upstream.read(buffer, 0, minOf(buffer.size.toLong(), limit - total + 1).toInt())
            if (count < 0) return total
            require(count <= limit - total) { "ImportSession list response exceeds byte limit" }
            try {
                output.write(buffer, 0, count)
            } catch (failure: IOException) {
                throw ImportSessionListSpoolFailure(failure)
            }
            total += count
        }
    }

    // The StagedPage owns the open file. Each consumer borrows it sequentially.
    fun read(): InputStream {
        try {
            channel.position(0)
        } catch (failure: IOException) {
            throw ImportSessionListSpoolFailure(failure)
        }
        val input = Channels.newInputStream(channel)
        return object : InputStream() {
            override fun read(): Int = readFile { input.read() }

            override fun read(bytes: ByteArray, offset: Int, length: Int): Int =
                readFile { input.read(bytes, offset, length) }

            private inline fun readFile(read: () -> Int): Int = try {
                read()
            } catch (failure: IOException) {
                throw ImportSessionListSpoolFailure(failure)
            }
        }
    }

    override fun close() {
        try {
            // Closing first releases both the channel and DELETE_ON_CLOSE.
            channel.close()
        } catch (failure: IOException) {
            val cleanup = ImportSessionListSpoolCleanupFailure(failure)
            try {
                Files.deleteIfExists(file)
            } catch (retry: IOException) {
                cleanup.addSuppressed(retry)
            }
            throw cleanup
        }
        try {
            Files.deleteIfExists(file)
        } catch (failure: IOException) {
            throw ImportSessionListSpoolCleanupFailure(failure)
        }
    }
}

internal class ImportSessionListSpoolFailure(cause: IOException) : IOException("ImportSession list spool unavailable", cause)
internal class ImportSessionListSpoolCleanupFailure(cause: IOException) : IOException("ImportSession list spool cleanup failed", cause)
