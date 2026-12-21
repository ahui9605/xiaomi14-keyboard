package com.kingzcheung.xime.viewmodel

import com.kingzcheung.xime.model.ModelFile
import com.kingzcheung.xime.model.ModelImportCatalog
import com.kingzcheung.xime.model.ModelVersion
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelDownloadTargetTest {
    private val local = ModelImportCatalog.models.first { it.id == "ochwpro" }
    private val version = ModelVersion(version = "2", archiveUrl = "https://example.org/model.tar")
    private val remote = local.copy(versions = listOf(version))

    @Test fun placeholderRefreshesOnceAndUsesRemoteVersion() = runTest {
        var refreshes = 0
        val target = resolveModelDownload(local, local.resolvedVersion(), null) {
            refreshes++
            remote
        }
        assertEquals(remote to version, target)
        assertEquals(1, refreshes)
    }

    @Test fun validFileListSkipsRefreshAndMissingVersionDoesNotSwitch() = runTest {
        val fileVersion = ModelVersion(files = listOf(ModelFile("a", "https://example.org/a")))
        assertEquals(local to fileVersion, resolveModelDownload(local, fileVersion, null) { error("unexpected") })
        assertNull(resolveModelDownload(local, null, "1") { remote })
        assertNull(resolveModelDownload(local, null, null) { null })
        assertNull(resolveModelDownload(local, null, null) { local })
    }
}
