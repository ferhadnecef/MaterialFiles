/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.terminal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import me.zhanghai.android.files.app.packageManager
import me.zhanghai.android.files.util.startActivitySafe

object Terminal {
    private const val TERMUX_PACKAGE = "com.termux"
    private const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_TERMUX_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_COMMAND_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_COMMAND_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_COMMAND_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"

    fun open(path: String, context: Context) {
        if (openTermux(path, context)) {
            return
        }
        val componentName =
            packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("*/*"), 0)
                .firstOrNull { it.activityInfo.name.endsWith(".TermHere") }?.activityInfo
                ?.let { ComponentName(it.packageName, it.name) }
                ?: ComponentName("jackpal.androidterm", "jackpal.androidterm.TermHere")
        val intent = Intent()
            .setComponent(componentName)
            .setAction(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(path))
        context.startActivitySafe(intent)
    }

    private fun openTermux(path: String, context: Context): Boolean {
        val termuxInstalled = runCatching {
            packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE) != null
        }.getOrDefault(false)
        if (!termuxInstalled) return false

        val serviceIntent = Intent(ACTION_TERMUX_RUN_COMMAND).apply {
            setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
            putExtra(EXTRA_COMMAND_PATH, "/data/data/$TERMUX_PACKAGE/files/usr/bin/bash")
            putExtra(EXTRA_COMMAND_ARGUMENTS, arrayOf("-l"))
            putExtra(EXTRA_COMMAND_WORKDIR, path)
            putExtra(EXTRA_COMMAND_BACKGROUND, false)
        }
        val started = runCatching {
            try {
                context.startService(serviceIntent)
            } catch (_: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    return@runCatching false
                }
            }
            true
        }.getOrDefault(false)
        if (started) return true

        val launchIntent = packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE) ?: return false
        context.startActivitySafe(launchIntent)
        return true
    }
}
