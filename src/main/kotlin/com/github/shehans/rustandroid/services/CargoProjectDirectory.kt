package com.github.shehans.rustandroid.services

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import java.io.File

internal fun findCargoDirectory(project: Project, savedDirectory: String): String? {
    if (savedDirectory.isNotBlank() && File(savedDirectory, "Cargo.toml").isFile) return savedDirectory

    val root = project.basePath
    if (root != null && File(root, "Cargo.toml").isFile) return root

    val directories = FilenameIndex.getVirtualFilesByName("Cargo.toml", GlobalSearchScope.projectScope(project))
        .filterNot { it.isDirectory }
        .mapNotNull { it.parent }
        .distinct()
    return directories.filter { candidate ->
        directories.none { VfsUtilCore.isAncestor(it, candidate, true) }
    }.singleOrNull()?.path
}
