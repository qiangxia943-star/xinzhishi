package com.xinzhishi.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class AppDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        try {
            db.execSQL("PRAGMA busy_timeout = 5000")
        } catch (_: Exception) {
        }
        try {
            db.execSQL("PRAGMA foreign_keys = ON")
        } catch (_: Exception) {
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        for (sql in DatabaseSchema.createStatements()) {
            db.execSQL(sql)
        }
        ensureDefaultFolder(db)
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        ensureDefaultFolder(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        val statements = DatabaseSchema.upgradeStatements(oldVersion, newVersion)
        db.beginTransaction()
        try {
            for (sql in statements) {
                db.execSQL(sql)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun ensureDefaultFolder(db: SQLiteDatabase = writableDatabase): Long {
        queryDefaultFolder(db)?.let { return it }
        val values = ContentValues().apply {
            put("name", DEFAULT_FOLDER_NAME)
            put("created_at", System.currentTimeMillis())
            put("sort_order", 0)
        }
        db.insertWithOnConflict("folders", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        return queryDefaultFolder(db) ?: db.insertOrThrow("folders", null, values)
    }

    private fun queryDefaultFolder(db: SQLiteDatabase): Long? {
        db.rawQuery("SELECT id FROM folders WHERE name = ?", arrayOf(DEFAULT_FOLDER_NAME)).use { c ->
            if (c.moveToFirst()) return c.getLong(0)
        }
        return null
    }

    companion object {
        const val DB_NAME = "xinzhishi.db"
        const val DB_VERSION = DatabaseSchema.VERSION
        const val DEFAULT_FOLDER_NAME = DatabaseSchema.DEFAULT_FOLDER_NAME
    }
}
