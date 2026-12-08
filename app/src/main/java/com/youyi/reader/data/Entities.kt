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
    /** 旧字段：分页页码。位置语义已统一为千分比，保留仅为兼容老数据，不再写入 */
    val lastReadPageIndex: Int = 0,
    /** 阅读位置：章节内千分比（0~1000），分页与滚动两种模式通用 */
    val lastReadPermille: Int = 0,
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
    val content: String = "",
    /** 章节所属来源域名：规则匹配、缓存归属、换源回滚都按它判断，不再靠书籍 URL 推断 */
    val sourceHost: String = ""
)

@Entity(tableName = "bookmarks")
data class Bookmark(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val excerpt: String,
    /** 旧字段：分页页码或滚动像素。位置语义已统一为千分比，保留仅为兼容老数据 */
    val pageIndex: Int = 0,
    /** 旧字段：书签创建时的翻页模式。统一千分比后不再需要，保留仅为兼容老数据 */
    val mode: Int = 0,
    /** 书签位置：章节内千分比（0~1000），跨翻页模式通用 */
    val permille: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

/** 主页【来源】模块：手动添加的书站来源，name 为用户备注 */
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val url: String,
    val addedAt: Long = System.currentTimeMillis()
)

/**
 * 换源日志：每次换源前写一条快照，用于「回滚到上一来源」。
 * chaptersSnapshot 为 JSON 数组：[[idx, title, url, downloaded(0/1)], ...]
 */
@Entity(tableName = "switch_logs")
data class SwitchLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: Long,
    val fromUrl: String,
    val toUrl: String,
    val chaptersSnapshot: String,
    val chapterIndexBefore: Int,
    val pageIndexBefore: Int,
    val createdAt: Long = System.currentTimeMillis()
)
