package com.kastaem.stock.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The shop as the signed-in person sees it: its branches, what they may do, and the branch
 * this device works in. Loaded after sign-in and whenever the app comes back.
 */
@Singleton
class ShopRepo @Inject constructor(
    private val api: ShopApi,
    private val session: StockSession,
) {
    private val _setup = MutableStateFlow<Setup?>(null)
    val setup: StateFlow<Setup?> = _setup.asStateFlow()

    private val _branch = MutableStateFlow<Branch?>(null)
    val branch: StateFlow<Branch?> = _branch.asStateFlow()

    suspend fun load(): Result<Setup> = runCatching { api.setup() }.onSuccess { s ->
        _setup.value = s
        val saved = session.branchId.first()
        _branch.value = s.branches.firstOrNull { it.id == saved && it.active }
            ?: s.branches.singleOrNull { it.active }?.also { session.setBranch(it.id) }
    }

    suspend fun pick(b: Branch) {
        session.setBranch(b.id)
        _branch.value = b
    }

    fun branchName(id: String?): String = _setup.value?.branches?.firstOrNull { it.id == id }?.name ?: "Another branch"

    fun clear() {
        _setup.value = null
        _branch.value = null
    }
}
