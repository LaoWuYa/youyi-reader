package com.youyi.reader.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [Book::class, Chapter::class, Bookmark::class, SourceEntity::class, SwitchLog::class], version = 5)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun chapterDao(): ChapterDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun sourceDao(): SourceDao
    abstract fun switchLogDao(): SwitchLogDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        /** v1 → v2：新增来源表，老数据不受影响 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sources` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`url` TEXT NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL)"
                )
            }
        }

        /** v2 → v3：新增换源日志表，支撑换源回滚 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `switch_logs` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`bookId` INTEGER NOT NULL, " +
                        "`fromUrl` TEXT NOT NULL, " +
                        "`toUrl` TEXT NOT NULL, " +
                        "`chaptersSnapshot` TEXT NOT NULL, " +
                        "`chapterIndexBefore` INTEGER NOT NULL, " +
                        "`pageIndexBefore` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
            }
        }

        /** v3 → v4：书签增加 mode 字段（记录创建时的翻页模式），老书签按分页模式处理 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `mode` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v4 → v5：方案级重构的数据层调整
         * - chapters 增加 sourceHost：章节归属来源明确化，规则匹配不再靠书籍 URL 推断
         * - books 增加 lastReadPermille：阅读位置统一为章节内千分比（分页/滚动通用）
         * - bookmarks 增加 permille：书签位置统一为千分比，跨模式跳转不再有语义歧义
         * 老字段（lastReadPageIndex / pageIndex / mode）保留不删，兼容历史数据。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `chapters` ADD COLUMN `sourceHost` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `books` ADD COLUMN `lastReadPermille` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `permille` INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "youyi-reader.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build().also { instance = it }
            }
        }
    }
}
