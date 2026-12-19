package com.xyoye.mihon.gradle

/**
 * author: xyoye1997@outlook.com
 * time  : 2026/12/18
 * desc  : Centralizes the application identity, release number and upstream migration baseline for MihonX.
 */
object ForkIdentity {
    // The source namespace continues upstream independently of the official installation identity.
    const val APPLICATION_ID = "com.xyoye.mihon"

    // Official application name.
    const val APP_NAME = "MihonX"

    // The official branch version increases independently and is not used for upstream migration.
    const val VERSION_CODE = 1

    // This branch issues serial numbers on the current upstream baseline.
    const val REVISION = 1

    // Synchronizes upstream release while updating the version name with the migration baseline.
    const val UPSTREAM_VERSION_NAME = "0.21.3"

    // Retains the meaning of the upstream migration number and cannot be replaced by the number of branch releases.
    const val UPSTREAM_VERSION_CODE = 39

    // The branch version retains both the upstream version and its own revision number.
    const val VERSION_NAME = "$UPSTREAM_VERSION_NAME-xyoye.$REVISION"

    // Repository containing the fork source and future official releases.
    const val REPOSITORY = "xyoye/mihonx"

    // No fork telemetry service is currently deployed, so every distribution channel disables upstream telemetry.
    const val TELEMETRY_ENABLED = false

    // Until a fork update service is available, every distribution channel disables upstream update checks and installation.
    const val UPDATER_ENABLED = false
}
