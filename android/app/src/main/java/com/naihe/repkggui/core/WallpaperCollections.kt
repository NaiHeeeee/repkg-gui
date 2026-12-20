package com.naihe.repkggui.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class WallpaperCollection(val favorite: Boolean = false, val group: String = "", val recent: Long = 0)

class WallpaperCollections(context: Context) {
    private val prefs = context.getSharedPreferences("wallpaper-collections-v1", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _entries = MutableStateFlow(runCatching { json.decodeFromString<Map<String, WallpaperCollection>>(prefs.getString("entries", "{}")!!) }.getOrDefault(emptyMap()))
    val entries = _entries.asStateFlow()

    private fun update(id: String, transform: (WallpaperCollection) -> WallpaperCollection) {
        _entries.value = _entries.value + (id to transform(_entries.value[id] ?: WallpaperCollection()))
        prefs.edit().putString("entries", json.encodeToString(_entries.value)).apply()
    }

    fun toggleFavorite(id: String) = update(id) { it.copy(favorite = !it.favorite) }
    fun setGroup(id: String, group: String) = update(id) { it.copy(group = group.trim().take(80)) }
    fun openRecent(id: String) = update(id) { it.copy(recent = System.currentTimeMillis()) }
}
