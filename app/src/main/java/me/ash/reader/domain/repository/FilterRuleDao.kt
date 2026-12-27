package me.ash.reader.domain.repository

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.ash.reader.domain.model.filter.FilterRule

@Dao
interface FilterRuleDao {

    @Query(
        """
        SELECT * FROM filter_rule
        WHERE accountId = :accountId
        ORDER BY createdAt DESC
        """
    )
    fun observeByAccountId(accountId: Int): Flow<List<FilterRule>>

    @Query(
        """
        SELECT * FROM filter_rule
        WHERE accountId = :accountId
        ORDER BY createdAt DESC
        """
    )
    suspend fun queryByAccountId(accountId: Int): List<FilterRule>

    @Query(
        """
        SELECT * FROM filter_rule
        WHERE accountId = :accountId
        AND isEnabled = 1
        ORDER BY createdAt DESC
        """
    )
    suspend fun queryEnabledByAccountId(accountId: Int): List<FilterRule>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: FilterRule)

    @Query("DELETE FROM filter_rule WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM filter_rule WHERE accountId = :accountId")
    suspend fun deleteByAccountId(accountId: Int)

    @Query("UPDATE filter_rule SET isEnabled = :isEnabled WHERE id = :id")
    suspend fun setEnabled(id: String, isEnabled: Boolean)
}
