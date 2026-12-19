package com.naihe.repkggui.core

import android.content.Context
import android.os.Environment
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "repkg_gui_settings"
)

enum class ThemeMode(val wireValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromWire(value: String?): ThemeMode =
            entries.firstOrNull { it.wireValue == value } ?: SYSTEM
    }
}

enum class AppLanguage(val wireValue: String, val localeTag: String) {
    SYSTEM("system", ""),
    ZH_CN("zh-CN", "zh-CN"),
    ZH_TW("zh-TW", "zh-TW"),
    EN_US("en-US", "en"),
    JA_JP("ja-JP", "ja");

    companion object {
        fun fromWire(value: String?): AppLanguage =
            entries.firstOrNull { it.wireValue == value } ?: SYSTEM
    }
}

enum class ExtractFilterMode(val wireValue: String) {
    ALL("all"),
    MEDIA("media"),
    ONLY_EXTS("only_exts"),
    IGNORE_EXTS("ignore_exts");

    companion object {
        fun fromWire(value: String?): ExtractFilterMode =
            entries.firstOrNull { it.wireValue == value } ?: ALL
    }
}

enum class LibrarySortMode(val wireValue: String) {
    MODIFIED("modified"),
    NAME("name"),
    SIZE("size");

    fun defaultDirection(): SortDirection = SortDirection.ASCENDING

    companion object {
        fun fromWire(value: String?): LibrarySortMode =
            entries.firstOrNull { it.wireValue == value } ?: MODIFIED
    }
}

enum class SortDirection(val wireValue: String) {
    DESCENDING("desc"),
    ASCENDING("asc");

    fun flipped(): SortDirection = if (this == ASCENDING) DESCENDING else ASCENDING

    companion object {
        fun fromWire(value: String?): SortDirection =
            entries.firstOrNull { it.wireValue == value } ?: ASCENDING
    }
}

enum class AgeRatingFilter {
    ALL,
    EVERYONE,
    QUESTIONABLE,
    MATURE
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val customAccentArgb: Int? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val rootModeEnabled: Boolean = false,
    val rootHintDismissed: Boolean = false,
    val scanDirectories: List<String> = defaultScanDirectories(),
    val managedLibraryDir: String = defaultManagedLibraryDir(),
    val outputDir: String = defaultOutputDir(),
    val filterMode: ExtractFilterMode = ExtractFilterMode.ALL,
    val filterExts: String = "",
    val noTexConvert: Boolean = false,
    val keepRawTex: Boolean = false,
    val writeTexJson: Boolean = false,
    val copyProjectFiles: Boolean = true,
    val createFolderPerWallpaper: Boolean = true,
    val useProjectName: Boolean = true,
    val ignoreDirStructure: Boolean = false,
    val overwriteFiles: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val librarySortMode: LibrarySortMode = LibrarySortMode.MODIFIED,
    val librarySortDirection: SortDirection = SortDirection.ASCENDING,
    val amoledDark: Boolean = false,
    val useDynamicColor: Boolean = false,
    val deleteSourceOnLibraryImport: Boolean = false
) {
    fun parsedFilterExts(): List<String> =
        filterExts.split(',', ';', ' ')
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun hasWallpaperEngineScanDir(): Boolean =
        scanDirectories.any { it.trimEnd('/') == WALLPAPER_ENGINE_DOWNLOADS_DIR }

    companion object {
        const val WALLPAPER_ENGINE_DOWNLOADS_DIR =
            "/data/user/0/io.wallpaperengine.weclient/files/downloads"

        fun defaultDownloadRoot(): String =
            runCatching {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
            }.getOrDefault("/storage/emulated/0/Download")

        fun defaultOutputDir(): String =
            File(defaultDownloadRoot(), "RePKG-GUI").absolutePath

        fun defaultManagedLibraryDir(): String =
            File(defaultDownloadRoot(), "RePKG-GUI/Library").absolutePath

        fun defaultScanDirectories(): List<String> =
            listOf(defaultDownloadRoot())
    }
}

data class PermissionOnboardingState(
    val onboardingCompleted: Boolean = false,
    val notificationPermissionRequested: Boolean = false,
    val mediaPermissionRequested: Boolean = false
)

class SettingsStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val CUSTOM_ACCENT_ARGB = intPreferencesKey("custom_accent_argb")
        val AMOLED_DARK = booleanPreferencesKey("amoled_dark")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val LANGUAGE = stringPreferencesKey("language")
        val ROOT_MODE_ENABLED = booleanPreferencesKey("root_mode_enabled")
        val ROOT_HINT_DISMISSED = booleanPreferencesKey("root_hint_dismissed")
        val SCAN_DIRS = stringPreferencesKey("scan_directories_json")
        val MANAGED_LIBRARY_DIR = stringPreferencesKey("managed_library_dir")
        val OUTPUT_DIR = stringPreferencesKey("output_dir")
        val FILTER_MODE = stringPreferencesKey("extract_filter_mode")
        val FILTER_EXTS = stringPreferencesKey("extract_filter_exts")
        val NO_TEX_CONVERT = booleanPreferencesKey("no_tex_convert")
        val KEEP_RAW_TEX = booleanPreferencesKey("keep_raw_tex")
        val WRITE_TEX_JSON = booleanPreferencesKey("write_tex_json")
        val COPY_PROJECT_FILES = booleanPreferencesKey("copy_project_files")
        val CREATE_FOLDER_PER_WALLPAPER = booleanPreferencesKey("create_folder_per_wallpaper")
        val USE_PROJECT_NAME = booleanPreferencesKey("use_project_name")
        val IGNORE_DIR_STRUCTURE = booleanPreferencesKey("ignore_dir_structure")
        val OVERWRITE_FILES = booleanPreferencesKey("overwrite_files")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LIBRARY_SORT_MODE = stringPreferencesKey("library_sort_mode")
        val LIBRARY_SORT_DIRECTION = stringPreferencesKey("library_sort_direction")
        val DELETE_SOURCE_ON_LIBRARY_IMPORT = booleanPreferencesKey("delete_source_on_library_import")
        val PERMISSION_ONBOARDING_COMPLETED = booleanPreferencesKey("permission_onboarding_completed")
        val NOTIFICATION_PERMISSION_REQUESTED = booleanPreferencesKey("notification_permission_requested")
        val MEDIA_PERMISSION_REQUESTED = booleanPreferencesKey("media_permission_requested")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        decodeFromPrefs(prefs)
    }

    val permissionOnboardingFlow: Flow<PermissionOnboardingState> = context.settingsDataStore.data.map { prefs ->
        PermissionOnboardingState(
            onboardingCompleted = prefs[Keys.PERMISSION_ONBOARDING_COMPLETED] ?: false,
            notificationPermissionRequested = prefs[Keys.NOTIFICATION_PERMISSION_REQUESTED] ?: false,
            mediaPermissionRequested = prefs[Keys.MEDIA_PERMISSION_REQUESTED] ?: false
        )
    }

    suspend fun markPermissionOnboardingCompleted() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.PERMISSION_ONBOARDING_COMPLETED] = true
        }
    }

    suspend fun markNotificationPermissionRequested() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.NOTIFICATION_PERMISSION_REQUESTED] = true
        }
    }

    suspend fun markMediaPermissionRequested() {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.MEDIA_PERMISSION_REQUESTED] = true
        }
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val current = decodeFromPrefs(prefs)
            val updated = transform(current)
            prefs[Keys.THEME_MODE] = updated.themeMode.wireValue
            if (updated.customAccentArgb != null) {
                prefs[Keys.CUSTOM_ACCENT_ARGB] = updated.customAccentArgb
            } else {
                prefs.remove(Keys.CUSTOM_ACCENT_ARGB)
            }
            prefs[Keys.AMOLED_DARK] = updated.amoledDark
            prefs[Keys.USE_DYNAMIC_COLOR] = updated.useDynamicColor
            prefs[Keys.LANGUAGE] = updated.language.wireValue
            prefs[Keys.ROOT_MODE_ENABLED] = updated.rootModeEnabled
            prefs[Keys.ROOT_HINT_DISMISSED] = updated.rootHintDismissed
            prefs[Keys.SCAN_DIRS] = json.encodeToString(
                normalizeScanDirectories(updated.scanDirectories)
            )
            prefs[Keys.MANAGED_LIBRARY_DIR] = updated.managedLibraryDir.trim()
            prefs[Keys.OUTPUT_DIR] = updated.outputDir.trim()
            prefs[Keys.FILTER_MODE] = updated.filterMode.wireValue
            prefs[Keys.FILTER_EXTS] = updated.filterExts
            prefs[Keys.NO_TEX_CONVERT] = updated.noTexConvert
            prefs[Keys.KEEP_RAW_TEX] = updated.keepRawTex
            prefs[Keys.WRITE_TEX_JSON] = updated.writeTexJson
            prefs[Keys.COPY_PROJECT_FILES] = updated.copyProjectFiles
            prefs[Keys.CREATE_FOLDER_PER_WALLPAPER] = updated.createFolderPerWallpaper
            prefs[Keys.USE_PROJECT_NAME] = updated.useProjectName
            prefs[Keys.IGNORE_DIR_STRUCTURE] = updated.ignoreDirStructure
            prefs[Keys.OVERWRITE_FILES] = updated.overwriteFiles
            prefs[Keys.AUTO_CHECK_UPDATES] = updated.autoCheckUpdates
            prefs[Keys.LIBRARY_SORT_MODE] = updated.librarySortMode.wireValue
            prefs[Keys.LIBRARY_SORT_DIRECTION] = updated.librarySortDirection.wireValue
            prefs[Keys.DELETE_SOURCE_ON_LIBRARY_IMPORT] = updated.deleteSourceOnLibraryImport
        }
    }

    suspend fun resetToDefaults() {
        context.settingsDataStore.edit { prefs ->
            val onboardingCompleted = prefs[Keys.PERMISSION_ONBOARDING_COMPLETED]
            val notificationRequested = prefs[Keys.NOTIFICATION_PERMISSION_REQUESTED]
            val mediaRequested = prefs[Keys.MEDIA_PERMISSION_REQUESTED]
            prefs.clear()
            if (onboardingCompleted != null) {
                prefs[Keys.PERMISSION_ONBOARDING_COMPLETED] = onboardingCompleted
            }
            if (notificationRequested != null) {
                prefs[Keys.NOTIFICATION_PERMISSION_REQUESTED] = notificationRequested
            }
            if (mediaRequested != null) {
                prefs[Keys.MEDIA_PERMISSION_REQUESTED] = mediaRequested
            }
        }
    }

    private fun decodeFromPrefs(prefs: Preferences): AppSettings {
        val defaults = AppSettings()
        val scanDirs = prefs[Keys.SCAN_DIRS]?.let { raw ->
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrNull()
        }?.filter { it.isNotBlank() }?.distinct() ?: defaults.scanDirectories
        return AppSettings(
            themeMode = ThemeMode.fromWire(prefs[Keys.THEME_MODE]),
            customAccentArgb = prefs[Keys.CUSTOM_ACCENT_ARGB],
            amoledDark = prefs[Keys.AMOLED_DARK] ?: defaults.amoledDark,
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: defaults.useDynamicColor,
            language = AppLanguage.fromWire(prefs[Keys.LANGUAGE]),
            rootModeEnabled = prefs[Keys.ROOT_MODE_ENABLED] ?: defaults.rootModeEnabled,
            rootHintDismissed = prefs[Keys.ROOT_HINT_DISMISSED] ?: defaults.rootHintDismissed,
            scanDirectories = scanDirs,
            managedLibraryDir = prefs[Keys.MANAGED_LIBRARY_DIR]?.takeIf { it.isNotBlank() }
                ?: defaults.managedLibraryDir,
            outputDir = prefs[Keys.OUTPUT_DIR]?.takeIf { it.isNotBlank() }
                ?: defaults.outputDir,
            filterMode = ExtractFilterMode.fromWire(prefs[Keys.FILTER_MODE]),
            filterExts = prefs[Keys.FILTER_EXTS] ?: defaults.filterExts,
            noTexConvert = prefs[Keys.NO_TEX_CONVERT] ?: defaults.noTexConvert,
            keepRawTex = prefs[Keys.KEEP_RAW_TEX] ?: defaults.keepRawTex,
            writeTexJson = prefs[Keys.WRITE_TEX_JSON] ?: defaults.writeTexJson,
            copyProjectFiles = prefs[Keys.COPY_PROJECT_FILES] ?: defaults.copyProjectFiles,
            createFolderPerWallpaper = prefs[Keys.CREATE_FOLDER_PER_WALLPAPER]
                ?: defaults.createFolderPerWallpaper,
            useProjectName = prefs[Keys.USE_PROJECT_NAME] ?: defaults.useProjectName,
            ignoreDirStructure = prefs[Keys.IGNORE_DIR_STRUCTURE] ?: defaults.ignoreDirStructure,
            overwriteFiles = prefs[Keys.OVERWRITE_FILES] ?: defaults.overwriteFiles,
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: defaults.autoCheckUpdates,
            librarySortMode = LibrarySortMode.fromWire(prefs[Keys.LIBRARY_SORT_MODE]),
            librarySortDirection = SortDirection.fromWire(prefs[Keys.LIBRARY_SORT_DIRECTION]),
            deleteSourceOnLibraryImport = prefs[Keys.DELETE_SOURCE_ON_LIBRARY_IMPORT]
                ?: defaults.deleteSourceOnLibraryImport
        )
    }
}


internal fun normalizeScanDirectories(paths: List<String>): List<String> =
    paths.map(String::trim).filter(String::isNotEmpty)
        .map { it.trimEnd('/').ifEmpty { "/" } }.distinct()
