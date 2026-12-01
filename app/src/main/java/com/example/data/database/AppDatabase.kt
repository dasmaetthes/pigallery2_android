package com.example.data.database

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [MediaEntity::class, DirectoryEntity::class, DateBucketEntity::class], version = 7, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun directoryDao(): DirectoryDao
    abstract fun dateBucketDao(): DateBucketDao
}
