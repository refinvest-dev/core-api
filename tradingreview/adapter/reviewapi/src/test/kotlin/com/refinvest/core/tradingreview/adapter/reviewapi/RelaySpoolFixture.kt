package com.refinvest.core.tradingreview.adapter.reviewapi

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag.FILE_INHERIT
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType.ALLOW
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.EnumSet

/** A directory only its owner can open, as a staged relay requires. */
internal fun createRelaySpool(directory: Path): Path {
    val path = directory.resolve("spool")
    if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
        return Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
    }
    Files.createDirectory(path)
    val view = requireNotNull(Files.getFileAttributeView(path, AclFileAttributeView::class.java))
    view.acl = listOf(AclEntry.newBuilder().setType(ALLOW).setPrincipal(view.owner).setFlags(FILE_INHERIT)
        .setPermissions(EnumSet.allOf(AclEntryPermission::class.java)).build())
    return path
}
