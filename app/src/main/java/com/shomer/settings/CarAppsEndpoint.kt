package com.shomer.settings

internal object CarAppsEndpoint {
    const val packageName = "com.shomer.aare"
    const val authority = "com.shomer.aare.carapps"
    const val permission = "com.shomer.aare.permission.CAR_APPS"

    fun matchesProvider(
        providerPackage: String,
        readPermission: String?,
        writePermission: String?,
        sameSigner: Boolean,
        permissionGranted: Boolean,
    ): Boolean =
        providerPackage == packageName && readPermission == permission && writePermission == permission &&
            sameSigner && permissionGranted

}
