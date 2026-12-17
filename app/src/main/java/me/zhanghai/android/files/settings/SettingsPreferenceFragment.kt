/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.Preference
import me.zhanghai.android.files.R
import me.zhanghai.android.files.filelist.FileListDividerItemDecoration
import me.zhanghai.android.files.navigation.DrawerCustomizationActivity
import me.zhanghai.android.files.theme.custom.CustomThemeHelper
import me.zhanghai.android.files.theme.custom.ThemeColor
import me.zhanghai.android.files.theme.night.NightMode
import me.zhanghai.android.files.theme.night.NightModeHelper
import me.zhanghai.android.files.ui.PreferenceFragmentCompat
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe

class SettingsPreferenceFragment : PreferenceFragmentCompat() {
    private lateinit var localePreference: LocalePreference
    private var dividerDecoration: FileListDividerItemDecoration? = null

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            SettingsBackupHelper.exportToUri(requireContext(), uri)
            showToast(R.string.settings_export_success)
        } catch (e: Exception) {
            showToast(getString(R.string.settings_backup_error, e.localizedMessage ?: ""))
        }
    }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            SettingsBackupHelper.importFromUri(requireContext(), uri)
            showToast(R.string.settings_import_success)
            NightModeHelper.sync()
            CustomThemeHelper.sync()
            requireActivity().recreate()
        } catch (e: Exception) {
            showToast(getString(R.string.settings_backup_error, e.localizedMessage ?: ""))
        }
    }

    override fun onCreatePreferencesFix(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.settings)

        localePreference = preferenceScreen.findPreference(getString(R.string.pref_key_locale))!!
        findPreference<Preference>("drawer_customize")?.setOnPreferenceClickListener {
            startActivitySafe(DrawerCustomizationActivity::class.createIntent())
            true
        }
        findPreference<Preference>("export_settings")?.setOnPreferenceClickListener {
            exportLauncher.launch("Files_settings_backup.json")
            true
        }
        findPreference<Preference>("import_settings")?.setOnPreferenceClickListener {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            true
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            localePreference.setApplicationLocalesPre33 = { locales ->
                val activity = requireActivity() as SettingsActivity
                activity.setApplicationLocalesPre33(locales)
            }
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        val viewLifecycleOwner = viewLifecycleOwner
        // The following may end up passing the same lambda instance to the observer because it has
        // no capture, and result in an IllegalArgumentException "Cannot add the same observer with
        // different lifecycles" if activity is finished and instantly started again. To work around
        // this, always use an instance method reference.
        // https://stackoverflow.com/a/27524543
        //Settings.THEME_COLOR.observe(viewLifecycleOwner) { CustomThemeHelper.sync() }
        //Settings.MATERIAL_DESIGN_3.observe(viewLifecycleOwner) { CustomThemeHelper.sync() }
        //Settings.NIGHT_MODE.observe(viewLifecycleOwner) { NightModeHelper.sync() }
        //Settings.BLACK_NIGHT_MODE.observe(viewLifecycleOwner) { CustomThemeHelper.sync() }
        Settings.THEME_COLOR.observe(viewLifecycleOwner, this::onThemeColorChanged)
        Settings.MATERIAL_DESIGN_3.observe(viewLifecycleOwner, this::onMaterialDesign3Changed)
        Settings.NIGHT_MODE.observe(viewLifecycleOwner, this::onNightModeChanged)
        Settings.BLACK_NIGHT_MODE.observe(viewLifecycleOwner, this::onBlackNightModeChanged)
        Settings.GLASS_THEME.observe(viewLifecycleOwner, this::onGlassThemeChanged)
        Settings.GLASS_STYLE.observe(viewLifecycleOwner, this::onGlassStyleChanged)
        Settings.GLASS_ALPHA.observe(viewLifecycleOwner, this::onGlassAlphaChanged)
        Settings.FONT_SCALE_PCT.observe(viewLifecycleOwner, this::onFontScaleChanged)
        Settings.FILE_LIST_DIVIDERS.observe(viewLifecycleOwner, this::onDividersChanged)
    }

    private fun onDividersChanged(showDividers: Boolean) {
        val rv = listView ?: return
        val existing = dividerDecoration
        if (showDividers) {
            if (existing == null) {
                val deco = FileListDividerItemDecoration(requireContext(), 16f)
                dividerDecoration = deco
                rv.addItemDecoration(deco)
            }
        } else if (existing != null) {
            rv.removeItemDecoration(existing)
            dividerDecoration = null
        }
    }

    private fun onThemeColorChanged(themeColor: ThemeColor) {
        CustomThemeHelper.sync()
    }

    private fun onMaterialDesign3Changed(isMaterialDesign3: Boolean) {
        CustomThemeHelper.sync()
    }

    private fun onNightModeChanged(nightMode: NightMode) {
        NightModeHelper.sync()
    }

    private fun onBlackNightModeChanged(blackNightMode: Boolean) {
        CustomThemeHelper.sync()
    }

    private fun onGlassThemeChanged(glassTheme: Boolean) {
        view?.post { CustomThemeHelper.sync() }
    }

    private fun onGlassStyleChanged(glassStyle: String) {
        view?.post { CustomThemeHelper.sync() }
    }

    private fun onGlassAlphaChanged(glassAlpha: Int) {
        view?.post { CustomThemeHelper.sync() }
    }

    private fun onFontScaleChanged(fontScalePct: Int) {
        view?.post { CustomThemeHelper.sync() }
    }

    override fun onResume() {
        super.onResume()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Refresh locale preference summary because we aren't notified for an external change
            // between system default and the locale that's the current system default.
            localePreference.notifyChanged()
        }
    }
}
