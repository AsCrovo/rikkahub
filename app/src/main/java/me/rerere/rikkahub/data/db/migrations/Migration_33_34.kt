package me.rerere.rikkahub.data.db.migrations

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import me.rerere.rikkahub.data.db.DatabaseMigrationTracker

private const val TAG = "Migration_33_34"

/**
 * 33 → 34：workspaces 增加 storage_mounts（工作区挂载点），并顺带修复第三方魔改版留下的结构偏差。
 *
 * rikkahub-antigravity 之类的魔改版把 user_version 报成 26，实际内容却是上游 25 再加一列
 * ConversationEntity.dice_presets：它们既没有上游 26 才引入的 media_creation_* 三张表，
 * 又多出正式版没有的 dice_presets 列。Room 的自动迁移只补列、不建缺失的旧表、也不删列，于是：
 * - dice_presets 一路留到 v34，校验时报 "Migration didn't properly handle: ConversationEntity"；
 * - media_creation_* 永远不会被创建，就算列修好了也会接着在缺表上崩。
 *
 * 所以这里在升级末尾把这两处偏差补齐。库里本就没有这些差异时（正常的 33 库）两步都不会执行。
 * 骰子预设存在 DataStore，正式版没有也不需要有这一列。
 */
val Migration_33_34 = object : Migration(33, 34) {
    override fun migrate(db: SupportSQLiteDatabase) {
        Log.i(TAG, "migrate: start migrate from 33 to 34")
        DatabaseMigrationTracker.onMigrationStart(33, 34)
        try {
            if (!db.hasColumn("workspaces", "storage_mounts")) {
                db.execSQL(
                    "ALTER TABLE `workspaces` ADD COLUMN `storage_mounts` TEXT NOT NULL DEFAULT '[]'"
                )
            }
            repairMediaCreationTables(db)
            if (db.hasColumn("ConversationEntity", "dice_presets")) {
                Log.i(TAG, "migrate: drop foreign column ConversationEntity.dice_presets")
                db.execSQL("ALTER TABLE `ConversationEntity` DROP COLUMN `dice_presets`")
            }
            Log.i(TAG, "migrate: migrate from 33 to 34 success")
        } finally {
            DatabaseMigrationTracker.onMigrationEnd()
        }
    }
}

/** 补齐魔改版跳过的 media_creation_* 三张表，保持与 v26 起的建表语句、索引完全一致 */
private fun repairMediaCreationTables(db: SupportSQLiteDatabase) {
    if (db.hasTable("media_creation_session")) return
    Log.i(TAG, "migrate: create missing media_creation tables")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `media_creation_session` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
            "`draft` TEXT NOT NULL, `create_at` INTEGER NOT NULL, `update_at` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    )
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `media_creation_node` (`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, " +
            "`selected_record_id` TEXT NOT NULL, `create_at` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
            "FOREIGN KEY(`session_id`) REFERENCES `media_creation_session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
    )
    db.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_media_creation_node_session_id` " +
            "ON `media_creation_node` (`session_id`)"
    )
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `media_creation_record` (`id` TEXT NOT NULL, `session_id` TEXT NOT NULL, " +
            "`node_id` TEXT NOT NULL, `provider_id` TEXT NOT NULL, `provider_name` TEXT NOT NULL, " +
            "`model_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `prompt` TEXT NOT NULL, `params` TEXT NOT NULL, " +
            "`inputs` TEXT NOT NULL, `status` TEXT NOT NULL, `task_id` TEXT, `error` TEXT, " +
            "`outputs` TEXT NOT NULL, `create_at` INTEGER NOT NULL, `update_at` INTEGER NOT NULL, PRIMARY KEY(`id`), " +
            "FOREIGN KEY(`session_id`) REFERENCES `media_creation_session`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
            "FOREIGN KEY(`node_id`) REFERENCES `media_creation_node`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
    )
    db.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_media_creation_record_session_id` " +
            "ON `media_creation_record` (`session_id`)"
    )
    db.execSQL(
        "CREATE INDEX IF NOT EXISTS `index_media_creation_record_node_id` " +
            "ON `media_creation_record` (`node_id`)"
    )
}

private fun SupportSQLiteDatabase.hasTable(table: String): Boolean =
    query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table)).use {
        it.moveToFirst()
    }

private fun SupportSQLiteDatabase.hasColumn(table: String, column: String): Boolean =
    query("PRAGMA table_info(`$table`)").use { cursor ->
        val nameIndex = cursor.getColumnIndexOrThrow("name")
        var found = false
        while (cursor.moveToNext()) {
            if (cursor.getString(nameIndex) == column) {
                found = true
                break
            }
        }
        found
    }
