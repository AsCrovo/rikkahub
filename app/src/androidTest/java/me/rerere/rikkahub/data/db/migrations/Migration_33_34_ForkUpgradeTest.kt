package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 走一遍真实的升级路径：拿一个第三方魔改版（rikkahub-antigravity 等）留下的 v26 库，
 * 用 App 自己的 AppDatabaseFactory 打开，看 Room 能不能把它升到 34。
 *
 * 魔改版 v26 = 上游 25 的表结构 + ConversationEntity.dice_presets，
 * 所以这里用上游 26 建库后再把这三张表删掉、加上那一列，还原出同一个库。
 */
@RunWith(AndroidJUnit4::class)
class Migration_33_34_ForkUpgradeTest {
    private val testDb = "fork-upgrade-test"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun opensForeignForkDatabase() {
        helper.createDatabase(testDb, 26).apply {
            execSQL("DROP TABLE IF EXISTS `media_creation_record`")
            execSQL("DROP TABLE IF EXISTS `media_creation_node`")
            execSQL("DROP TABLE IF EXISTS `media_creation_session`")
            execSQL("ALTER TABLE `ConversationEntity` ADD COLUMN `dice_presets` TEXT NOT NULL DEFAULT '[]'")
            execSQL(
                "INSERT INTO ConversationEntity (id, assistant_id, title, nodes, create_at, update_at, dice_presets) " +
                    "VALUES ('conv', 'assistant', '旧对话', '[]', 1000, 1000, '[{\"min\":1,\"max\":6}]')"
            )
            close()
        }

        // 用 App 真实使用的构建方式打开，任何一处结构偏差都会在这里抛出
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = AppDatabaseFactory.create(context, testDb)
        // 触发打开与迁移
        val sqldb = db.openHelper.writableDatabase

        sqldb.query("SELECT title FROM ConversationEntity WHERE id = 'conv'").use { cursor ->
            cursor.moveToFirst()
            assertEquals("旧对话", cursor.getString(0))
        }
        sqldb.query("PRAGMA table_info(`ConversationEntity`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val columns = buildList { while (cursor.moveToNext()) add(cursor.getString(nameIndex)) }
            assertTrue("dice_presets 应被删除: $columns", "dice_presets" !in columns)
        }
        sqldb.query(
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
