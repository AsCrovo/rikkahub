package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_33_34_Test {
    private val testDb = "migration-33-34-test"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun addsStorageMountsAndKeepsConversations() {
        helper.createDatabase(testDb, 33).apply {
            execSQL(
                "INSERT INTO ConversationEntity (id, assistant_id, title, nodes, create_at, update_at) " +
                    "VALUES ('conv', 'assistant', 'Test', '[]', 1000, 1000)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(testDb, 34, true, Migration_33_34)

        db.query("SELECT title FROM ConversationEntity WHERE id = 'conv'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("Test", cursor.getString(0))
        }
        db.close()
    }

    // 第三方魔改版（rikkahub-antigravity 等）报的 user_version 是 26，内容却是上游 25 加上一列
    // ConversationEntity.dice_presets：没有 media_creation_* 三张表，又多出 dice_presets。
    // 迁移必须把两处偏差都补齐，否则不是校验失败就是后面在缺表上崩。
    @Test
    fun repairsForeignForkDatabase() {
        helper.createDatabase(testDb, 33).apply {
            execSQL("DROP TABLE IF EXISTS `media_creation_record`")
            execSQL("DROP TABLE IF EXISTS `media_creation_node`")
            execSQL("DROP TABLE IF EXISTS `media_creation_session`")
            execSQL("ALTER TABLE `ConversationEntity` ADD COLUMN `dice_presets` TEXT NOT NULL DEFAULT '[]'")
            execSQL(
                "INSERT INTO ConversationEntity (id, assistant_id, title, nodes, create_at, update_at, dice_presets) " +
                    "VALUES ('conv', 'assistant', 'Test', '[]', 1000, 1000, '[{\"min\":1,\"max\":6}]')"
            )
            close()
        }

        // runMigrationsAndValidate 会按 34 的 schema 校验表结构，缺表或列没删干净都会抛异常
        val db = helper.runMigrationsAndValidate(testDb, 34, true, Migration_33_34)

        db.query("SELECT title FROM ConversationEntity WHERE id = 'conv'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("Test", cursor.getString(0))
        }
        db.query("PRAGMA table_info(`ConversationEntity`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val columns = buildList { while (cursor.moveToNext()) add(cursor.getString(nameIndex)) }
            assertTrue("dice_presets 应被删除: $columns", "dice_presets" !in columns)
        }
        db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'media_creation%'"
        ).use { cursor ->
            val tables = buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }.sorted()
            assertEquals(
                listOf("media_creation_node", "media_creation_record", "media_creation_session"),
                tables,
            )
        }
        db.close()
    }
}
