/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.navigation

import androidx.lifecycle.MediatorLiveData
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.storage.StorageVolumeListLiveData

object NavigationItemListLiveData : MediatorLiveData<List<NavigationItem?>>() {
    init {
        // Initialize value before we have any active observer.
        loadValue()
        addSource(Settings.STORAGES) { loadValue() }
        addSource(StorageVolumeListLiveData) { loadValue() }
        addSource(StandardDirectoriesLiveData) { loadValue() }
        addSource(Settings.BOOKMARK_DIRECTORIES) { loadValue() }
        addSource(Settings.DRAWER_SHOW_INSTALLED_APPS) { loadValue() }
        addSource(Settings.DRAWER_SHOW_FTP_SERVER) { loadValue() }
        addSource(Settings.DRAWER_SHOW_ADD_STORAGE) { loadValue() }
        addSource(Settings.DRAWER_SHOW_STANDARD_DIRECTORIES) { loadValue() }
        addSource(Settings.DRAWER_SHOW_BOOKMARKS) { loadValue() }
        addSource(Settings.DRAWER_SECTION_ORDER) { loadValue() }
        addSource(Settings.DRAWER_ITEM_ORDER) { loadValue() }
        addSource(Settings.DRAWER_HIDDEN_KEYS) { loadValue() }
    }

    private fun loadValue() {
        value = navigationItems
    }
}
