/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.coil

import android.content.Context
import android.content.pm.ApplicationInfo
import coil.key.Keyer
import coil.request.Options
import me.zhanghai.android.files.R
import me.zhanghai.android.files.compat.PackageManagerCompat
import me.zhanghai.android.files.util.getDimensionPixelSize
import java.io.Closeable

data class AppIconPackageName(val packageName: String)

class AppIconPackageNameKeyer : Keyer<AppIconPackageName> {
    override fun key(data: AppIconPackageName, options: Options): String = data.packageName
}

class AppIconPackageNameFetcherFactory(
    private val context: Context
) : AppIconFetcher.Factory<AppIconPackageName>(
    // This is used by FileListAdapter, and shrinking non-adaptive icons makes it look better as a
    // badge.
    context.getDimensionPixelSize(R.dimen.badge_size_plus_1dp), context, true
) {
    override fun getApplicationInfo(data: AppIconPackageName): Pair<ApplicationInfo, Closeable?> {
        // PackageManager.MATCH_UNINSTALLED_PACKAGES allows using PackageManager.MATCH_ANY_USER
        // without the INTERACT_ACROSS_USERS permission when we are in the system user and it has a
        // managed profile. It may also help corner cases like when the package is hidden.
        return context.packageManager.getApplicationInfo(
            data.packageName, PackageManagerCompat.MATCH_UNINSTALLED_PACKAGES
        ) to null
    }
}

data class AppIconLargePackageName(val packageName: String)

class AppIconLargePackageNameKeyer : Keyer<AppIconLargePackageName> {
    override fun key(data: AppIconLargePackageName, options: Options): String =
        "large:${data.packageName}"
}

class AppIconLargePackageNameFetcherFactory(
    private val context: Context
) : AppIconFetcher.Factory<AppIconLargePackageName>(
    // Used by InstalledAppsFragment. Loaded at the display size of the list/grid icon and rendered
    // launcher-style: adaptive icons full-bleed with their mask, legacy icons left at full size so
    // they match the system launcher on OEMs that ship non-adaptive icons (e.g. Honor/MagicOS).
    context.getDimensionPixelSize(R.dimen.installed_apps_icon_size), context,
    shrinkNonAdaptiveIcons = false,
    round = false
) {
    override fun getApplicationInfo(data: AppIconLargePackageName): Pair<ApplicationInfo, Closeable?> {
        return context.packageManager.getApplicationInfo(
            data.packageName, PackageManagerCompat.MATCH_UNINSTALLED_PACKAGES
        ) to null
    }
}
