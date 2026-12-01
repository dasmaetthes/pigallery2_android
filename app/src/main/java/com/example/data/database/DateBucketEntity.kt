package com.example.data.database

import androidx.room.Entity
import androidx.room.Index

/**
 * Persistent summary & change-tracking cache for "View by Date".
 *
 * - `year == 0 && month == 0`: root discovery marker for [scopeRoot]
 * - `year > 0 && month == 0`: aggregated year folder summary
 * - `year > 0 && month in 1..12`: individual month bucket summary
 */
@Entity(
    tableName = "date_buckets",
    primaryKeys = ["scopeRoot", "year", "month"],
    indices = [
        Index(value = ["scopeRoot", "month"]),
        Index(value = ["scopeRoot", "year"])
    ]
)
data class DateBucketEntity(
    val scopeRoot: String,
    val year: Int,
    val month: Int,
    val mediaCount: Int,
    val coverName: String? = null,
    val coverParentPath: String? = null,
    val fingerprint: String = "",
    val lastSyncedAt: Long = 0L
)
