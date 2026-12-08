package com.youyi.reader.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "books")
data class Book(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String = "",
    val bookUrl: String = "",
    val isLocal: Boolean = false,
    val coverColor: Int = 0,
    val isPinned: Boolean = false,
    val pinnedAt: Long = 0,
    val lastReadChapterIndex: Int = 0,
    val lastReadPageIndex: Int = 0,
    val lastReadAt: Long = 0,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chapters",
    indices = [Index(value = ["bookId", "idx"], unique = true)]
)
data class Chapter(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val idx: Int,
    val title: String,
    val url: String = "",
    val downloaded: Boolean = false,
    val content: String = ""
)

@Entity(tableName = "bookmarks")
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val excerpt: String,
    val pageIndex: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)
