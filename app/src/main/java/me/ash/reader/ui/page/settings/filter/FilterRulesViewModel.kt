package me.ash.reader.ui.page.settings.filter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.domain.model.filter.FilterRule
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.FeedDao
import me.ash.reader.domain.repository.FilterRuleDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.domain.service.ArticleFilterRuleService
import me.ash.reader.domain.service.FilterRuleApplyResult
import me.ash.reader.domain.service.RssService

data class FilterRulesUiState(
    val accountId: Int = 0,
    val rules: List<FilterRule> = emptyList(),
    val groups: List<Group> = emptyList(),
    val feeds: List<Feed> = emptyList(),
    val isApplying: Boolean = false,
)

@HiltViewModel
class FilterRulesViewModel
@Inject
constructor(
    private val accountService: AccountService,
    private val filterRuleDao: FilterRuleDao,
    private val groupDao: GroupDao,
    private val feedDao: FeedDao,
    private val rssService: RssService,
    private val articleFilterRuleService: ArticleFilterRuleService,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FilterRulesUiState())
    val uiState: StateFlow<FilterRulesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            accountService.currentAccountIdFlow.collectLatest { rawAccountId ->
                val accountId = rawAccountId ?: return@collectLatest
                val groups = groupDao.queryAll(accountId)
                val feeds = feedDao.queryAll(accountId)
                _uiState.update {
                    it.copy(
                        accountId = accountId,
                        groups = groups,
                        feeds = feeds,
                    )
                }
                filterRuleDao.observeByAccountId(accountId).collectLatest { rules ->
                    _uiState.update { it.copy(rules = rules) }
                }
            }
        }
    }

    fun saveRule(rule: FilterRule) {
        viewModelScope.launch {
            val accountId = _uiState.value.accountId
            filterRuleDao.upsert(rule.copy(accountId = accountId))
        }
    }

    fun toggleRule(id: String, enabled: Boolean) {
        viewModelScope.launch {
            filterRuleDao.setEnabled(id, enabled)
        }
    }

    fun deleteRule(id: String) {
        viewModelScope.launch {
            filterRuleDao.deleteById(id)
        }
    }

    fun applyRulesNow(onFinished: (FilterRuleApplyResult) -> Unit) {
        if (_uiState.value.isApplying) return
        viewModelScope.launch {
            _uiState.update { it.copy(isApplying = true) }
            try {
                val accountId = _uiState.value.accountId
                val result =
                    articleFilterRuleService.applyRules(
                        accountId = accountId,
                        rssRepository = rssService.get(),
                        rescanAll = true,
                    )
                onFinished(result)
            } finally {
                _uiState.update { it.copy(isApplying = false) }
            }
        }
    }
}
