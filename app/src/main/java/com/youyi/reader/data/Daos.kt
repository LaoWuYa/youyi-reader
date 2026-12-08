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
}

@Dao
interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY idx ASC")
    fun chaptersOf(bookId: Long): Flow<List<Chapter>>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY idx ASC")
    suspend fun chaptersOfOnce(bookId: Long): List<Chapter>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId AND idx = :idx LIMIT 1")
    suspend fun byIndex(bookId: Long, idx: Int): Chapter?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(chapters: List<Chapter>): List<Long>

    @Query("UPDATE chapters SET content = :content, downloaded = 1 WHERE bookId = :bookId AND idx = :idx")
    suspend fun saveContent(bookId: Long, idx: Int, content: String)

    @Query("SELECT COUNT(*) FROM chapters WHERE bookId = :bookId AND downloaded = 1")
    suspend fun downloadedCount(bookId: Long): Int

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteOfBook(bookId: Long)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun all(): Flow<List<Bookmark>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: Bookmark): Long

    @Delete
    suspend fun delete(bookmark: Bookmark)
}
