package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Test

class AppCatalogRefreshTest {
    @Test fun packageInstallBumpsCatalogRevision() {
        val before = AppCatalogRepository.revision.value
        AppCatalogRepository.invalidateForPackage("com.example.newapp")
        assertEquals(before + 1, AppCatalogRepository.revision.value)
    }

    @Test fun packageChangeWithoutPackageStillBumpsRevision() {
        val before = AppCatalogRepository.revision.value
        AppCatalogRepository.invalidateForPackage(null)
        assertEquals(before + 1, AppCatalogRepository.revision.value)
    }
}
