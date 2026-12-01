package com.example.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DateBucketDao {

    @Query(
        "SELECT * FROM date_buckets " +
            "WHERE scopeRoot = :scopeRoot AND year > 0 AND month = 0 AND mediaCount > 0 " +
            "ORDER BY year DESC"
    )
    suspend fun getNonEmptyYearSummaries(scopeRoot: String): List<DateBucketEntity>

    @Query(
        "SELECT * FROM date_buckets " +
            "WHERE scopeRoot = :scopeRoot AND year > 0 AND month = 0 " +
            "ORDER BY year DESC"
    )
    suspend fun getAllYearBuckets(scopeRoot: String): List<DateBucketEntity>

    @Query(
        "SELECT * FROM date_buckets " +
            "WHERE scopeRoot = :scopeRoot AND year = :year AND month BETWEEN 1 AND 12 AND mediaCount > 0 " +
            "ORDER BY month DESC"
    )
    suspend fun getNonEmptyMonthSummaries(scopeRoot: String, year: Int): List<DateBucketEntity>

    @Query(
        "SELECT * FROM date_buckets " +
            "WHERE scopeRoot = :scopeRoot AND year = :year AND month BETWEEN 1 AND 12 " +
            "ORDER BY month DESC"
    )
    suspend fun getAllMonthBuckets(scopeRoot: String, year: Int): List<DateBucketEntity>

    @Query(
        "SELECT * FROM date_buckets " +
            "WHERE scopeRoot = :scopeRoot AND year = :year AND month = :month LIMIT 1"
    )
    suspend fun getBucket(scopeRoot: String, year: Int, month: Int): DateBucketEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBucket(bucket: DateBucketEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBuckets(buckets: List<DateBucketEntity>)

    @Query("DELETE FROM date_buckets WHERE scopeRoot = :scopeRoot")
    suspend fun deleteScope(scopeRoot: String)

    @Query("DELETE FROM date_buckets")
    suspend fun clearAllBuckets()
}
