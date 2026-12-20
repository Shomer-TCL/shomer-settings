package com.shomer.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarAppsEndpointTest {
    @Test
    fun verifiesBothProviderPermissionsPackageAndSigner() {
        val current = CarAppsEndpoint
        val p = current.permission
        val pkg = current.packageName
        assertTrue(current.matchesProvider(pkg, p, p, true, true))
        assertFalse(current.matchesProvider("example.untrusted", p, p, true, true))
        assertFalse(current.matchesProvider(pkg, null, p, true, true))
        assertFalse(current.matchesProvider(pkg, p, "example.untrusted.permission.READ", true, true))
        assertFalse(current.matchesProvider(pkg, p, p, false, true))
        assertFalse(current.matchesProvider(pkg, p, p, true, false))
    }
}
