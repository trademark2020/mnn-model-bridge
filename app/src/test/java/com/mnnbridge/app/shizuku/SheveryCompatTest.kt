package com.mnnbridge.app.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SheveryCompatTest {

    @Test
    fun isTrustedCallingUidAllowsRootShellAndSelf() {
        val myUid = 10234
        assertTrue(SheveryBinderProvider.isTrustedCallingUid(0, myUid))
        assertTrue(SheveryBinderProvider.isTrustedCallingUid(2000, myUid))
        assertTrue(SheveryBinderProvider.isTrustedCallingUid(myUid, myUid))
    }

    @Test
    fun isTrustedCallingUidRejectsUntrustedUids() {
        val myUid = 10234
        assertFalse(SheveryBinderProvider.isTrustedCallingUid(10123, myUid))
        assertFalse(SheveryBinderProvider.isTrustedCallingUid(1000, myUid))
        assertFalse(SheveryBinderProvider.isTrustedCallingUid(-1, myUid))
    }

    @Test
    fun resolveBackendPrefersSheveryWhenInstalledAloneOrWithShizukuStub() {
        assertEquals(
            PrivilegeBackend.SHEVERY,
            ShizukuSessionCoordinator.resolveBackend(
                sheveryInstalled = true,
                shizukuInstalled = false,
                binderAlive = false,
                serverVersion = -1
            )
        )
        assertEquals(
            PrivilegeBackend.SHEVERY,
            ShizukuSessionCoordinator.resolveBackend(
                sheveryInstalled = true,
                shizukuInstalled = true,
                binderAlive = true,
                serverVersion = 13
            )
        )
    }

    @Test
    fun resolveBackendDetectsShizukuWhenOnlyShizukuInstalled() {
        assertEquals(
            PrivilegeBackend.SHIZUKU,
            ShizukuSessionCoordinator.resolveBackend(
                sheveryInstalled = false,
                shizukuInstalled = true,
                binderAlive = true,
                serverVersion = 13
            )
        )
    }

    @Test
    fun resolveBackendDetectsSheveryStealthByServerVersion14() {
        assertEquals(
            PrivilegeBackend.SHEVERY,
            ShizukuSessionCoordinator.resolveBackend(
                sheveryInstalled = false,
                shizukuInstalled = false,
                binderAlive = true,
                serverVersion = 14
            )
        )
    }

    @Test
    fun resolveBackendReturnsGenericForSuiOrWhenBinderDead() {
        assertEquals(
            PrivilegeBackend.GENERIC,
            ShizukuSessionCoordinator.resolveBackend(
                sheveryInstalled = false,
                shizukuInstalled = false,
                binderAlive = true,
                serverVersion = 13
            )
        )
        assertEquals(
            PrivilegeBackend.GENERIC,
            ShizukuSessionCoordinator.resolveBackend(
                sheveryInstalled = false,
                shizukuInstalled = false,
                binderAlive = false,
                serverVersion = -1
            )
        )
    }
}
