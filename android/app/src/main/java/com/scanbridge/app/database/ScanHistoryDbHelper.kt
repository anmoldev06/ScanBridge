package com.scanbridge.app.database

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ScanRecord(
    val id: Long = 0,
    val scanId: String,
    val value: String,
    val format: String,
    val timestamp: Long,
    val destinationPc: String,
    val status: String // "SENT", "PENDING", "FAILED"
)

class ScanHistoryDbHelper(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        const val DATABASE_NAME = "scanbridge_history.db"
        const val DATABASE_VERSION = 1

        const val TABLE_SCANS = "scans"
        const val COL_ID = "_id"
        const val COL_SCAN_ID = "scan_id"
        const val COL_VALUE = "value"
        const val COL_FORMAT = "format"
        const val COL_TIMESTAMP = "timestamp"
        const val COL_DESTINATION_PC = "destination_pc"
        const val COL_STATUS = "status"
    }

    override fun onCreate(db: SQLiteDatabase) {
        val createSql = """
            CREATE TABLE $TABLE_SCANS (
                $COL_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COL_SCAN_ID TEXT UNIQUE,
                $COL_VALUE TEXT NOT NULL,
                $COL_FORMAT TEXT NOT NULL,
                $COL_TIMESTAMP INTEGER NOT NULL,
                $COL_DESTINATION_PC TEXT,
                $COL_STATUS TEXT NOT NULL
            );
        """.trimIndent()
        db.execSQL(createSql)
        db.execSQL("CREATE INDEX idx_scans_timestamp ON $TABLE_SCANS($COL_TIMESTAMP DESC);")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_SCANS")
        onCreate(db)
    }

    suspend fun insertScan(record: ScanRecord): Long = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(COL_SCAN_ID, record.scanId)
            put(COL_VALUE, record.value)
            put(COL_FORMAT, record.format)
            put(COL_TIMESTAMP, record.timestamp)
            put(COL_DESTINATION_PC, record.destinationPc)
            put(COL_STATUS, record.status)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_SCANS,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    suspend fun updateStatus(scanId: String, status: String) = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(COL_STATUS, status)
        }
        writableDatabase.update(TABLE_SCANS, values, "$COL_SCAN_ID = ?", arrayOf(scanId))
    }

    suspend fun getRecentScans(limit: Int = 100, query: String = ""): List<ScanRecord> =
        withContext(Dispatchers.IO) {
            val list = mutableListOf<ScanRecord>()
            val db = readableDatabase
            val selection = if (query.isNotBlank()) "$COL_VALUE LIKE ?" else null
            val selectionArgs = if (query.isNotBlank()) arrayOf("%$query%") else null

            db.query(
                TABLE_SCANS,
                null,
                selection,
                selectionArgs,
                null,
                null,
                "$COL_TIMESTAMP DESC",
                limit.toString()
            ).use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(COL_ID)
                val scanIdIdx = cursor.getColumnIndexOrThrow(COL_SCAN_ID)
                val valIdx = cursor.getColumnIndexOrThrow(COL_VALUE)
                val fmtIdx = cursor.getColumnIndexOrThrow(COL_FORMAT)
                val timeIdx = cursor.getColumnIndexOrThrow(COL_TIMESTAMP)
                val pcIdx = cursor.getColumnIndexOrThrow(COL_DESTINATION_PC)
                val statusIdx = cursor.getColumnIndexOrThrow(COL_STATUS)

                while (cursor.moveToNext()) {
                    list.add(
                        ScanRecord(
                            id = cursor.getLong(idIdx),
                            scanId = cursor.getString(scanIdIdx),
                            value = cursor.getString(valIdx),
                            format = cursor.getString(fmtIdx),
                            timestamp = cursor.getLong(timeIdx),
                            destinationPc = cursor.getString(pcIdx) ?: "",
                            status = cursor.getString(statusIdx)
                        )
                    )
                }
            }
            list
        }

    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        writableDatabase.delete(TABLE_SCANS, null, null)
    }

    suspend fun deleteScan(scanId: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete(TABLE_SCANS, "$COL_SCAN_ID = ?", arrayOf(scanId))
    }
}
