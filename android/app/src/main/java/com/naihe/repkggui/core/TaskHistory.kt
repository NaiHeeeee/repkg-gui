package com.naihe.repkggui.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class TaskRecord(
    val id: String,
    val kind: String,
    val name: String,
    val status: String,
    val started: Long,
    val progress: Int = 0,
    val details: String = "",
    val output: String = ""
)

class TaskHistory private constructor(context: Context) {
    companion object {
        @Volatile private var instance: TaskHistory? = null
        fun get(context: Context): TaskHistory = instance ?: synchronized(this) {
            instance ?: TaskHistory(context.applicationContext).also { instance = it }
        }
    }
    private val packBatchCounter = java.util.concurrent.atomic.AtomicLong(1L)
    fun nextPackBatch(): Long = packBatchCounter.getAndIncrement()
    private val lastProgress = mutableMapOf<String, Long>()
    private val prefs = context.getSharedPreferences("task-history-v1", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val session = java.util.UUID.randomUUID().toString()
    private val initial = runCatching { json.decodeFromString<List<TaskRecord>>(prefs.getString("records", "[]")!!) }.getOrDefault(emptyList())
    private val _records = MutableStateFlow(initial.map { if (it.status == "running") it.copy(status = "interrupted") else it })
    val records = _records.asStateFlow()

    @Synchronized
    fun update(kind: String, batch: Long, name: String, status: String, progress: Int, details: String, output: String) {
        if (batch <= 0L) return
        val id = "$session:$kind:$batch"
        val old = _records.value.firstOrNull { it.id == id }
        if (kind == "pack" && status == "running") {
            val now = android.os.SystemClock.elapsedRealtime()
            if (old != null && now - (lastProgress[id] ?: 0L) < 250L) return
            lastProgress[id] = now
        } else if (status != "running") {
            lastProgress.remove(id)
        }
        val record = TaskRecord(id, kind, name, status, old?.started ?: System.currentTimeMillis(), progress, details, output)
        _records.value = (listOf(record) + _records.value.filterNot { it.id == id }).take(100)
        if (old == null || status != "running") prefs.edit().putString("records", json.encodeToString(_records.value)).apply()
    }

    fun currentBatch(record: TaskRecord): Long? = record.id.takeIf { it.startsWith("$session:") }?.substringAfterLast(':')?.toLongOrNull()
}
