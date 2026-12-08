package com.youyi.reader.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BookDao {
    @Query("SELECT * FROM books ORDER BY isPinned DESC, pinnedAt DESC, lastReadAt DESC, addedAt DESC")
    fun allBooks(): Flow<List<Book>>

    @Query("SELECT * FROM books")
    suspend fun allOnce(): List<Book>

    /** 本地导入书查重用 */
    @Query("SELECT * FROM books WHERE isLocal = 1")
    suspend fun localBooks(): List<Book>

    @Query("SELECT * FROM books WHERE id = :id")
    suspend fun byId(id: Long): Book?

    @Query("SELECT * FROM books WHERE bookUrl = :url LIMIT 1")
    suspend fun byUrl(url: String): Book?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(book: Book): Long

    @Update
    suspend fun update(book: Book)

    @Delete
    suspend fun delete(book: Book)

    @Query("UPDATE books SET lastReadChapterIndex = :chapterIndex, lastReadPageIndex = :pageIndex, lastReadAt = :time WHERE id = :bookId")
    suspend fun updateProgress(bookId: Long, chapterIndex: Int, pageIndex: Int, time: Long)

    /** 位置语义统一为千分比后的进度写入（分页/滚动通用） */
    @Query("UPDATE books SET lastReadChapterIndex = :chapterIndex, lastReadPermille = :permille, lastReadAt = :time WHERE id = :bookId")
    suspend fun updateProgressPermille(bookId: Long, chapterIndex: Int, permille: Int, time: Long)
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY idx ASC")
    fun chaptersOf(bookId: Long): Flow<List<Chapter>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY idx ASC")
    suspend fun chaptersOfOnce(bookId: Long): List<Chapter>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(chapters: List<Chapter>): List<Long>

    /**
     * 正文写入按主键 id + URL 复核。
     *
     * 旧方案按 (bookId, idx) 写：换源/目录同步会重排 idx，下载或阅读恰好在此时写库，
     * 就会把正文写到"同一序号的新章节"上（张冠李戴）。
     * 按 id 写并校验 URL 后，章节被换源改 URL 或被删除时返回 0，调用方据此放弃写入。
     */
    @Query("UPDATE chapters SET content = :content, downloaded = 1 WHERE id = :id AND url = :url")
    suspend fun saveContentById(id: Long, url: String, content: String): Int

    @Query("SELECT COUNT(*) FROM chapters WHERE bookId = :bookId AND downloaded = 1")
    suspend fun downloadedCount(bookId: Long): Int

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteOfBook(bookId: Long)

    /** 目录同步用：先把整本书的 idx 置为 -id（唯一且不碰撞），再逐行落最终 idx */
    @Query("UPDATE chapters SET idx = -id WHERE bookId = :bookId")
    suspend fun detachIdx(bookId: Long)

    @Update
    suspend fun updateAll(chapters: List<Chapter>)

    @Query("DELETE FROM chapters WHERE bookId = :bookId AND id IN (:ids)")
    suspend fun deleteByIds(bookId: Long, ids: List<Long>)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun all(): Flow<List<Bookmark>>

    @Query("SELECT * FROM bookmarks WHERE bookId = :bookId")
    suspend fun byBook(bookId: Long): List<Bookmark>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: Bookmark): Long

    @Update
    suspend fun update(bookmark: Bookmark)

    @Delete
    suspend fun delete(bookmark: Bookmark)

    /** 移除书籍时一并清理其书签，避免残留指向不存在书籍的孤儿书签 */
    @Query("DELETE FROM bookmarks WHERE bookId = :bookId")
    suspend fun deleteOfBook(bookId: Long)
}

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY addedAt ASC")
    fun all(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY addedAt ASC")
    suspend fun allOnce(): List<SourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(source: SourceEntity): Long

    @Update
    suspend fun update(source: SourceEntity)

    @Delete
    suspend fun delete(source: SourceEntity)
}

@Dao
interface SwitchLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SwitchLog): Long

    @Query("SELECT * FROM switch_logs WHERE bookId = :bookId ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestOf(bookId: Long): SwitchLog?

    /** 删书时一并清理换源日志，避免孤儿日志与 id 复用导致回滚到错误书籍 */
    @Query("DELETE FROM switch_logs WHERE bookId = :bookId")
    suspend fun deleteOfBook(bookId: Long)

    @Delete
    suspend fun delete(log: SwitchLog)
}
